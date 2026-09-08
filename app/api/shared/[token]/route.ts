import { authorizeToken } from "@/lib/albums/authorize"
import { listAlbumPhotos, touchShareViewed } from "@/lib/albums/repository"

export const runtime = "nodejs"
export const dynamic = "force-dynamic"

/**
 * What a share link resolves to: the album's name and its photos.
 *
 * Unauthenticated by design — the token in the path *is* the credential. Every
 * way this can fail answers the same 404, so the endpoint cannot be used to
 * learn whether a token was ever valid.
 *
 * The owner's identity is deliberately absent from the response. A link
 * recipient is being shown photos, not told whose account they came from.
 */
export async function GET(
  request: Request,
  context: { params: Promise<{ token: string }> },
): Promise<Response> {
  const { token } = await context.params

  const auth = await authorizeToken(token, request)
  if (!auth.ok) return Response.json({ error: "not-found" }, { status: 404 })

  const photos = await listAlbumPhotos(auth.resolved.album.id)

  // Not awaited: the owner's "last opened" stamp is not worth delaying the
  // response for. `touchShareViewed` already swallows its own failure; the
  // catch here is what guarantees that staying true is not its callers' problem.
  void touchShareViewed(auth.resolved.shareId).catch(() => {})

  return Response.json(
    {
      album: { name: auth.resolved.album.name },
      // The client hides its download affordances from this, rather than
      // discovering the rule by getting a 404 from the chunk endpoint.
      canDownload: auth.access.download,
      photos,
    },
    // A share's contents change when the owner edits the album, and a stale
    // page would show photos that have since been removed.
    { headers: { "cache-control": "no-store" } },
  )
}
