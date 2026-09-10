import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listBalances } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  listBalances: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/ledger/repository", () => ({
  listBalances,
  listEntries: vi.fn(),
  addEntry: vi.fn(),
  balanceFor: vi.fn(),
  softDeleteEntry: vi.fn(),
}))

const { GET } = await import("./route")

const get = () => new Request("http://localhost:3000/api/ledger/balances")

const owesYou = {
  contactId: "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee",
  displayName: "Asha",
  currency: "INR",
  balanceMinor: 300000,
}
const youOwe = {
  contactId: "bbbbbbbb-bbbb-4ccc-8ddd-eeeeeeeeeeee",
  displayName: "Ravi",
  currency: "INR",
  balanceMinor: -120000,
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listBalances.mockResolvedValue([])
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/ledger/balances", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(get())).status).toBe(401)
    expect(listBalances).not.toHaveBeenCalled()
  })

  it("returns nothing when no money is owed either way", async () => {
    const response = await GET(get())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ balances: [], totals: [] })
  })

  // Not one net number: "₹1,800 up overall" hides that it is two different
  // people and two different conversations.
  it("totals the two directions separately", async () => {
    listBalances.mockResolvedValue([owesYou, youOwe])

    const response = await GET(get())

    expect(await response.json()).toEqual({
      balances: [owesYou, youOwe],
      totals: [{ currency: "INR", owedToYou: 300000, owedByYou: 120000 }],
    })
  })

  it("keeps currencies apart rather than summing them into a meaningless number", async () => {
    listBalances.mockResolvedValue([owesYou, { ...youOwe, currency: "USD", balanceMinor: -5000 }])

    const { totals } = await (await GET(get())).json()

    expect(totals).toEqual([
      { currency: "INR", owedToYou: 300000, owedByYou: 0 },
      { currency: "USD", owedToYou: 0, owedByYou: 5000 },
    ])
  })
})
