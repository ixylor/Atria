import { describe, expect, it } from "vitest"
import { billViews, dueWithin, monthOf, monthSummary, type BillRecord, type PaymentRecord } from "./views"

const TODAY = "2026-09-24"

const record = (over: Partial<BillRecord> & Pick<BillRecord, "id" | "name">): BillRecord => ({
  amountMinor: null,
  currency: "INR",
  repeat: "monthly",
  firstDueOn: "2026-09-05",
  notes: null,
  ...over,
})

const payment = (
  over: Partial<PaymentRecord> & Pick<PaymentRecord, "id" | "billId" | "dueOn">,
): PaymentRecord => ({
  paidOn: over.dueOn,
  amountMinor: 100,
  currency: "INR",
  note: null,
  createdAt: new Date("2026-09-01T00:00:00Z"),
  ...over,
})

const rent = record({ id: "rent", name: "Rent", amountMinor: 1_500_000, firstDueOn: "2026-08-05" })
const power = record({ id: "power", name: "Power", firstDueOn: "2026-09-12" })
const insurance = record({
  id: "insurance",
  name: "Insurance",
  repeat: "yearly",
  firstDueOn: "2025-03-01",
  amountMinor: 500_000,
})
const netflix = record({ id: "netflix", name: "Netflix", firstDueOn: "2026-09-28", amountMinor: 64_900 })
const laptop = record({
  id: "laptop",
  name: "Laptop",
  repeat: "once",
  firstDueOn: "2026-09-10",
  amountMinor: 20_000,
})
const bills = [rent, power, insurance, netflix, laptop]

const payments = [
  payment({ id: "p1", billId: "rent", dueOn: "2026-08-05", paidOn: "2026-08-04", amountMinor: 1_500_000 }),
  payment({ id: "p2", billId: "rent", dueOn: "2026-09-05", paidOn: "2026-09-06", amountMinor: 1_500_000 }),
  payment({ id: "p3", billId: "power", dueOn: "2026-09-12", paidOn: "2026-09-13", amountMinor: 231_000 }),
  payment({ id: "p4", billId: "laptop", dueOn: "2026-09-10", amountMinor: 20_000 }),
  // A payment whose bill is gone (deleted) must never be counted.
  payment({ id: "ghost", billId: "gone", dueOn: "2026-09-01", amountMinor: 999 }),
]

describe("billViews", () => {
  const views = billViews(bills, payments, TODAY)

  it("orders overdue first, then soonest due, then done", () => {
    expect(views.map((v) => v.id)).toEqual(["insurance", "netflix", "rent", "power", "laptop"])
  })

  it("puts status, next due date and days away on each bill", () => {
    expect(views.find((v) => v.id === "insurance")).toMatchObject({
      status: "overdue",
      nextDueOn: "2025-03-01",
    })
    expect(views.find((v) => v.id === "rent")).toMatchObject({
      status: "due",
      nextDueOn: "2026-10-05",
      daysAway: 11,
    })
    expect(views.find((v) => v.id === "laptop")).toMatchObject({
      status: "done",
      nextDueOn: null,
      daysAway: null,
    })
  })

  it("attaches the most recently paid payment, without internal columns", () => {
    expect(views.find((v) => v.id === "rent")?.lastPayment).toEqual({
      id: "p2",
      dueOn: "2026-09-05",
      paidOn: "2026-09-06",
      amountMinor: 1_500_000,
      currency: "INR",
      note: null,
    })
    expect(views.find((v) => v.id === "netflix")?.lastPayment).toBeNull()
  })

  it("breaks a same-day tie by when the payment was recorded", () => {
    const [view] = billViews(
      [rent],
      [
        payment({ id: "old", billId: "rent", dueOn: "2026-08-05", paidOn: "2026-09-06" }),
        payment({
          id: "new",
          billId: "rent",
          dueOn: "2026-09-05",
          paidOn: "2026-09-06",
          createdAt: new Date("2026-09-06T10:00:00Z"),
        }),
      ],
      TODAY,
    )
    expect(view.lastPayment?.id).toBe("new")
  })
})

describe("monthOf", () => {
  it("spans the calendar month containing today", () => {
    expect(monthOf("2026-09-24")).toEqual({ from: "2026-09-01", to: "2026-09-30" })
    expect(monthOf("2028-02-10")).toEqual({ from: "2028-02-01", to: "2028-02-29" })
  })
})

describe("monthSummary", () => {
  it("adds expected amounts due this month and payments for this month's dates", () => {
    expect(monthSummary(bills, payments, TODAY)).toEqual({
      from: "2026-09-01",
      to: "2026-09-30",
      currency: "INR",
      // rent 15,000 + netflix 649 + laptop 200; insurance falls in March.
      dueMinor: 1_584_900,
      // rent Sep + power Sep + laptop; rent Aug and the ghost are excluded.
      paidMinor: 1_751_000,
      // power has no expected amount.
      unknownCount: 1,
    })
  })

  it("is all zeros with no bills", () => {
    expect(monthSummary([], [], TODAY)).toMatchObject({ dueMinor: 0, paidMinor: 0, unknownCount: 0 })
  })
})

describe("dueWithin", () => {
  const views = billViews(bills, payments, TODAY)

  it("keeps everything overdue and what is due within the window", () => {
    expect(dueWithin(views, 3).map((v) => v.id)).toEqual(["insurance"])
    expect(dueWithin(views, 4).map((v) => v.id)).toEqual(["insurance", "netflix"])
  })

  it("never includes a done bill", () => {
    expect(dueWithin(views, 365).map((v) => v.id)).not.toContain("laptop")
  })
})
