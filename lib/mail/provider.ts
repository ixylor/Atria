import type { MailAccountStatus, MailProviderName } from "@/lib/db/schema"

/**
 * The seam every provider implements. Gmail is the only one in phase 1; Yahoo
 * arrives behind this interface without anything above it changing.
 *
 * Everything here is provider-neutral by construction: a `RawMessage` has no
 * MIME parts, no label ids and no history cursors in it, because flattening
 * those is each provider module's job and no caller should learn what a MIME
 * part is.
 */

export type Tokens = {
  accessToken: string
  refreshToken: string
  /** Absolute, not a duration — a duration is only meaningful at the instant it was issued. */
  expiresAt: Date
}

export type RawAttachment = {
  filename: string
  mimeType: string | null
  size: number
  providerAttachmentId: string
}

export type RawMessage = {
  providerMessageId: string
  threadId: string | null
  fromName: string | null
  fromEmail: string
  recipients: { to: string[]; cc: string[]; bcc: string[] }
  subject: string | null
  sentAt: Date
  snippet: string | null
  bodyText: string | null
  bodyHtml: string | null
  isRead: boolean
  attachments: RawAttachment[]
}

export type FetchPage = {
  messages: RawMessage[]
  /** Where the next call resumes. Null when there is nothing after this page. */
  cursor: string | null
  done: boolean
}

/** What a provider needs about an account, without dragging the whole row in. */
export type ProviderAccount = {
  id: string
  provider: MailProviderName
  email: string
  accessToken: string
  status: MailAccountStatus
  syncWindowDays: number | null
}

export interface MailProvider {
  readonly name: MailProviderName

  /** The URL to send the browser to for consent. */
  authorizeUrl(state: string, redirectUri: string): string
  exchangeCode(code: string, redirectUri: string): Promise<Tokens & { email: string }>
  refresh(refreshToken: string): Promise<Tokens>

  /** Walk backwards through history on first connect. */
  backfill(account: ProviderAccount, cursor: string | null, limit: number): Promise<FetchPage>
  /** What changed since `historyId`. */
  incremental(
    account: ProviderAccount,
    historyId: string | null,
    limit: number,
  ): Promise<FetchPage & { historyId: string | null }>

  fetchAttachment(
    account: ProviderAccount,
    providerMessageId: string,
    providerAttachmentId: string,
  ): Promise<{ body: ReadableStream<Uint8Array> | Uint8Array; mimeType: string | null }>

  markRead(account: ProviderAccount, providerMessageId: string, read: boolean): Promise<void>
}

/**
 * A provider failure the caller can act on, rather than a bare `Error`.
 *
 * `reauth` means the token is dead and no retry will help — the account goes
 * to `reauth_required`. `rateLimited` and `transient` both mean "try later",
 * and the difference is only whether the provider told us when.
 */
export class ProviderError extends Error {
  constructor(
    message: string,
    readonly kind: "reauth" | "rateLimited" | "transient" | "permanent",
    readonly retryAfterSeconds: number | null = null,
  ) {
    super(message)
    this.name = "ProviderError"
  }
}
