import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { addPayment, getBill, listPayments } from "@/lib/bills/repository"
import { isOccurrence } from "@/lib/bills/schedule"
import { toPaymentView } from "@/lib/bills/views"
import { isUniqueViolation } from "@/lib/db/errors"
import { amountMinorSchema, fullDateSchema } from "../../route"

export const runtime = "nodejs"

export const MAX_PAYMENT_NOTE = 500

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

export const paymentBody = z.object({
  /** The occurrence being paid — must be one of the bill's due dates. */
  dueOn: fullDateSchema,
  /** When the money actually left. Often not the due date. */
  paidOn: fullDateSchema,
  amountMinor: amountMinorSchema,
  note: z.string().trim().max(MAX_PAYMENT_NOTE).nullish(),
})

export async function GET(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()
  if (!(await getBill(session.user.id, id))) return notFound()

  const payments = await listPayments(session.user.id, id)
  return Response.json({ payments: payments.map(toPaymentView) })
}

/**
 * Marks one occurrence paid.
 *
 * Idempotency is the database's job: the partial unique index on
 * `(bill_id, due_on)` for live rows means a double tap — or the notification's
 * "Mark paid" racing the app — produces one row and one 409, never two
 * payments. The occurrence check stops a payment being filed against a date the
 * bill never falls on, which would otherwise sit in history marking nothing.
 */
export async function POST(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const parsed = paymentBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  const found = await getBill(session.user.id, id)
  if (!found) return notFound()
  if (!isOccurrence(found, parsed.data.dueOn)) {
    return Response.json({ error: "not-an-occurrence" }, { status: 400 })
  }

  try {
    const payment = await addPayment(session.user.id, id, {
      dueOn: parsed.data.dueOn,
      paidOn: parsed.data.paidOn,
      amountMinor: parsed.data.amountMinor,
      note: parsed.data.note ? parsed.data.note : null,
    })
    return Response.json({ payment: toPaymentView(payment) }, { status: 201 })
  } catch (error) {
    if (isUniqueViolation(error)) return Response.json({ error: "already-paid" }, { status: 409 })
    throw error
  }
}
