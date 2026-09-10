import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { MAIL_CATEGORIES, MAIL_IMPORTANCES } from "@/lib/db/schema"
import { decodeCursor, encodeCursor } from "@/lib/mail/cursor"
import { listMessages, type MessageFilters } from "@/lib/mail/repository"

export const runtime = "nodejs"

const PAGE_SIZE = 50

/**
 * The whole smart inbox is query parameters on this one endpoint:
 *
 * - nothing              — High and Medium only, the default view
 * - `importance=all`     — everything, unfiltered
 * - `importance=high`    — one band
 * - `category=finance`   — browse by category
 * - `q=`                 — full-text over subject, sender and body
 *
 * Unclassified mail always shows, whatever the importance filter: a message
 * that arrived a minute ago must not be invisible until the classifier
 * reaches it.
 */
const query = z.object({
  importance: z.union([z.literal("all"), z.enum(MAIL_IMPORTANCES)]).optional(),
  category: z.enum(MAIL_CATEGORIES).optional(),
  accountId: z.uuid().optional(),
  q: z.string().trim().min(1).max(200).optional(),
  unread: z.enum(["true", "false"]).optional(),
  cursor: z.string().optional(),
  limit: z.coerce.number().int().min(1).max(PAGE_SIZE).default(PAGE_SIZE),
})

export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const parsed = query.safeParse(Object.fromEntries(new URL(request.url).searchParams))
  if (!parsed.success) return Response.json({ error: "bad-request" }, { status: 400 })

  const { importance, category, accountId, q, unread, cursor: rawCursor, limit } = parsed.data

  // A cursor is client input. Malformed is a 400, not a query with a forged
  // id in it.
  const cursor = rawCursor ? decodeCursor(rawCursor) : null
  if (rawCursor && !cursor) return Response.json({ error: "bad-cursor" }, { status: 400 })

  const filters: MessageFilters = {
    importance: importance === "all" ? "all" : importance ? [importance] : undefined,
    category,
    accountId,
    query: q,
    unreadOnly: unread === "true",
  }

  const messages = await listMessages(session.user.id, filters, cursor, limit)
  const last = messages.at(-1)

  return Response.json({
    messages,
    // A full page implies there may be more. One wasted request at the end of
    // a list beats fetching an extra row on every request to find out.
    nextCursor: last && messages.length === limit ? encodeCursor({ sentAt: last.sentAt, id: last.id }) : null,
  })
}
