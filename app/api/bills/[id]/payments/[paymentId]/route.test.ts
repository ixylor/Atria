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

const { DELETE } = await import("./route")

const BILL = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const PAYMENT = "33333333-3333-4333-8333-333333333333"
const params = (id = BILL, paymentId = PAYMENT) => ({ params: Promise.resolve({ id, paymentId }) })
const request = () =>
  new Request(`http://localhost:3000/api/bills/${BILL}/payments/${PAYMENT}`, { method: "DELETE" })

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  repo.softDeletePayment.mockResolvedValue(true)
})

afterEach(() => vi.clearAllMocks())

describe("DELETE /api/bills/[id]/payments/[paymentId]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await DELETE(request(), params())).status).toBe(401)
    expect(repo.softDeletePayment).not.toHaveBeenCalled()
  })

  it("undoes the payment", async () => {
    const response = await DELETE(request(), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ deleted: true })
    expect(repo.softDeletePayment).toHaveBeenCalledWith("user-1", BILL, PAYMENT)
  })

  it("answers 404 for a payment the caller does not own", async () => {
    repo.softDeletePayment.mockResolvedValue(false)

    expect((await DELETE(request(), params())).status).toBe(404)
  })

  it("answers 404 for either id malformed, without querying", async () => {
    expect((await DELETE(request(), params("nope"))).status).toBe(404)
    expect((await DELETE(request(), params(BILL, "nope"))).status).toBe(404)
    expect(repo.softDeletePayment).not.toHaveBeenCalled()
  })
})
