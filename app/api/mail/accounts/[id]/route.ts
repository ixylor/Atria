import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { disconnectAccount } from "@/lib/mail/repository"

export const runtime = "nodejs"

/**
 * Disconnects a mailbox.
 *
 * The synced messages stay. They were already fetched, and losing a year of
 * searchable mail because a token was revoked would be a nasty surprise; the
 * tokens themselves are dropped, so nothing live remains.
 */
export async function DELETE(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) {
    return Response.json({ error: "not-found" }, { status: 404 })
  }

  const disconnected = await disconnectAccount(session.user.id, id)
  if (!disconnected) return Response.json({ error: "not-found" }, { status: 404 })

  return Response.json({ disconnected: true })
}
