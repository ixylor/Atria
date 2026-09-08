import { z } from "zod"
import { authorizeAlbum } from "@/lib/albums/authorize"
import { serveAlbumPreview } from "@/lib/albums/serve"

export const runtime = "nodejs"
export const dynamic = "force-dynamic"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

/**
 * A thumbnail from an album, for the owner or for a Telegram recipient.
 *
 * The owner-scoped `/api/files/:id/preview` cannot serve a recipient — it
 * authorises on owning the node, and a recipient owns nothing. This route
 * authorises on the album instead, which is the thing that was actually
 * shared.
 */
export async function GET(
  request: Request,
  context: { params: Promise<{ id: string; nodeId: string }> },
): Promise<Response> {
  const { id, nodeId } = await context.params
  if (!z.uuid().safeParse(id).success || !z.uuid().safeParse(nodeId).success) return notFound()

  const auth = await authorizeAlbum(id, request)
  if (!auth.ok) return notFound()

  return serveAlbumPreview({
    albumId: auth.album.id,
    albumOwnerId: auth.album.ownerId,
    nodeId,
    scope: "albums/preview",
  })
}
