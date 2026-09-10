import { sql } from "drizzle-orm"
import {
  bigint,
  boolean,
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

/**
 * A person.
 *
 * `displayName` is the only required field: a contact may legitimately be a
 * phone number and nothing else, which is what you save before you know whose
 * number it is.
 *
 * The singular fields live here and the repeated ones in `contact_field`. A
 * phone contact has several numbers and several addresses, each labelled, so
 * columns could never have held them; but name, organization and birthday are
 * genuinely one apiece, and a join table for those would be machinery with
 * nothing behind it.
 */
export const contact = pgTable(
  "contact",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    ownerId: text("owner_id")
      .notNull()
      .references(() => user.id, { onDelete: "cascade" }),

    displayName: text("display_name").notNull(),
    prefix: text("prefix"),
    givenName: text("given_name"),
    middleName: text("middle_name"),
    familyName: text("family_name"),
    suffix: text("suffix"),
    nickname: text("nickname"),

    organization: text("organization"),
    jobTitle: text("job_title"),
    department: text("department"),

    /**
     * A real date, so "whose birthday is in the next fortnight" is a query
     * rather than a scan through strings. When the year is unknown the date is
     * stored in year 2000 — a leap year, so a 29 February birthday survives —
     * and the flag beside it is false. See `lib/contacts/dates.ts`.
     *
     * `mode: "string"` yields `yyyy-mm-dd`, which crosses the server/client
     * boundary as itself and needs none of the hand-serialisation a `Date` does.
     */
    birthday: date("birthday", { mode: "string" }),
    birthdayHasYear: boolean("birthday_has_year").notNull().default(true),
    anniversary: date("anniversary", { mode: "string" }),
    anniversaryHasYear: boolean("anniversary_has_year").notNull().default(true),

    notes: text("notes"),
    starred: boolean("starred").notNull().default(false),

    /**
     * Sync identity: `"${deviceId}:${lookupKey}"`, null for a contact created in
     * Atria. Sync only ever touches rows with a non-null key, which is what
     * keeps a contact typed here safe from a phone that has never heard of it.
     */
    sourceKey: text("source_key"),
    /**
     * The device's own change token, stored and compared but never recomputed
     * here. It is not an integrity check: a wrong hash costs a missed update,
     * never corruption, and "Resync everything" ignores it entirely.
     */
    sourceHash: text("source_hash"),
    lastSyncedAt: timestamp("last_synced_at", { withTimezone: true }),

    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
  },
  (t) => [
    // What makes a re-sync an upsert rather than a duplicate. In the database
    // rather than only in the sync handler, so two concurrent syncs cannot both
    // insert the same person.
    uniqueIndex("contact_owner_source_key")
      .on(t.ownerId, t.sourceKey)
      .where(sql`${t.sourceKey} is not null and ${t.deletedAt} is null`),
    index("contact_owner_name").on(t.ownerId, t.displayName),
  ],
)

/**
 * The repeated fields.
 *
 * An address is stored as its formatted text rather than split into
 * street/city/region/postcode columns. That is how a phone displays one, and a
 * personal address book is never queried by postcode; splitting it later is an
 * additive migration rather than a rewrite.
 */
export const contactField = pgTable(
  "contact_field",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    contactId: uuid("contact_id")
      .notNull()
      .references(() => contact.id, { onDelete: "cascade" }),
    kind: text("kind", {
      enum: ["phone", "email", "address", "url", "im", "relation", "date"],
    }).notNull(),
    /** Free text: "mobile", "work", "Mum". Not an enum, because phones allow custom labels. */
    label: text("label"),
    value: text("value").notNull(),
    /**
     * Set only when `kind` is `date`. Two mostly-null columns rather than a
     * second table for the one field kind that needs a typed date.
     */
    valueDate: date("value_date", { mode: "string" }),
    valueHasYear: boolean("value_has_year").notNull().default(true),
    position: integer("position").notNull().default(0),
  },
  (t) => [
    index("contact_field_contact").on(t.contactId, t.kind, t.position),
    // The reverse lookup: "who is this number?"
    index("contact_field_kind_value").on(t.kind, t.value),
  ],
)

/**
 * One Telegram message per photo variant, mirroring the `preview` table — the
 * proven shape in this codebase for "one message, remembered".
 *
 * Deliberately not a `node`. A node is a file in the drive tree, so storing
 * avatars there would put your contacts' faces in the file list and in every
 * album picker.
 *
 * A contact photo is small enough for a single message, so unlike a file it
 * needs no chunking and no upload session.
 */
export const contactPhoto = pgTable(
  "contact_photo",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    contactId: uuid("contact_id")
      .notNull()
      .references(() => contact.id, { onDelete: "cascade" }),
    /** The bytes as uploaded, and the small JPEG lists render. */
    variant: text("variant", { enum: ["original", "preview"] }).notNull(),
    /**
     * Who put it there. Sync never overwrites a `manual` photo — otherwise the
     * nightly pass would silently replace the good photo the owner chose with
     * the blurry one on the phone.
     */
    source: text("source", { enum: ["device", "manual"] }).notNull(),
    /**
     * What the bytes actually are, so the original is served as itself.
     *
     * The preview is always a JPEG, but the original is whatever was uploaded —
     * and answering a PNG with `image/jpeg` gives the browser a broken image
     * rather than a slow one. Reported by the client, since the server never
     * decodes the file.
     */
    mimeType: text("mime_type").notNull().default("image/jpeg"),
    chatId: text("chat_id").notNull(),
    messageId: bigint("message_id", { mode: "number" }).notNull(),
    fileUniqueId: text("file_unique_id").notNull(),
    /** Cache only. Rebuildable via `forwardMessage`, exactly as for a chunk. */
    fileId: text("file_id"),
    sizeBytes: integer("size_bytes").notNull(),
    /** Reported by the client, because the server never decodes the image. */
    width: integer("width").notNull(),
    height: integer("height").notNull(),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [
    // Lets an upload upsert, so a retried upload is free rather than a
    // duplicate — the same thing `preview.nodeId` does today.
    uniqueIndex("contact_photo_contact_variant").on(t.contactId, t.variant),
  ],
)
