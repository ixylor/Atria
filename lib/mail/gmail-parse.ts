import type { RawAttachment, RawMessage } from "./provider"

/**
 * Gmail's message resource, flattened into something the rest of Atria can
 * hold. Everything MIME stops here.
 *
 * Kept free of `fetch` so it can be tested against captured payloads without a
 * network or a token — which matters, because the tree shapes below are the
 * part most likely to be wrong.
 */

export type GmailHeader = { name: string; value: string }

export type GmailPart = {
  mimeType?: string | null
  filename?: string | null
  headers?: GmailHeader[]
  body?: { size?: number; data?: string; attachmentId?: string }
  parts?: GmailPart[]
}

export type GmailMessage = {
  id: string
  threadId?: string | null
  labelIds?: string[]
  snippet?: string | null
  /** Milliseconds since the epoch, as a string. */
  internalDate?: string | null
  payload?: GmailPart
}

function header(headers: GmailHeader[] | undefined, name: string): string | null {
  const wanted = name.toLowerCase()
  // Case-insensitive: RFC 5322 says header names are, and Gmail passes
  // through whatever the sender wrote.
  return headers?.find((h) => h.name.toLowerCase() === wanted)?.value ?? null
}

/** Gmail encodes part bodies as base64url, which is not base64. */
function decodeBody(data: string | undefined): string | null {
  if (!data) return null
  return Buffer.from(data, "base64url").toString("utf8")
}

const ANGLE_ADDRESS = /^(.*)<([^>]*)>\s*$/

export function parseFrom(raw: string | null): { name: string | null; email: string } {
  if (!raw) return { name: null, email: "" }

  const match = ANGLE_ADDRESS.exec(raw.trim())
  if (!match) return { name: null, email: raw.trim().toLowerCase() }

  // The name half may be quoted, and is when it contains a comma.
  const name = match[1].trim().replace(/^"(.*)"$/, "$1").trim()
  // Addresses are matched and grouped, so they are lowercased. Names are only
  // ever displayed, so they are left exactly as the sender wrote them.
  return { name: name.length > 0 ? name : null, email: match[2].trim().toLowerCase() }
}

/**
 * Splits an address header on commas that are not inside quotes.
 *
 * `split(",")` is wrong here: `"Doe, John" <j@x.com>` is one address, and
 * splitting it yields two broken ones.
 */
export function parseAddressList(raw: string | null): string[] {
  if (!raw) return []

  const addresses: string[] = []
  let current = ""
  let quoted = false

  for (const char of raw) {
    if (char === '"') quoted = !quoted
    if (char === "," && !quoted) {
      addresses.push(current)
      current = ""
      continue
    }
    current += char
  }
  addresses.push(current)

  return addresses
    .map((address) => parseFrom(address).email)
    .filter((email) => email.length > 0)
}

/**
 * Depth-first walk of the part tree.
 *
 * A message with an attachment is usually multipart/mixed wrapping a
 * multipart/alternative, so a walk that only looks at the top level finds no
 * body at all. The first text part of each type wins — later ones are quoted
 * replies and footers.
 */
function walk(
  part: GmailPart | undefined,
  found: { text: string | null; html: string | null; attachments: RawAttachment[] },
): void {
  if (!part) return

  const mimeType = part.mimeType ?? null
  const filename = part.filename ?? ""
  const attachmentId = part.body?.attachmentId

  // A part is an attachment when it is named and there is something to fetch.
  // A named part with no attachment id — Gmail reports these for some
  // forwarded mail — would only ever produce a download link that 404s.
  if (filename.length > 0 && attachmentId) {
    found.attachments.push({
      filename,
      mimeType,
      size: part.body?.size ?? 0,
      providerAttachmentId: attachmentId,
    })
  } else if (mimeType === "text/plain" && found.text === null) {
    found.text = decodeBody(part.body?.data)
  } else if (mimeType === "text/html" && found.html === null) {
    found.html = decodeBody(part.body?.data)
  }

  for (const child of part.parts ?? []) walk(child, found)
}

export function parseGmailMessage(message: GmailMessage): RawMessage {
  const found: { text: string | null; html: string | null; attachments: RawAttachment[] } = {
    text: null,
    html: null,
    attachments: [],
  }
  walk(message.payload, found)

  const headers = message.payload?.headers
  const from = parseFrom(header(headers, "From"))

  return {
    providerMessageId: message.id,
    threadId: message.threadId ?? null,
    fromName: from.name,
    fromEmail: from.email,
    recipients: {
      to: parseAddressList(header(headers, "To")),
      cc: parseAddressList(header(headers, "Cc")),
      bcc: parseAddressList(header(headers, "Bcc")),
    },
    subject: header(headers, "Subject"),
    // internalDate is when Gmail received it, which is the only date on a
    // message that a sender cannot lie about. The `Date` header can be
    // anything at all.
    sentAt: new Date(Number(message.internalDate ?? 0)),
    snippet: message.snippet ?? null,
    bodyText: found.text,
    bodyHtml: found.html,
    isRead: !(message.labelIds ?? []).includes("UNREAD"),
    attachments: found.attachments,
  }
}
