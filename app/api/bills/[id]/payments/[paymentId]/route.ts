import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { softDeletePayment } from "@/lib/bills/repository"

export const runtime = "nodejs"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

/** Undo a payment. Soft, so the occurrence can be paid again. */
export async function DELETE(
  request: Request,
  context: { params: Promise<{ id: string; paymentId: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id, paymentId } = await context.params
  if (!z.uuid().safeParse(id).success || !z.uuid().safeParse(paymentId).success) return notFound()

  if (!(await softDeletePayment(session.user.id, id, paymentId))) return notFound()
  return Response.json({ deleted: true })
}
