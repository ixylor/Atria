import { randomUUID } from "node:crypto"
import { and, desc, eq, gt, inArray, isNull, lt, or, sql } from "drizzle-orm"
import { db } from "@/lib/db"
import {
  mailAccount,
  mailAttachment,
  mailMessage,
  type MailAccountStatus,
  type MailCategory,
  type MailImportance,
  type MailProviderName,
} from "@/lib/db/schema"
import { decryptToken, encryptToken } from "./crypto"
import type { MessageCursor } from "./cursor"
import type { ProviderAccount, RawMessage, Tokens } from "./provider"

/**
 * Every query the mail feature makes.
 *
 * Nothing here opens a transaction: the Neon HTTP driver has none, and
 * `lib/db/driver-constraints.test.ts` fails the build on any attempt.
 * Multi-row writes go through `db.batch([...])`, which Neon executes as a
 * single atomic request; ids are generated with `randomUUID()` because
 * batched statements cannot read each other's results.
 */

const liveAccount = isNull(mailAccount.deletedAt)
const liveMessage = isNull(mailMessage.deletedAt)

export type AccountSummary = {
  id: string
  provider: MailProviderName
  email: string
  status: MailAccountStatus
  syncWindowDays: number | null
  backfillDone: boolean
  lastSyncedAt: Date | null
}

export async function listAccounts(ownerId: string): Promise<AccountSummary[]> {
  return db
    .select({
      id: mailAccount.id,
      provider: mailAccount.provider,
      email: mailAccount.email,
      status: mailAccount.status,
      syncWindowDays: mailAccount.syncWindowDays,
      backfillDone: mailAccount.backfillDone,
      lastSyncedAt: mailAccount.lastSyncedAt,
    })
    .from(mailAccount)
    .where(and(eq(mailAccount.ownerId, ownerId), liveAccount))
    .orderBy(mailAccount.email)
}

/**
 * Creates the account, or revives the row for a mailbox that was connected
 * before. Reconnecting restarts the backfill, because whatever was missed
 * while it was disconnected is exactly what the owner wants back.
 */
export async function upsertAccount(input: {
  ownerId: string
  provider: MailProviderName
  email: string
  tokens: Tokens
  syncWindowDays: number | null
}): Promise<string> {
  const id = randomUUID()

  const values = {
    accessToken: encryptToken(input.tokens.accessToken),
    refreshToken: encryptToken(input.tokens.refreshToken),
    tokenExpiresAt: input.tokens.expiresAt,
    syncWindowDays: input.syncWindowDays,
    status: "active" as const,
    backfillCursor: null,
    backfillDone: false,
    historyId: null,
    deletedAt: null,
  }

  const [row] = await db
    .insert(mailAccount)
    .values({ id, ownerId: input.ownerId, provider: input.provider, email: input.email, ...values })
    .onConflictDoUpdate({
      target: [mailAccount.ownerId, mailAccount.provider, mailAccount.email],
      targetWhere: isNull(mailAccount.deletedAt),
      set: values,
    })
    .returning({ id: mailAccount.id })

  return row.id
}

/** Tokens are dropped, not merely orphaned: a disconnected row holds no credential. */
export async function disconnectAccount(ownerId: string, accountId: string): Promise<boolean> {
  const rows = await db
    .update(mailAccount)
    .set({
      status: "disconnected",
      accessToken: null,
      refreshToken: null,
      tokenExpiresAt: null,
      deletedAt: new Date(),
    })
    .where(and(eq(mailAccount.id, accountId), eq(mailAccount.ownerId, ownerId), liveAccount))
    .returning({ id: mailAccount.id })

  return rows.length > 0
}

export type SyncableAccount = ProviderAccount & {
  refreshToken: string
  tokenExpiresAt: Date | null
  backfillCursor: string | null
  backfillDone: boolean
  historyId: string | null
}

