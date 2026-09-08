import { z } from "zod"
import { authorizeAlbum } from "@/lib/albums/authorize"
import { deleteAlbum, listAlbumPhotos, listShares, renameAlbum } from "@/lib/albums/repository"
import { ALBUM_NAME_MAX, isUniqueViolation } from "../route"

export const runtime = "nodejs"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

const renameBody = z.object({ name: z.string().trim().min(1).max(ALBUM_NAME_MAX) })

/**
 * The album and its photos, for the owner or for someone it was shared with
 * over Telegram.
 *
 * Shares are listed only for the owner. A recipient has no business seeing who
 * else the album went to.
 */
export async function GET(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const auth = await authorizeAlbum(id, request)
  if (!auth.ok) return notFound()

  const [photos, shares] = await Promise.all([
    listAlbumPhotos(id),
    auth.access.as === "owner" ? listShares(id) : Promise.resolve([]),
  ])

  return Response.json({
    album: { id: auth.album.id, name: auth.album.name },
    access: auth.access,
    photos,
    shares,
  })
}

export async function PATCH(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const auth = await authorizeAlbum(id, request)
  // Only the owner renames. A recipient who can view gets the same 404 as a
  // stranger rather than a 403, so the two are indistinguishable from outside.
  if (!auth.ok || auth.access.as !== "owner") return notFound()

  const parsed = renameBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  try {
    await renameAlbum(id, parsed.data.name)
  } catch (error) {
    if (isUniqueViolation(error)) return Response.json({ error: "name-taken" }, { status: 409 })
    throw error
  }

  return Response.json({ album: { id, name: parsed.data.name } })
}

/**
 * Soft-deletes the album. Every share into it stops resolving as a
 * consequence — `decideAccess` checks `deletedAt` first — so this doubles as
 * "revoke everything".
 */
export async function DELETE(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const auth = await authorizeAlbum(id, request)
  if (!auth.ok || auth.access.as !== "owner") return notFound()

  await deleteAlbum(id)
  return new Response(null, { status: 204 })
}
