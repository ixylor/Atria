import { z } from "zod"
import { authorizeToken } from "@/lib/albums/authorize"
import { serveAlbumChunk } from "@/lib/albums/serve"

export const runtime = "nodejs"
export const dynamic = "force-dynamic"

// A fresh Response per call: a Response body is a single-use stream, so a
// shared instance serves the first 404 and throws on every one after it.
const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

/**
 * Original bytes of one chunk, for a viewer holding a share link.
 *
 * This stays a separate handler from the owner-scoped
 * `/api/files/:id/chunk/:index` rather than becoming a branch inside it: the
 * two authorise on entirely different grounds — a session versus a capability
 * — and folding them together would make it possible to weaken one while
 * editing the other. Everything after the decision is shared, in
 * `serveAlbumChunk`; on the client, `downloadFile` takes a `chunkUrl` so the
 * reassembly loop is written once too.
 */
export async function GET(
  request: Request,
  context: { params: Promise<{ token: string; nodeId: string; index: string }> },
): Promise<Response> {
  const { token, nodeId, index: rawIndex } = await context.params
  if (!z.uuid().safeParse(nodeId).success) return notFound()

  const index = Number(rawIndex)
  if (!Number.isInteger(index) || index < 0) {
    return Response.json({ error: "index-out-of-range" }, { status: 400 })
  }

  const auth = await authorizeToken(token, request)
  if (!auth.ok) return notFound()

  // The separate permission, and the whole difference between showing a photo
  // and handing over the original.
  if (!auth.access.download) return notFound()

  return serveAlbumChunk({
    albumId: auth.resolved.album.id,
    albumOwnerId: auth.resolved.album.ownerId,
    nodeId,
    index,
    scope: "shared/chunk",
  })
}