/**
 * Accounts a sync pass should touch, tokens decrypted.
 *
 * `reauth_required` accounts are skipped: their token is known dead, and
 * retrying it every fifteen minutes only produces noise.
 */
export async function syncableAccounts(
  ownerId: string,
  accountId?: string,
): Promise<SyncableAccount[]> {
  const rows = await db
    .select()
    .from(mailAccount)
    .where(
      and(
        eq(mailAccount.ownerId, ownerId),
        eq(mailAccount.status, "active"),
        liveAccount,
        accountId ? eq(mailAccount.id, accountId) : undefined,
      ),
    )

  return rows
    .filter((row) => row.accessToken !== null && row.refreshToken !== null)
    .map((row) => ({
      id: row.id,
      provider: row.provider,
      email: row.email,
      status: row.status,
      syncWindowDays: row.syncWindowDays,
      accessToken: decryptToken(row.accessToken as string),
      refreshToken: decryptToken(row.refreshToken as string),
      tokenExpiresAt: row.tokenExpiresAt,
      backfillCursor: row.backfillCursor,
      backfillDone: row.backfillDone,
      historyId: row.historyId,
    }))
}

export async function storeRefreshedTokens(accountId: string, tokens: Tokens): Promise<void> {
  await db
    .update(mailAccount)
    .set({
      accessToken: encryptToken(tokens.accessToken),
      refreshToken: encryptToken(tokens.refreshToken),
      tokenExpiresAt: tokens.expiresAt,
    })
    .where(eq(mailAccount.id, accountId))
}

export async function setAccountStatus(accountId: string, status: MailAccountStatus): Promise<void> {
  await db.update(mailAccount).set({ status }).where(eq(mailAccount.id, accountId))
}

/**
 * Stores a page and moves the cursor in one atomic batch.
 *
 * The cursor advances only if the rows landed. A page written without its
 * cursor advancing is re-fetched and absorbed by the unique index; a cursor
 * advanced without its page would lose mail silently, which is why these are
 * never two requests.
 */
export async function ingestPage(input: {
  ownerId: string
  accountId: string
  messages: RawMessage[]
  cursorUpdate: {
    backfillCursor?: string | null
    backfillDone?: boolean
    historyId?: string | null
  }
}): Promise<number> {
  const { ownerId, accountId, messages } = input

  // Which of these are already stored. Read first so that attachment rows are
  // only built for messages this call will actually insert — an attachment
  // pointing at a message that was not inserted would violate its foreign key
  // and fail the whole batch.
  const seen =
    messages.length === 0
      ? []
      : await db
          .select({ providerMessageId: mailMessage.providerMessageId })
          .from(mailMessage)
          .where(
            and(
              eq(mailMessage.accountId, accountId),
              inArray(
                mailMessage.providerMessageId,
                messages.map((message) => message.providerMessageId),
              ),
            ),
          )

  const known = new Set(seen.map((row) => row.providerMessageId))
  const fresh = messages.filter((message) => !known.has(message.providerMessageId))

  const writes = []

  for (const message of fresh) {
    const id = randomUUID()

    writes.push(
      db
        .insert(mailMessage)
        .values({
          id,
          ownerId,
          accountId,
          providerMessageId: message.providerMessageId,
          threadId: message.threadId,
          fromName: message.fromName,
          fromEmail: message.fromEmail,
          recipients: message.recipients,
          subject: message.subject,
          sentAt: message.sentAt,
          snippet: message.snippet,
          bodyText: message.bodyText,
          bodyHtml: message.bodyHtml,
          isRead: message.isRead,
        })
        // Belt and braces against a concurrent pass that inserted the same
        // message between the select above and this write.
        .onConflictDoNothing({
          target: [mailMessage.accountId, mailMessage.providerMessageId],
        }),
    )

    for (const attachment of message.attachments) {
      writes.push(
        db.insert(mailAttachment).values({
          id: randomUUID(),
          messageId: id,
          filename: attachment.filename,
          mimeType: attachment.mimeType,
          size: attachment.size,
          providerAttachmentId: attachment.providerAttachmentId,
        }),
      )
    }
  }

  writes.push(
    db
      .update(mailAccount)
      .set({ ...input.cursorUpdate, lastSyncedAt: new Date() })
      .where(eq(mailAccount.id, accountId)),
  )

  // `db.batch` requires a non-empty tuple, and the cursor update above
  // guarantees it.
  await db.batch(writes as [(typeof writes)[number], ...typeof writes])

  return fresh.length
}

