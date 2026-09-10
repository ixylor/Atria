/**
 * Keyset pagination over `(sent_at, id)`.
 *
 * The same shape as `lib/contacts/cursor.ts` and for the same reason: an
 * offset skips or repeats rows while a sync is writing underneath the reader,
 * which for an inbox is guaranteed rather than unlikely. `id` breaks ties
 * between messages that share a timestamp — bulk mail arrives in bursts that
 * share one to the millisecond.
 */
export type MessageCursor = { sentAt: Date; id: string }

/** A space cannot appear in either half: one is an ISO timestamp, one a uuid. */
const SEPARATOR = " "
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export function encodeCursor(cursor: MessageCursor): string {
  return Buffer.from(`${cursor.sentAt.toISOString()}${SEPARATOR}${cursor.id}`, "utf8").toString(
    "base64url",
  )
}

/** Null for anything malformed: a cursor is client input and reaches a query. */
export function decodeCursor(raw: string): MessageCursor | null {
  const decoded = Buffer.from(raw, "base64url").toString("utf8")
  const separator = decoded.lastIndexOf(SEPARATOR)
  if (separator === -1) return null

  const id = decoded.slice(separator + 1)
  if (!UUID.test(id)) return null

  const sentAt = new Date(decoded.slice(0, separator))
  if (Number.isNaN(sentAt.getTime())) return null

  return { sentAt, id }
}
