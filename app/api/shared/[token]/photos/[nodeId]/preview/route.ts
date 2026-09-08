import { z } from "zod"
import { authorizeToken } from "@/lib/albums/authorize"
import { serveAlbumPreview } from "@/lib/albums/serve"

export const runtime = "nodejs"
export const dynamic = "force-dynamic"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

/**
 * A thumbnail from a shared album, for a viewer with no session. The token in
 * the path is the credential; `serveAlbumPreview` enforces that the node is
 * actually in that album and belongs to its owner.
 */
export async function GET(
  request: Request,
  context: { params: Promise<{ token: string; nodeId: string }> },
): Promise<Response> {
  const { token, nodeId } = await context.params
  if (!z.uuid().safeParse(nodeId).success) return notFound()

  const auth = await authorizeToken(token, request)
  if (!auth.ok) return notFound()

  return serveAlbumPreview({
    albumId: auth.resolved.album.id,
    albumOwnerId: auth.resolved.album.ownerId,
    nodeId,
    scope: "shared/preview",
  })
}
