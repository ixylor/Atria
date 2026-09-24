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

const { PATCH, DELETE } = await import("./route")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const params = (id = ID) => ({ params: Promise.resolve({ id }) })
const request = (method: string, body?: unknown) =>
  new Request(`http://localhost:3000/api/bills/${ID}`, {
    method,
    headers: { "content-type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  })

const body = { name: "Rent", amountMinor: 1_600_000, repeat: "monthly", firstDueOn: "2026-10-05" }

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  repo.updateBill.mockImplementation(async (_o: string, id: string, input: object) => ({ id, currency: "INR", ...input }))
  repo.softDeleteBill.mockResolvedValue(true)
})

afterEach(() => vi.clearAllMocks())

describe("PATCH /api/bills/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await PATCH(request("PATCH", body), params())).status).toBe(401)
    expect(repo.updateBill).not.toHaveBeenCalled()
  })

  // Full replacement: an omitted optional field is cleared, not kept.
  it("replaces every editable field", async () => {
    const response = await PATCH(request("PATCH", body), params())

    expect(response.status).toBe(200)
    expect(repo.updateBill).toHaveBeenCalledWith("user-1", ID, {
      name: "Rent",
      amountMinor: 1_600_000,
      repeat: "monthly",
      firstDueOn: "2026-10-05",
      notes: null,
    })
    expect((await response.json()).bill).toMatchObject({ id: ID, amountMinor: 1_600_000 })
  })

  it("answers 404 for a bill the caller does not own", async () => {
    repo.updateBill.mockResolvedValue(null)

    expect((await PATCH(request("PATCH", body), params())).status).toBe(404)
  })

  it("answers 404 for a malformed id without querying", async () => {
    expect((await PATCH(request("PATCH", body), params("nope"))).status).toBe(404)
    expect(repo.updateBill).not.toHaveBeenCalled()
  })

  it("answers 400 for an invalid body", async () => {
    expect((await PATCH(request("PATCH", { ...body, repeat: "daily" }), params())).status).toBe(400)
    expect(repo.updateBill).not.toHaveBeenCalled()
  })
})

describe("DELETE /api/bills/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await DELETE(request("DELETE"), params())).status).toBe(401)
  })

  it("soft-deletes the bill", async () => {
    const response = await DELETE(request("DELETE"), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ deleted: true })
    expect(repo.softDeleteBill).toHaveBeenCalledWith("user-1", ID)
  })

  it("answers 404 for a bill the caller does not own", async () => {
    repo.softDeleteBill.mockResolvedValue(false)

    expect((await DELETE(request("DELETE"), params())).status).toBe(404)
  })

  it("answers 404 for a malformed id without querying", async () => {
    expect((await DELETE(request("DELETE"), params("nope"))).status).toBe(404)
    expect(repo.softDeleteBill).not.toHaveBeenCalled()
  })
})
