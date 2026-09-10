import type { MailCategory, MailImportance } from "@/lib/db/schema"

/**
 * What the client holds. Identical to the repository's row except that
 * `sentAt` is an ISO string: a Date does not survive the server/client
 * boundary, and the API returns a string anyway.
 */
export type MailListItem = {
  id: string
  accountId: string
  fromName: string | null
  fromEmail: string
  subject: string | null
  snippet: string | null
  sentAt: string
  isRead: boolean
  category: MailCategory | null
  importance: MailImportance | null
  hasAttachments: boolean
}

export type MailDetail = MailListItem & {
  bodyText: string | null
  bodyHtml: string | null
  recipients: { to: string[]; cc: string[]; bcc: string[] }
  attachments: { id: string; filename: string; mimeType: string | null; size: number }[]
}

export type MailAccount = {
  id: string
  provider: "gmail" | "yahoo"
  email: string
  status: "active" | "reauth_required" | "disconnected"
  syncWindowDays: number | null
  backfillDone: boolean
  lastSyncedAt: string | Date | null
}
