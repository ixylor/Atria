import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { revokeShare } from "@/lib/albums/repository"

export const runtime = "nodejs"

/**
 * Revokes one grant.
 *
 * Top-level rather than nested under the album because a share id already
 * names exactly one grant, and `revokeShare` scopes the update to the calling
 * owner — so an album id in the path would be a second thing to validate that
 * proves nothing extra.
 *
 * Idempotent: revoking an already-revoked share answers 204 too. The caller
 * asked for a state, and that state holds.
 */
export async function DELETE(
  request: Request,
  context: { params: Promise<{ shareId: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { shareId } = await context.params
  if (!z.uuid().safeParse(shareId).success) {
    return Response.json({ error: "not-found" }, { status: 404 })
  }

  await revokeShare(shareId, session.user.id)
  return new Response(null, { status: 204 })
}
