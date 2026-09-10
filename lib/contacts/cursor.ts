/**
 * Keyset pagination over `(display_name, id)`.
 *
 * A cursor is the last row of the previous page rather than an offset, so
 * paging stays correct while contacts are being added — an offset skips or
 * repeats rows as the set shifts underneath it. Base64url because it travels in
 * a query string.
 */
export type ContactCursor = { displayName: string; id: string }

/**
 * A null byte separates the halves. It cannot appear in either: Postgres `text`
 * rejects it outright, so a display name can never contain one, and the id is a
 * uuid.
 */
const SEPARATOR = "\u0000"

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export function encodeCursor(cursor: ContactCursor): string {
  return Buffer.from(`${cursor.displayName}${SEPARATOR}${cursor.id}`, "utf8").toString("base64url")
}

/**
 * Null for anything malformed. A cursor arrives from the client and is
 * therefore untrusted: the id half is checked against the uuid shape before it
 * is ever compared against a column, so a forged cursor is a 400 rather than a
 * query.
 */
export function decodeCursor(raw: string): ContactCursor | null {
  const decoded = Buffer.from(raw, "base64url").toString("utf8")
  const separator = decoded.lastIndexOf(SEPARATOR)
  if (separator === -1) return null

  const id = decoded.slice(separator + 1)
  if (!UUID.test(id)) return null

  return { displayName: decoded.slice(0, separator), id }
}
