import { sql, type SQL } from "drizzle-orm"
import {
  bigint,
  boolean,
  customType,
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
 * Postgres full-text search vector. Drizzle has no builder for it, and search
 * over message bodies is the one place ILIKE — which the rest of Atria uses —
 * would not do: it cannot use an index for a leading wildcard, and a body scan
 * across every message ever synced is exactly the query this feature exists to
 * make fast.
 */
const tsvector = customType<{ data: string; driverData: string }>({
  dataType: () => "tsvector",
})

export const MAIL_PROVIDERS = ["gmail", "yahoo"] as const
export type MailProviderName = (typeof MAIL_PROVIDERS)[number]

export const MAIL_ACCOUNT_STATUSES = ["active", "reauth_required", "disconnected"] as const
export type MailAccountStatus = (typeof MAIL_ACCOUNT_STATUSES)[number]

export const MAIL_CATEGORIES = [
  "personal",
  "work",
  "finance",
  "promotions",
  "newsletters",
  "social",
  "spam_ish",
  "other",
] as const
export type MailCategory = (typeof MAIL_CATEGORIES)[number]

export const MAIL_IMPORTANCES = ["high", "medium", "low"] as const
export type MailImportance = (typeof MAIL_IMPORTANCES)[number]

/**
 * A connected mailbox.
 *
 * `yahoo` is in the provider enum before any Yahoo code exists, because adding
 * a value to a text enum later is a migration and this costs nothing now.
 */
export const mailAccount = pgTable(
  "mail_account",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    ownerId: text("owner_id")
      .notNull()
      .references(() => user.id, { onDelete: "cascade" }),

    provider: text("provider", { enum: MAIL_PROVIDERS }).notNull(),
    /** The mailbox address as the provider reports it, never as typed. */
    email: text("email").notNull(),

    /**
     * Encrypted with AES-256-GCM before they are written — see
     * `lib/mail/crypto.ts`. Unlike message bodies, a leaked refresh token is
     * live access to someone's mail rather than a copy of data they already
     * hold, which is why these two columns get treatment the bodies do not.
     *
     * Null once the account is disconnected: a disconnected row holds no
     * credential at all.
     */
    accessToken: text("access_token"),
    refreshToken: text("refresh_token"),
    tokenExpiresAt: timestamp("token_expires_at", { withTimezone: true }),

    /**
     * How far back the initial sync reaches. Null means all mail — the
     * distinction is real, so this cannot collapse into a sentinel like 0.
     */
    syncWindowDays: integer("sync_window_days"),

    /** The provider's page token for a backfill in progress. */
    backfillCursor: text("backfill_cursor"),
    backfillDone: boolean("backfill_done").notNull().default(false),
    /**
     * Gmail's incremental cursor. A `after:` date query cannot express "what
     * changed", would re-fetch the same messages on every poll, and says
     * nothing about reads or deletions.
     */
    historyId: text("history_id"),

    status: text("status", { enum: MAIL_ACCOUNT_STATUSES }).notNull().default("active"),
    lastSyncedAt: timestamp("last_synced_at", { withTimezone: true }),

    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
  },
  (t) => [
    // Reconnecting a mailbox updates its row rather than growing a second one.
    uniqueIndex("mail_account_owner_provider_email_live")
      .on(t.ownerId, t.provider, t.email)
      .where(sql`${t.deletedAt} is null`),
    index("mail_account_owner_live").on(t.ownerId).where(sql`${t.deletedAt} is null`),
  ],
)

/**
 * One message, from any provider.
 *
 * `category`, `importance` and `classifiedAt` are nullable because a message
 * exists before it has been classified, and that nullability is the entire
 * caching story: the classifier's work queue is `classified_at is null`, and a
 * classified row is never shown to it again. No cache table, no invalidation.
 */
