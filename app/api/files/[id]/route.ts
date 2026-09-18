import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { deleteNode } from "@/lib/drive/delete"

export const runtime = "nodejs"

/**
 * Removes one of the owner's files.
 *
 * Soft delete only — see `deleteNode`. A missing id and someone else's id
 * answer identically, so this can never be used to probe for a stranger's
 * file.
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

  const deleted = await deleteNode(session.user.id, id)
  if (!deleted) return Response.json({ error: "not-found" }, { status: 404 })

  return Response.json({ ok: true })
}
