import { z } from "zod"
import { authorizeAlbum } from "@/lib/albums/authorize"
import { addAlbumItems, removeAlbumItems } from "@/lib/albums/repository"
import { MAX_ITEMS_PER_REQUEST } from "../../route"

export const runtime = "nodejs"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

const itemsBody = z.object({
  nodeIds: z.array(z.uuid()).min(1).max(MAX_ITEMS_PER_REQUEST),
})

/**
 * Adds photos to an album.
 *
 * `addAlbumItems` narrows the list to nodes this owner actually has before
 * inserting anything, so a guessed uuid is silently dropped rather than
 * published through the album's share link. The response reports how many
 * landed, which is how the client learns some were ignored.
 */
export async function POST(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const auth = await authorizeAlbum(id, request)
  // Adding is the owner's alone. Letting a recipient add would let them put
  // their own photos behind someone else's public link.
  if (!auth.ok || auth.access.as !== "owner") return notFound()

  const parsed = itemsBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  const added = await addAlbumItems(id, auth.album.ownerId, parsed.data.nodeIds)
  return Response.json({ added, requested: parsed.data.nodeIds.length })
}

export async function DELETE(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const auth = await authorizeAlbum(id, request)
  if (!auth.ok || auth.access.as !== "owner") return notFound()

  const parsed = itemsBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  // Removing a photo from an album never touches the file itself — the node
  // stays in the drive. Only the membership row goes.
  const removed = await removeAlbumItems(id, parsed.data.nodeIds)
  return Response.json({ removed })
}
