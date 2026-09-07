import { sql } from "drizzle-orm"
import {
  bigint,
  boolean,
  index,
  jsonb,
  pgTable,
  text,
  timestamp,
  uniqueIndex,
  uuid,
} from "drizzle-orm/pg-core"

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
 * Destination chats for chunk bytes. Seeded with a single row; Telegram's
 * per-chat rate limit (~1 msg/sec, 20/min in groups) is the upload bottleneck,
 * so spreading chunks over more channels is the way to raise throughput — and
 * with this table that is inserts plus a round-robin pick, not a migration.
 */
export const storageChannel = pgTable("storage_channel", {
  id: uuid("id").primaryKey().defaultRandom(),
  // Channel ids are large and negative; text sidesteps any precision question.
  chatId: text("chat_id").notNull().unique(),
  title: text("title"),
  isActive: boolean("is_active").notNull().default(true),
  lastUsedAt: timestamp("last_used_at", { withTimezone: true }),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
})
