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

const { GET, POST, MAX_AMOUNT_MINOR } = await import("./route")

const get = (query = "") => new Request(`http://localhost:3000/api/bills${query}`)
const post = (body: unknown) =>
  new Request("http://localhost:3000/api/bills", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: typeof body === "string" ? body : JSON.stringify(body),
  })

const rent = {
  id: "11111111-1111-4111-8111-111111111111",
  name: "Rent",
  amountMinor: 1_500_000,
  currency: "INR",
  repeat: "monthly",
  firstDueOn: "2026-09-05",
  notes: null,
}
const netflix = { ...rent, id: "22222222-2222-4222-8222-222222222222", name: "Netflix", amountMinor: 64_900, firstDueOn: "2026-09-28" }
const rentPaid = {
  id: "33333333-3333-4333-8333-333333333333",
  billId: rent.id,
  dueOn: "2026-09-05",
  paidOn: "2026-09-05",
  amountMinor: 1_500_000,
  currency: "INR",
  note: null,
  createdAt: new Date("2026-09-05T10:00:00Z"),
}

const body = { name: "Rent", amountMinor: 1_500_000, repeat: "monthly", firstDueOn: "2026-10-05" }

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  repo.listBills.mockResolvedValue([])
  repo.listLivePayments.mockResolvedValue([])
  repo.createBill.mockImplementation(async (_owner: string, input: object) => ({ id: rent.id, currency: "INR", ...input }))
})

afterEach(() => {
  vi.clearAllMocks()
  vi.useRealTimers()
})

describe("GET /api/bills", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(get())).status).toBe(401)
    expect(repo.listBills).not.toHaveBeenCalled()
  })

  it("returns each bill's status and the month summary for the phone's date", async () => {
    repo.listBills.mockResolvedValue([rent, netflix])
    repo.listLivePayments.mockResolvedValue([rentPaid])

    const response = await GET(get("?today=2026-09-24"))
    const json = await response.json()

    expect(response.status).toBe(200)
    expect(repo.listBills).toHaveBeenCalledWith("user-1")
    expect(repo.listLivePayments).toHaveBeenCalledWith("user-1")
    expect(json.today).toBe("2026-09-24")
    expect(json.bills.map((b: { name: string }) => b.name)).toEqual(["Netflix", "Rent"])
    expect(json.bills[0]).toMatchObject({ status: "due", nextDueOn: "2026-09-28", daysAway: 4, lastPayment: null })
    expect(json.bills[1]).toMatchObject({
      status: "due",
      nextDueOn: "2026-10-05",
      daysAway: 11,
      lastPayment: { id: rentPaid.id, dueOn: "2026-09-05", amountMinor: 1_500_000 },
    })
    expect(json.month).toEqual({
      from: "2026-09-01",
      to: "2026-09-30",
      currency: "INR",
      dueMinor: 1_564_900,
      paidMinor: 1_500_000,
      unknownCount: 0,
    })
  })

  it("falls back to the server's date when today is missing or not a date", async () => {
    vi.useFakeTimers({ toFake: ["Date"] })
    vi.setSystemTime(new Date("2026-09-24T12:00:00Z"))

    expect((await (await GET(get())).json()).today).toBe("2026-09-24")
    expect((await (await GET(get("?today=2026-02-30"))).json()).today).toBe("2026-09-24")
  })
})

describe("POST /api/bills", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(post(body))).status).toBe(401)
    expect(repo.createBill).not.toHaveBeenCalled()
  })

  it("creates a bill for the caller", async () => {
    const response = await POST(post({ ...body, name: "  Rent  ", notes: "Landlord: Mr Rao" }))

    expect(response.status).toBe(201)
    expect(repo.createBill).toHaveBeenCalledWith("user-1", {
      name: "Rent",
      amountMinor: 1_500_000,
      repeat: "monthly",
      firstDueOn: "2026-10-05",
      notes: "Landlord: Mr Rao",
    })
    expect((await response.json()).bill).toMatchObject({ id: rent.id, name: "Rent" })
  })

  it("stores a missing amount as varies and a blank note as none", async () => {
    await POST(post({ name: "Power", repeat: "monthly", firstDueOn: "2026-10-12", notes: "   " }))

    expect(repo.createBill).toHaveBeenCalledWith("user-1", expect.objectContaining({ amountMinor: null, notes: null }))
  })

  it("accepts the largest allowed amount", async () => {
    expect((await POST(post({ ...body, amountMinor: MAX_AMOUNT_MINOR }))).status).toBe(201)
  })

  it.each([
    ["an empty name", { ...body, name: "   " }],
    ["a name over 200 characters", { ...body, name: "x".repeat(201) }],
    ["a zero amount", { ...body, amountMinor: 0 }],
    ["a fractional amount", { ...body, amountMinor: 12.5 }],
    ["an amount over 10^12 paise", { ...body, amountMinor: 1_000_000_000_001 }],
    ["an unknown repeat", { ...body, repeat: "weekly" }],
    ["a date that does not exist", { ...body, firstDueOn: "2026-02-30" }],
    ["a date without a year", { ...body, firstDueOn: "--10-05" }],
    ["notes over 10 000 characters", { ...body, notes: "x".repeat(10_001) }],
  ])("rejects %s", async (_label, bad) => {
    expect((await POST(post(bad))).status).toBe(400)
    expect(repo.createBill).not.toHaveBeenCalled()
  })

  it("rejects a body that is not JSON", async () => {
    expect((await POST(post("{not json"))).status).toBe(400)
  })
})
