import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { createAlbum, listAlbums, listAlbumsSharedWith } from "@/lib/albums/repository"

export const runtime = "nodejs"

/**
 * Long enough for a real title, short enough that the name is a label rather
 * than a description. Trimmed before the length is judged so trailing spaces
 * cannot buy room.
 */
export const ALBUM_NAME_MAX = 120

/**
 * A cap on one request, not on album size — a bigger selection simply arrives
 * as more than one call. It bounds the `in (...)` list the ownership check
 * builds, so a single request cannot ask Postgres to match ten thousand uuids.
 */
export const MAX_ITEMS_PER_REQUEST = 500

export const createAlbumBody = z.object({
  name: z.string().trim().min(1).max(ALBUM_NAME_MAX),
  // Optional so an empty album can be created and filled later.
  nodeIds: z.array(z.uuid()).max(MAX_ITEMS_PER_REQUEST).default([]),
})

export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const telegramId = (session.user as { telegramId?: string | null }).telegramId ?? null

  // Both lists in one response: the albums screen shows them as two sections,
  // and a second round trip for the shorter of the two is not worth it.
  const [mine, shared] = await Promise.all([
    listAlbums(session.user.id),
    telegramId === null ? Promise.resolve([]) : listAlbumsSharedWith(telegramId),
  ])

  return Response.json({ mine, shared })
}

export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const parsed = createAlbumBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  try {
    const album = await createAlbum(session.user.id, parsed.data.name, parsed.data.nodeIds)
    return Response.json({ album }, { status: 201 })
  } catch (error) {
    // The partial unique index on (owner, name) for live rows. A duplicate
    // name is the user's to resolve, so it is a 409 rather than a 500.
    if (isUniqueViolation(error)) {
      return Response.json({ error: "name-taken" }, { status: 409 })
    }
    throw error
  }
}

/**
 * Postgres 23505. Read off the driver's error rather than matched on a message
 * string, which changes between versions and locales.
 */
export function isUniqueViolation(error: unknown): boolean {
  return typeof error === "object" && error !== null && "code" in error && error.code === "23505"
}