export const mailMessage = pgTable(
  "mail_message",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    /**
     * Denormalised off `mail_account`, exactly as `ledger_entry.ownerId` is
     * denormalised off `contact`: the unified inbox — every live message of
     * one owner, newest first — then needs no join.
     */
    ownerId: text("owner_id")
      .notNull()
      .references(() => user.id, { onDelete: "cascade" }),
    accountId: uuid("account_id")
      .notNull()
      .references(() => mailAccount.id, { onDelete: "cascade" }),

    providerMessageId: text("provider_message_id").notNull(),
    threadId: text("thread_id"),

    /** Split at ingest so the list can show a name without parsing on read. */
    fromName: text("from_name"),
    fromEmail: text("from_email").notNull(),
    /** `{to: [], cc: [], bcc: []}` — addresses only, no display names. */
    recipients: jsonb("recipients").notNull().default(sql`'{"to":[],"cc":[],"bcc":[]}'::jsonb`),

    subject: text("subject"),
    /** The provider's date, which is not when Atria happened to fetch it. */
    sentAt: timestamp("sent_at", { withTimezone: true }).notNull(),
    snippet: text("snippet"),
    bodyText: text("body_text"),
    bodyHtml: text("body_html"),

    isRead: boolean("is_read").notNull().default(false),

    category: text("category", { enum: MAIL_CATEGORIES }),
    importance: text("importance", { enum: MAIL_IMPORTANCES }),
    classifiedAt: timestamp("classified_at", { withTimezone: true }),

    /**
     * Generated by Postgres, never written by the application, so it can
     * never drift from the columns it summarises. `simple` rather than
     * `english`: mail is full of names, addresses and product words that an
     * English stemmer mangles, and exact-ish matching is what search over
     * one's own mailbox actually wants.
     */
    searchVector: tsvector("search_vector").generatedAlwaysAs(
      (): SQL =>
        sql`to_tsvector('simple', coalesce(${mailMessage.subject}, '') || ' ' || coalesce(${mailMessage.fromName}, '') || ' ' || coalesce(${mailMessage.fromEmail}, '') || ' ' || coalesce(${mailMessage.bodyText}, ''))`,
    ),

    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
  },
  (t) => [
    index("mail_message_search").using("gin", t.searchVector),
    // Deduplication as a constraint rather than a check performed before
    // writing: ingest upserts with onConflictDoNothing, so a replayed page
    // costs nothing and no read-then-write race exists to lose.
    uniqueIndex("mail_message_account_provider_id").on(t.accountId, t.providerMessageId),
    // The inbox read.
    index("mail_message_owner_sent")
      .on(t.ownerId, t.sentAt.desc())
      .where(sql`${t.deletedAt} is null`),
    // The classification drain, so finding work is a range scan rather than a
    // scan of every message ever synced.
    index("mail_message_unclassified")
      .on(t.ownerId, t.sentAt.desc())
      .where(sql`${t.classifiedAt} is null and ${t.deletedAt} is null`),
  ],
)

/**
 * Attachment metadata. The bytes stay at the provider and are streamed on
 * demand; nothing is copied into the Telegram channel in phase 1.
 */
export const mailAttachment = pgTable(
  "mail_attachment",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    messageId: uuid("message_id")
      .notNull()
      .references(() => mailMessage.id, { onDelete: "cascade" }),

    filename: text("filename").notNull(),
    mimeType: text("mime_type"),
    size: bigint("size", { mode: "number" }).notNull().default(0),
    /** What a fetch-on-demand request resolves against at the provider. */
    providerAttachmentId: text("provider_attachment_id").notNull(),

    /**
     * Set once an attachment has been pinned into Telegram-backed storage.
     * Nullable so that pinning needs no migration when it arrives — the same
     * move `node.encryption` makes in `drive.ts`. No FK yet, for the same
     * reason `node.parentId` has none here: it keeps this module free of a
     * cross-module type cycle.
     */
    nodeId: uuid("node_id"),

    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [index("mail_attachment_message").on(t.messageId)],
)
