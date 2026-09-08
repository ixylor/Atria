import { sql } from "drizzle-orm"
import {
  boolean,
  index,
  integer,
  pgTable,
  text,
  timestamp,
  uniqueIndex,
  uuid,
} from "drizzle-orm/pg-core"
import { user } from "./auth"
import { node } from "./drive"

/**
 * A named set of files the owner assembled by hand.
 *
 * Deliberately not a folder. `node` is the tree — one file has exactly one
 * parent — whereas the point of an album is that the same photo can appear in
 * "Goa" and in "2026" without being moved or copied. Making albums a second
 * kind of `node` would have forced that either/or onto every membership.
 *
 * Soft-deleted like `node`, so revoking a share by deleting its album cannot
 * strand rows that a public link is still resolving against.
 */
export const album = pgTable(
  "album",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    ownerId: text("owner_id")
      .notNull()
      .references(() => user.id, { onDelete: "cascade" }),
    name: text("name").notNull(),
    // The tile the album shows. Nullable because an album is created before
    // anything is in it, and `set null` rather than `cascade` so deleting the
    // cover photo empties the cover instead of deleting the album.
    coverNodeId: uuid("cover_node_id").references(() => node.id, { onDelete: "set null" }),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
  },
  (t) => [
    // Two live albums of one owner may not share a name, matching how `node`
    // treats siblings. Trashed rows are exempt so a delete never blocks a
    // re-create.
    uniqueIndex("album_owner_name_live")
      .on(t.ownerId, t.name)
      .where(sql`${t.deletedAt} is null`),
    index("album_owner").on(t.ownerId),
  ],
)

/**
 * Membership. A plain join table, because that is all it is.
 *
 * `position` exists so the owner can order an album by hand later; until then
 * every insert takes the next integer and readers order by it, which is stable
 * in a way that ordering by `addedAt` is not when a bulk add lands in one
 * transaction with identical timestamps.
 */
export const albumItem = pgTable(
  "album_item",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    albumId: uuid("album_id")
      .notNull()
      .references(() => album.id, { onDelete: "cascade" }),
    nodeId: uuid("node_id")
      .notNull()
      .references(() => node.id, { onDelete: "cascade" }),
    position: integer("position").notNull().default(0),
    addedAt: timestamp("added_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [
    // Adding the same photo twice is a no-op, not a duplicate tile. Enforced
    // here rather than in the handler so a double-tapped "Add" cannot race.
    uniqueIndex("album_item_album_node").on(t.albumId, t.nodeId),
    index("album_item_album_position").on(t.albumId, t.position),
    // Answers "which albums is this photo in", needed before deleting a file.
    index("album_item_node").on(t.nodeId),
  ],
)

/**
 * A grant of access to an album, to the public or to one Telegram account.
 *
 * One table with a `kind` discriminator rather than two: revoking, listing and
 * auditing are identical for both, and the owner thinks of them as one list of
 * "who can see this".
 *
 * Revocation is `revokedAt`, never a delete. A link that stopped working is a
 * question the owner will ask later ("did I share this?"), and a deleted row
 * cannot answer it.
 */
export const albumShare = pgTable(
  "album_share",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    albumId: uuid("album_id")
      .notNull()
      .references(() => album.id, { onDelete: "cascade" }),
    // Denormalised from album so the public endpoint can authorise a token
    // without joining, and so a share always records who issued it even if the
    // album is later gone.
    ownerId: text("owner_id")
      .notNull()
      .references(() => user.id, { onDelete: "cascade" }),
    kind: text("kind", { enum: ["public", "telegram"] }).notNull(),
    /**
     * The secret in a public URL: 32 random bytes, base64url. Unique so a
     * lookup is a single indexed equality test, and nullable because a
     * Telegram share is addressed to a person and needs no bearer secret.
     *
     * This is a capability. Anyone holding it is the audience, which is why it
     * is long enough not to be guessed and why revocation must be cheap.
     */
    token: text("token").unique(),
    // Set only for kind = "telegram". Text for the same reason as elsewhere:
    // Telegram ids outgrow a safe integer.
    telegramUserId: text("telegram_user_id"),
    // Whether the audience may pull original bytes or only previews. Stored
    // per share so one album can be public view-only and shared in full with
    // one person.
    allowDownload: boolean("allow_download").notNull().default(true),
    revokedAt: timestamp("revoked_at", { withTimezone: true }),
    lastViewedAt: timestamp("last_viewed_at", { withTimezone: true }),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [
    index("album_share_album").on(t.albumId),
    // The recipient's lookup: "every album shared with me".
    index("album_share_telegram_user").on(t.telegramUserId),
    // One live grant per person per album, so re-sharing updates rather than
    // stacking duplicates the owner then has to revoke one at a time.
    uniqueIndex("album_share_album_telegram_live")
      .on(t.albumId, t.telegramUserId)
      .where(sql`${t.kind} = 'telegram' and ${t.revokedAt} is null`),
  ],
)
