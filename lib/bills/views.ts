import { billState, daysInMonth, occurrences, type BillStatus, type Repeat } from "./schedule"

/** A live bill as the repository returns it. */
export type BillRecord = {
  id: string
  name: string
  amountMinor: number | null
  currency: string
  repeat: Repeat
  firstDueOn: string
  notes: string | null
}

/** A live payment, of a live bill, as the repository returns it. */
export type PaymentRecord = {
  id: string
  billId: string
  dueOn: string
  paidOn: string
  amountMinor: number
  currency: string
  note: string | null
  createdAt: Date
}

export type PaymentView = Omit<PaymentRecord, "billId" | "createdAt">

export type BillView = BillRecord & {
  status: BillStatus
  nextDueOn: string | null
  daysAway: number | null
  lastPayment: PaymentView | null
}

export type MonthSummary = {
  from: string
  to: string
  currency: string
  dueMinor: number
  paidMinor: number
  unknownCount: number
}

export function toPaymentView({ id, dueOn, paidOn, amountMinor, currency, note }: PaymentRecord): PaymentView {
  return { id, dueOn, paidOn, amountMinor, currency, note }
}

function newestFirst(a: PaymentRecord, b: PaymentRecord): number {
  if (a.paidOn !== b.paidOn) return a.paidOn < b.paidOn ? 1 : -1
  return b.createdAt.getTime() - a.createdAt.getTime()
}

const RANK: Record<BillStatus, number> = { overdue: 0, due: 1, done: 2 }

/**
 * Every bill with its status for `today`, most urgent first.
 *
 * Overdue before due before done, then by how soon, then by name — the order
 * a person would deal with them in.
 */
export function billViews(bills: BillRecord[], payments: PaymentRecord[], today: string): BillView[] {
  const byBill = new Map<string, PaymentRecord[]>()
  for (const p of payments) {
    const list = byBill.get(p.billId) ?? []
    list.push(p)
    byBill.set(p.billId, list)
  }

  return bills
    .map((b): BillView => {
      const own = [...(byBill.get(b.id) ?? [])].sort(newestFirst)
      const state = billState(b, new Set(own.map((p) => p.dueOn)), today)
      return { ...b, ...state, lastPayment: own.length > 0 ? toPaymentView(own[0]) : null }
    })
    .sort(
      (a, b) =>
        RANK[a.status] - RANK[b.status] ||
        (a.daysAway ?? 0) - (b.daysAway ?? 0) ||
        a.name.localeCompare(b.name),
    )
}

export function monthOf(today: string): { from: string; to: string } {
  const prefix = today.slice(0, 7)
  const days = daysInMonth(Number(today.slice(0, 4)), Number(today.slice(5, 7)))
  return { from: `${prefix}-01`, to: `${prefix}-${String(days).padStart(2, "0")}` }
}

/**
 * The calendar month containing `today`, at a glance.
 *
 * `dueMinor` adds the expected amount of every occurrence in the month; a bill
 * with no expected amount adds nothing and is counted in `unknownCount`.
 * `paidMinor` adds payments whose `dueOn` is in the month — "what this month's
 * bills cost", not "what left the account this month". Payments are only
 * counted when their bill is in `bills`, so a deleted bill's history can never
 * leak into the total even if a caller passes it in.
 */
export function monthSummary(bills: BillRecord[], payments: PaymentRecord[], today: string): MonthSummary {
  const { from, to } = monthOf(today)
  let dueMinor = 0
  let unknownCount = 0

  for (const b of bills) {
    const count = occurrences(b, from, to).length
    if (count === 0) continue
    if (b.amountMinor === null) unknownCount += 1
    else dueMinor += b.amountMinor * count
  }

  const live = new Set(bills.map((b) => b.id))
  const paidMinor = payments
    .filter((p) => live.has(p.billId) && p.dueOn >= from && p.dueOn <= to)
    .reduce((sum, p) => sum + p.amountMinor, 0)

  return { from, to, currency: "INR", dueMinor, paidMinor, unknownCount }
}

/** What the reminder needs: everything overdue, plus what is due within `within` days. */
export function dueWithin(views: BillView[], within: number): BillView[] {
  return views.filter(
    (v) => v.status === "overdue" || (v.status === "due" && (v.daysAway ?? Infinity) <= within),
  )
}
