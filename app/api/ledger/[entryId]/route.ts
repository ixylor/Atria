import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { softDeleteEntry } from "@/lib/ledger/repository"

export const runtime = "nodejs"

/**
 * Removes one entry.
 *
 * Addressed by entry id rather than nested under its contact: an entry belongs
 * to exactly one owner and the ownership check reads that column directly, so
 * the contact in the path would be decoration a caller could get wrong.
 *
 * Soft, so a balance that changed can still be explained afterwards.
 */
export async function DELETE(
  request: Request,
  context: { params: Promise<{ entryId: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { entryId } = await context.params
  const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

  if (!z.uuid().safeParse(entryId).success) return notFound()
  if (!(await softDeleteEntry(session.user.id, entryId))) return notFound()

  return Response.json({ deleted: true })
}
