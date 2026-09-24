import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { softDeleteBill, updateBill } from "@/lib/bills/repository"
import { billBody, toBillInput } from "../route"

export const runtime = "nodejs"

/** Missing and someone else's answer identically, so ids cannot be probed. */
const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

/**
 * A full replacement of the editable fields, as `PATCH /api/events/:id`: an
 * omitted `notes` or `amountMinor` clears it, which is what an edit form that
 * emptied the box submits. Existing payments are kept even when the schedule
 * moves; a payment whose date is no longer an occurrence just stops counting.
 */
export async function PATCH(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const parsed = billBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  const updated = await updateBill(session.user.id, id, toBillInput(parsed.data))
  if (!updated) return notFound()

  return Response.json({ bill: updated })
}

export async function DELETE(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  if (!(await softDeleteBill(session.user.id, id))) return notFound()
  return Response.json({ deleted: true })
}