export type MessageFilters = {
  importance?: MailImportance[] | "all"
  category?: MailCategory
  accountId?: string
  query?: string
  unreadOnly?: boolean
}

export type MessageListRow = {
  id: string
  accountId: string
  fromName: string | null
  fromEmail: string
  subject: string | null
  snippet: string | null
  sentAt: Date
  isRead: boolean
  category: MailCategory | null
  importance: MailImportance | null
  hasAttachments: boolean
}

/**
 * The inbox.
 *
 * The default — High and Medium only — is the whole point of the feature, so
 * it lives here rather than being something each caller remembers to pass.
 * Unclassified messages are included: mail that arrived thirty seconds ago
 * must not be invisible until the classifier catches up.
 */
export async function listMessages(
  ownerId: string,
  filters: MessageFilters,
  cursor: MessageCursor | null,
  limit: number,
): Promise<MessageListRow[]> {
  const importance = filters.importance ?? ["high", "medium"]

  const conditions = [
    eq(mailMessage.ownerId, ownerId),
    liveMessage,
    importance === "all"
      ? undefined
      : or(
          inArray(mailMessage.importance, importance),
          // Not yet classified, so not yet hideable.
          isNull(mailMessage.importance),
        ),
    filters.category ? eq(mailMessage.category, filters.category) : undefined,
    filters.accountId ? eq(mailMessage.accountId, filters.accountId) : undefined,
    filters.unreadOnly ? eq(mailMessage.isRead, false) : undefined,
    // `websearch_to_tsquery` takes arbitrary user input — quotes, OR, a stray
    // parenthesis — without the syntax errors `to_tsquery` raises on them.
    filters.query
      ? sql`${mailMessage.searchVector} @@ websearch_to_tsquery('simple', ${filters.query})`
      : undefined,
    // Keyset: strictly older than the cursor, ties broken by id.
    cursor
      ? or(
          lt(mailMessage.sentAt, cursor.sentAt),
          and(eq(mailMessage.sentAt, cursor.sentAt), gt(mailMessage.id, cursor.id)),
        )
      : undefined,
  ]

  return db
    .select({
      id: mailMessage.id,
      accountId: mailMessage.accountId,
      fromName: mailMessage.fromName,
      fromEmail: mailMessage.fromEmail,
      subject: mailMessage.subject,
      snippet: mailMessage.snippet,
      sentAt: mailMessage.sentAt,
      isRead: mailMessage.isRead,
      category: mailMessage.category,
      importance: mailMessage.importance,
      hasAttachments: sql<boolean>`exists (select 1 from ${mailAttachment} where ${mailAttachment.messageId} = ${mailMessage.id})`,
    })
    .from(mailMessage)
    .where(and(...conditions))
    .orderBy(desc(mailMessage.sentAt), mailMessage.id)
    .limit(limit)
}

export type MessageDetail = MessageListRow & {
  bodyText: string | null
  bodyHtml: string | null
  threadId: string | null
  recipients: { to: string[]; cc: string[]; bcc: string[] }
  providerMessageId: string
  attachments: {
    id: string
    filename: string
    mimeType: string | null
    size: number
  }[]
}

