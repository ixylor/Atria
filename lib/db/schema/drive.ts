import { sql } from "drizzle-orm"
import {
  bigint,
  boolean,
  index,
  integer,
  jsonb,
  pgTable,
  text,
  timestamp,
  uniqueIndex,
  uuid,
} from "drizzle-orm/pg-core"
import { user } from "./auth"

/**
 * Files and folders live in one table because every drive operation is a tree
 * operation. Telegram never holds any of this — see the spec's "Telegram never
 * holds truth" invariant.
 */
export const node = pgTable(
  "node",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    ownerId: text("owner_id").notNull(),
    // Self-reference; null means the owner's root. The FK is added in the
    // migration rather than inferred, to keep this module free of circular
    // type references.
    parentId: uuid("parent_id"),
    kind: text("kind", { enum: ["file", "folder"] }).notNull(),
    name: text("name").notNull(),
    mimeType: text("mime_type"),
    // mode "number" tops out at 2^53 bytes, far above any Telegram-backed
    // file, and avoids BigInt serialisation friction in route handlers.
    size: bigint("size", { mode: "number" }).notNull().default(0),
    sha256: text("sha256"),
    // A file stays "pending" until every chunk is stored, so half-uploaded
    // files are never listable.
    status: text("status", { enum: ["pending", "ready"] })
      .notNull()
      .default("pending"),
    // Reserved for client-side encryption (spec approach C). Nullable so
    // enabling it later needs no migration.
    encryption: jsonb("encryption"),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
  },
  (t) => [
    // Two live siblings may not share a name; trashed rows are exempt.
    uniqueIndex("node_owner_parent_name_live")
      .on(t.ownerId, t.parentId, t.name)
      .where(sql`${t.deletedAt} is null`),
    index("node_owner_parent").on(t.ownerId, t.parentId),
  ],
)

/**
 * Destination chats for chunk bytes. Atria has one owner, and their files must
 * land in a channel that owner controls — never in the operator's. Rows left
 * from the single-channel era carry a null `ownerId` and belong to nobody, so
 * every query here filters on an owner and those rows can never be listed or
 * picked.
 *
 * A row can only ever arrive from a `my_chat_member` update or an explicit
 * claim — the Bot API has no method to enumerate the chats a bot belongs to, so
 * there is nothing to discover from.
 */
export const storageChannel = pgTable(
  "storage_channel",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    // Channel ids are large and negative; text sidesteps any precision question.
    chatId: text("chat_id").notNull().unique(),
    // Null only for the ownerless legacy rows described above.
    ownerId: text("owner_id").references(() => user.id, { onDelete: "cascade" }),
    title: text("title"),
    // Where this owner's uploads go. "Needs onboarding" is exactly "no row of
    // mine has this set", so no second flag on the user is needed.
    isSelected: boolean("is_selected").notNull().default(false),
    isActive: boolean("is_active").notNull().default(true),
    lastUsedAt: timestamp("last_used_at", { withTimezone: true }),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [
    // In the database rather than only in the select handler, so two concurrent
    // selects cannot leave one user with two destinations.
    uniqueIndex("storage_channel_owner_selected")
      .on(t.ownerId)
      .where(sql`${t.isSelected}`),
    index("storage_channel_owner").on(t.ownerId),
  ],
)

/**
 * One Telegram message per chunk. `chatId` + `messageId` is the *durable*
 * pointer: a `getFile` download link expires after about an hour (the fix is
 * another `getFile`), and `fileId` itself can stop being recognised, so it is
 * nullable and must never be the only way back to the bytes. `sha256` is per-chunk so a download can verify each piece
 * independently rather than only the whole file.
 *
 * The column is `chunk_index` rather than `index` so no reader has to wonder
 * whether a bare `index` means the ordinal or a database index.
 */
export const chunk = pgTable(
  "chunk",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    nodeId: uuid("node_id")
      .notNull()
      .references(() => node.id, { onDelete: "cascade" }),
    index: integer("chunk_index").notNull(),
    sizeBytes: integer("size_bytes").notNull(),
    chatId: text("chat_id").notNull(),
    messageId: bigint("message_id", { mode: "number" }).notNull(),
    fileUniqueId: text("file_unique_id").notNull(),
    // Cache only. Rebuildable via forwardMessage — *not* copyMessage, which
    // returns a bare MessageId and so never reveals a file_id.
    fileId: text("file_id"),
    sha256: text("sha256").notNull(),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [uniqueIndex("chunk_node_index").on(t.nodeId, t.index)],
)

/**
 * An in-flight upload. Deliberately does *not* record which indices arrived —
 * that is a `select chunk_index from chunk where node_id = ...`, so there is no
 * second source of truth to fall out of sync.
 */
export const uploadSession = pgTable("upload_session", {
  id: uuid("id").primaryKey().defaultRandom(),
  nodeId: uuid("node_id")
    .notNull()
    .references(() => node.id, { onDelete: "cascade" }),
  // Denormalised from node so the chunk endpoint can authorise with one read.
  ownerId: text("owner_id").notNull(),
  chunkSize: integer("chunk_size").notNull(),
  totalChunks: integer("total_chunks").notNull(),
  status: text("status", { enum: ["active", "completed", "aborted"] })
    .notNull()
    .default("active"),
  expiresAt: timestamp("expires_at", { withTimezone: true }).notNull(),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
})

/**
 * One small JPEG per node, rendered in the browser at upload time and stored
 * as a single Telegram message.
 *
 * A side table rather than columns on `node`: `node` describes the tree, and
 * six nullable columns for a 1:1 concern would leave no room for a second
 * preview size later. Deliberately not a `chunk` row with a sentinel index —
 * `/api/upload/complete` asserts that indices 0..n-1 are all present and
 * `/api/upload/init` reports received indices from the same table, so a
 * sentinel would corrupt both.
 *
 * `nodeId` is unique, which is what lets the upload route upsert and makes a
 * retried preview free rather than a duplicate.
 */
export const preview = pgTable("preview", {
  id: uuid("id").primaryKey().defaultRandom(),
  nodeId: uuid("node_id")
    .notNull()
    .unique()
    .references(() => node.id, { onDelete: "cascade" }),
  chatId: text("chat_id").notNull(),
  messageId: bigint("message_id", { mode: "number" }).notNull(),
  fileUniqueId: text("file_unique_id").notNull(),
  // Cache only. Rebuildable via forwardMessage, exactly as for a chunk.
  fileId: text("file_id"),
  sizeBytes: integer("size_bytes").notNull(),
  // Stored so the grid can reserve the right box before the image arrives.
  width: integer("width").notNull(),
  height: integer("height").notNull(),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
})
