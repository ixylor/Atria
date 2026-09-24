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

const { GET } = await import("./route")
const { DEFAULT_WITHIN_DAYS, MAX_WITHIN_DAYS } = await import("@/lib/bills/params")

const get = (query = "") => new Request(`http://localhost:3000/api/bills/due${query}`)

const base = { amountMinor: 100, currency: "INR", notes: null }
const insurance = { ...base, id: "i", name: "Insurance", repeat: "yearly", firstDueOn: "2025-03-01" }
const gym = { ...base, id: "g", name: "Gym", repeat: "monthly", firstDueOn: "2026-09-27" }
const netflix = { ...base, id: "n", name: "Netflix", repeat: "monthly", firstDueOn: "2026-09-28" }

const names = async (response: Response) =>
  (await response.json()).bills.map((b: { name: string }) => b.name)

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  repo.listBills.mockResolvedValue([insurance, gym, netflix])
  repo.listLivePayments.mockResolvedValue([])
})

afterEach(() => {
  vi.clearAllMocks()
  vi.useRealTimers()
})

describe("GET /api/bills/due", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(get())).status).toBe(401)
    expect(repo.listBills).not.toHaveBeenCalled()
  })

  it("returns overdue bills and those due within three days by default", async () => {
    const response = await GET(get("?today=2026-09-24"))
    const json = await response.clone().json()

    expect(response.status).toBe(200)
    expect(repo.listBills).toHaveBeenCalledWith("user-1")
    expect(json.within).toBe(DEFAULT_WITHIN_DAYS)
    expect(await names(response)).toEqual(["Insurance", "Gym"])
  })

  it("honours the window", async () => {
    expect(await names(await GET(get("?today=2026-09-24&within=4")))).toEqual(["Insurance", "Gym", "Netflix"])
    expect(await names(await GET(get("?today=2026-09-24&within=0")))).toEqual(["Insurance"])
  })

  it("defaults a junk window and caps a huge one", async () => {
    expect((await (await GET(get("?today=2026-09-24&within=abc"))).json()).within).toBe(DEFAULT_WITHIN_DAYS)
    expect((await (await GET(get("?today=2026-09-24&within=999"))).json()).within).toBe(MAX_WITHIN_DAYS)
  })

  it("falls back to the server's date without a usable today", async () => {
    vi.useFakeTimers({ toFake: ["Date"] })
    vi.setSystemTime(new Date("2026-09-24T12:00:00Z"))

    expect((await (await GET(get("?today=nope"))).json()).today).toBe("2026-09-24")
  })
})
