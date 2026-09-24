import { sql } from "drizzle-orm"
import {
  bigint,
  date,
  index,
  integer,
  pgTable,
  text,
  timestamp,
  uniqueIndex,
  uuid,
} from "drizzle-orm/pg-core"
import { user } from "./auth"
import { contact } from "./contacts"

/** The spec's list, in the order the form offers them. */
export const VAULT_DOCUMENT_TYPES = [
  "aadhaar",
  "pan",
  "passport",
  "driving_licence",
  "voter_id",
  "vehicle_rc",
  "insurance",
  "other",
] as const

/**
 * One identity document or policy: the card, not the scans.
 *
 * The holder is a contact of the same owner, or null for the owner themselves.
 * `set null` rather than cascade, because permanently removing a contact is no
 * reason to lose a passport. Soft-deleting the contact leaves the id in place,
 * so the card still names them.
 */
export const vaultDocument = pgTable(
  "vault_document",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    ownerId: text("owner_id")
      .notNull()
      .references(() => user.id, { onDelete: "cascade" }),
    type: text("type", { enum: VAULT_DOCUMENT_TYPES }).notNull(),
    /** Required for `other`; an optional label ("Old passport") otherwise. */
    title: text("title"),
    holderContactId: uuid("holder_contact_id").references(() => contact.id, {
      onDelete: "set null",
    }),
    number: text("number"),
    issuedOn: date("issued_on", { mode: "string" }),
    expiresOn: date("expires_on", { mode: "string" }),
    notes: text("notes"),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
  },
  (t) => [
    index("vault_document_owner_live").on(t.ownerId).where(sql`${t.deletedAt} is null`),
    // The reminder's query: this owner's live documents that expire at all.
    index("vault_document_owner_expires")
      .on(t.ownerId, t.expiresOn)
      .where(sql`${t.deletedAt} is null and ${t.expiresOn} is not null`),
  ],
)

/**
 * One Telegram message per file variant, shaped like `contact_photo`.
 *
 * `groupId` pairs an original with its preview. The client generates it, so
 * a retried upload of the same file lands on the same `(groupId, variant)`
 * row instead of adding a second one. Not a drive `node`: a passport scan
 * must never appear in the photo grid or an album picker.
 */
export const vaultFile = pgTable(
  "vault_file",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    documentId: uuid("document_id")
      .notNull()
      .references(() => vaultDocument.id, { onDelete: "cascade" }),
    variant: text("variant", { enum: ["original", "preview"] }).notNull(),
    groupId: uuid("group_id").notNull(),
    position: integer("position").notNull().default(0),
    fileName: text("file_name"),
    /** Reported by the client; the server never opens the bytes. */
    mimeType: text("mime_type").notNull(),
    sizeBytes: integer("size_bytes").notNull(),
    width: integer("width"),
    height: integer("height"),
    chatId: text("chat_id").notNull(),
    messageId: bigint("message_id", { mode: "number" }).notNull(),
    fileUniqueId: text("file_unique_id").notNull(),
    /** Cache only, rebuildable through `forwardMessage` as for a chunk. */
    fileId: text("file_id"),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [
    uniqueIndex("vault_file_group_variant").on(t.groupId, t.variant),
    index("vault_file_document").on(t.documentId, t.position),
  ],
)
