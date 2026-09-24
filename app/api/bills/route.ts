import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { isFullDate, todayFrom } from "@/lib/bills/params"
import { createBill, listBills, listLivePayments, type BillInput } from "@/lib/bills/repository"
import { billViews, monthSummary } from "@/lib/bills/views"

export const runtime = "nodejs"

export const MAX_NAME = 200
export const MAX_NOTES = 10_000
/** 10^12 paise is ₹1,000 crore — far past any household bill, far inside 2^53. */
export const MAX_AMOUNT_MINOR = 1_000_000_000_000

/** Whole paise, always positive. */
export const amountMinorSchema = z.int().min(1).max(MAX_AMOUNT_MINOR)
export const fullDateSchema = z.string().refine(isFullDate, { message: "not a full date" })

export const billBody = z.object({
  name: z.string().trim().min(1).max(MAX_NAME),
  /** Absent or null means the amount varies. */
  amountMinor: amountMinorSchema.nullish(),
  repeat: z.enum(["monthly", "yearly", "once"]),
  firstDueOn: fullDateSchema,
  notes: z.string().max(MAX_NOTES).nullish(),
})

export type BillBody = z.infer<typeof billBody>

/** Every optional resolved to an explicit value, so PATCH is a full replacement. */
export function toBillInput(body: BillBody): BillInput {
  return {
    name: body.name,
    amountMinor: body.amountMinor ?? null,
    repeat: body.repeat,
    firstDueOn: body.firstDueOn,
    notes: body.notes && body.notes.trim().length > 0 ? body.notes : null,
  }
}

/**
 * Every bill with its status for the phone's date, plus the month at a glance.
 *
 * One endpoint behind the Money tab. Statuses are computed here rather than
 * stored, from the bill's anchor and its live payments — see `schedule.ts`.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const today = todayFrom(new URL(request.url).searchParams.get("today"))
  const [bills, payments] = await Promise.all([
    listBills(session.user.id),
    listLivePayments(session.user.id),
  ])

  return Response.json({
    today,
    bills: billViews(bills, payments, today),
    month: monthSummary(bills, payments, today),
  })
}

export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const parsed = billBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  const created = await createBill(session.user.id, toBillInput(parsed.data))
  return Response.json({ bill: created }, { status: 201 })
}