export async function getMessage(ownerId: string, id: string): Promise<MessageDetail | null> {
  const [row] = await db
    .select()
    .from(mailMessage)
    .where(and(eq(mailMessage.id, id), eq(mailMessage.ownerId, ownerId), liveMessage))
    .limit(1)

  if (!row) return null

  const attachments = await db
    .select({
      id: mailAttachment.id,
      filename: mailAttachment.filename,
      mimeType: mailAttachment.mimeType,
      size: mailAttachment.size,
    })
    .from(mailAttachment)
    .where(eq(mailAttachment.messageId, id))

  return {
    id: row.id,
    accountId: row.accountId,
    providerMessageId: row.providerMessageId,
    threadId: row.threadId,
    fromName: row.fromName,
    fromEmail: row.fromEmail,
    recipients: row.recipients as MessageDetail["recipients"],
    subject: row.subject,
    snippet: row.snippet,
    bodyText: row.bodyText,
    bodyHtml: row.bodyHtml,
    sentAt: row.sentAt,
    isRead: row.isRead,
    category: row.category,
    importance: row.importance,
    hasAttachments: attachments.length > 0,
    attachments,
  }
}

/** False when the message is not this owner's, so the caller answers 404. */
export async function setRead(ownerId: string, id: string, isRead: boolean): Promise<boolean> {
  const rows = await db
    .update(mailMessage)
    .set({ isRead })
    .where(and(eq(mailMessage.id, id), eq(mailMessage.ownerId, ownerId), liveMessage))
    .returning({ id: mailMessage.id })

  return rows.length > 0
}

/**
 * The provider's id for an attachment, given Atria's.
 *
 * Kept out of the detail response: a client has no use for it, and not
 * exposing it means the fetch endpoint can only be pointed at attachments
 * that are genuinely on that message.
 */
export async function getProviderAttachmentId(
  messageId: string,
  attachmentId: string,
): Promise<string | null> {
  const [row] = await db
    .select({ providerAttachmentId: mailAttachment.providerAttachmentId })
    .from(mailAttachment)
    .where(and(eq(mailAttachment.id, attachmentId), eq(mailAttachment.messageId, messageId)))
    .limit(1)

  return row?.providerAttachmentId ?? null
}

export type UnclassifiedRow = {
  id: string
  fromEmail: string
  subject: string | null
  bodyText: string | null
}

/** Newest first: the mail most likely to be opened is sorted first. */
export async function unclassifiedMessages(
  ownerId: string,
  limit: number,
): Promise<UnclassifiedRow[]> {
  return db
    .select({
      id: mailMessage.id,
      fromEmail: mailMessage.fromEmail,
      subject: mailMessage.subject,
      bodyText: mailMessage.bodyText,
    })
    .from(mailMessage)
    .where(and(eq(mailMessage.ownerId, ownerId), isNull(mailMessage.classifiedAt), liveMessage))
    .orderBy(desc(mailMessage.sentAt))
    .limit(limit)
}

/**
 * Writes a whole batch's verdicts at once.
 *
 * `classifiedAt` is stamped on every row, including the ones that fell back to
 * `other`/`low`. A row that stayed unclassified after being asked about would
 * be selected again on every future drain, forever.
 */
export async function applyClassifications(
  ownerId: string,
  results: { id: string; category: MailCategory; importance: MailImportance }[],
): Promise<number> {
  if (results.length === 0) return 0

  const classifiedAt = new Date()
  const writes = results.map((result) =>
    db
      .update(mailMessage)
      .set({ category: result.category, importance: result.importance, classifiedAt })
      .where(and(eq(mailMessage.id, result.id), eq(mailMessage.ownerId, ownerId))),
  )

  await db.batch(writes as [(typeof writes)[number], ...typeof writes])

  return results.length
}

export async function countUnclassified(ownerId: string): Promise<number> {
  const [row] = await db
    .select({ count: sql<number>`count(*)::int` })
    .from(mailMessage)
    .where(and(eq(mailMessage.ownerId, ownerId), isNull(mailMessage.classifiedAt), liveMessage))

  return row?.count ?? 0
}
