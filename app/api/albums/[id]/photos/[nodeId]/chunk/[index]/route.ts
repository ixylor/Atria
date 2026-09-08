import { z } from "zod"
import { authorizeAlbum } from "@/lib/albums/authorize"
import { serveAlbumChunk } from "@/lib/albums/serve"

export const runtime = "nodejs"
export const dynamic = "force-dynamic"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

/** Original bytes from an album, for the owner or a Telegram recipient. */
export async function GET(
  request: Request,
  context: { params: Promise<{ id: string; nodeId: string; index: string }> },
): Promise<Response> {
  const { id, nodeId, index: rawIndex } = await context.params
  if (!z.uuid().safeParse(id).success || !z.uuid().safeParse(nodeId).success) return notFound()

  const index = Number(rawIndex)
  if (!Number.isInteger(index) || index < 0) {
    return Response.json({ error: "index-out-of-range" }, { status: 400 })
  }

  const auth = await authorizeAlbum(id, request)
  if (!auth.ok) return notFound()

  // A recipient granted view-only may look but not take. The owner's own
  // access always carries download, so this never blocks them.
  if (!auth.access.download) return notFound()

  return serveAlbumChunk({
    albumId: auth.album.id,
    albumOwnerId: auth.album.ownerId,
    nodeId,
    index,
    scope: "albums/chunk",
  })
}
