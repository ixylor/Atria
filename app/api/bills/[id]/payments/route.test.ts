import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession } = vi.hoisted(() => ({ getApiSession: vi.fn() }))
const repo = vi.hoisted(() => ({
  listBills: vi.fn(),
  listLivePayments: vi.fn(),
  getBill: vi.fn(),
  createBill: vi.fn(),
  updateBill: vi.fn(),
  softDeleteBill: vi.fn(),
  listPayments: vi.fn(),
  addPayment: vi.fn(),
  softDeletePayment: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/bills/repository", () => repo)

const { GET, POST } = await import("./route")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const params = (id = ID) => ({ params: Promise.resolve({ id }) })
const request = (method: string, body?: unknown) =>
  new Request(`http://localhost:3000/api/bills/${ID}/payments`, {
    method,
    headers: { "content-type": "application/json" },
    body: body === undefined ? undefined : typeof body === "string" ? body : JSON.stringify(body),
  })

const rent = {
  id: ID,
  name: "Rent",
  amountMinor: 1_500_000,
  currency: "INR",
  repeat: "monthly",
  firstDueOn: "2026-09-05",
  notes: null,
}
const stored = {
  id: "33333333-3333-4333-8333-333333333333",
  billId: ID,
  dueOn: "2026-09-05",
  paidOn: "2026-09-06",
  amountMinor: 1_500_000,
  currency: "INR",
  note: null,
  createdAt: new Date("2026-09-06T10:00:00Z"),
}
const pay = { dueOn: "2026-09-05", paidOn: "2026-09-06", amountMinor: 1_500_000 }

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  repo.getBill.mockResolvedValue(rent)
  repo.listPayments.mockResolvedValue([stored])
  repo.addPayment.mockResolvedValue(stored)
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/bills/[id]/payments", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(request("GET"), params())).status).toBe(401)
    expect(repo.getBill).not.toHaveBeenCalled()
  })

  it("returns the history without internal columns", async () => {
    const response = await GET(request("GET"), params())

    expect(response.status).toBe(200)
    expect(repo.listPayments).toHaveBeenCalledWith("user-1", ID)
    expect(await response.json()).toEqual({
      payments: [
        { id: stored.id, dueOn: "2026-09-05", paidOn: "2026-09-06", amountMinor: 1_500_000, currency: "INR", note: null },
      ],
    })
  })

  it("answers 404 for a bill the caller does not own", async () => {
    repo.getBill.mockResolvedValue(null)

    expect((await GET(request("GET"), params())).status).toBe(404)
    expect(repo.listPayments).not.toHaveBeenCalled()
  })

  it("answers 404 for a malformed id without querying", async () => {
    expect((await GET(request("GET"), params("nope"))).status).toBe(404)
    expect(repo.getBill).not.toHaveBeenCalled()
  })
})

describe("POST /api/bills/[id]/payments", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(request("POST", pay), params())).status).toBe(401)
    expect(repo.addPayment).not.toHaveBeenCalled()
  })

  it("records the payment", async () => {
    const response = await POST(request("POST", { ...pay, note: "  UPI  " }), params())

    expect(response.status).toBe(201)
    expect(repo.addPayment).toHaveBeenCalledWith("user-1", ID, {
      dueOn: "2026-09-05",
      paidOn: "2026-09-06",
      amountMinor: 1_500_000,
      note: "UPI",
    })
    expect((await response.json()).payment).toMatchObject({ id: stored.id, dueOn: "2026-09-05" })
  })

  it("accepts paying an occurrence in advance", async () => {
    expect((await POST(request("POST", { ...pay, dueOn: "2026-11-05" }), params())).status).toBe(201)
  })

  it("answers 409 when that occurrence is already paid", async () => {
    repo.addPayment.mockRejectedValue({ code: "23505" })

    const response = await POST(request("POST", pay), params())

    expect(response.status).toBe(409)
    expect(await response.json()).toEqual({ error: "already-paid" })
  })

  it("answers 409 when the driver wraps the violation", async () => {
    repo.addPayment.mockRejectedValue({ message: "Failed query", cause: { code: "23505" } })

    expect((await POST(request("POST", pay), params())).status).toBe(409)
  })

  it("rethrows any other database failure", async () => {
    repo.addPayment.mockRejectedValue(new Error("connection reset"))

    await expect(POST(request("POST", pay), params())).rejects.toThrow("connection reset")
  })

  it("answers 400 when the date is not an occurrence of the bill", async () => {
    const response = await POST(request("POST", { ...pay, dueOn: "2026-09-06" }), params())

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "not-an-occurrence" })
    expect(repo.addPayment).not.toHaveBeenCalled()
  })

  it("answers 400 for an occurrence before the first due date", async () => {
    expect((await POST(request("POST", { ...pay, dueOn: "2026-08-05" }), params())).status).toBe(400)
    expect(repo.addPayment).not.toHaveBeenCalled()
  })

  it.each([
    ["a zero amount", { ...pay, amountMinor: 0 }],
    ["a missing amount", { dueOn: pay.dueOn, paidOn: pay.paidOn }],
    ["an amount over 10^12 paise", { ...pay, amountMinor: 1_000_000_000_001 }],
    ["a paid date that does not exist", { ...pay, paidOn: "2026-09-31" }],
    ["a note over 500 characters", { ...pay, note: "x".repeat(501) }],
  ])("answers 400 for %s", async (_label, bad) => {
    expect((await POST(request("POST", bad), params())).status).toBe(400)
    expect(repo.addPayment).not.toHaveBeenCalled()
  })

  it("answers 400 for a body that is not JSON", async () => {
    expect((await POST(request("POST", "{nope"), params())).status).toBe(400)
  })

  it("answers 404 for a bill the caller does not own", async () => {
    repo.getBill.mockResolvedValue(null)

    expect((await POST(request("POST", pay), params())).status).toBe(404)
    expect(repo.addPayment).not.toHaveBeenCalled()
  })

  it("answers 404 for a malformed id without querying", async () => {
    expect((await POST(request("POST", pay), params("nope"))).status).toBe(404)
    expect(repo.getBill).not.toHaveBeenCalled()
  })
})
