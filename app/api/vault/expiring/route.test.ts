import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listExpiring, countDocuments } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  listExpiring: vi.fn(),
  countDocuments: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/vault/repository", () => ({ listExpiring, countDocuments }))

const { GET } = await import("./route")

const get = (query = "") => new Request(`http://localhost:3000/api/vault/expiring${query}`)

const row = (over: Record<string, unknown> = {}) => ({
  id: "d1",
  type: "passport",
  title: null,
  holderContactId: "c1",
  holderName: "Papa",
  number: "P1234567",
  issuedOn: null,
  expiresOn: "2026-10-24",
  notes: null,
  createdAt: new Date("2026-01-01T00:00:00Z"),
  updatedAt: new Date("2026-01-01T00:00:00Z"),
  ...over,
})

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listExpiring.mockResolvedValue([])
  countDocuments.mockResolvedValue(0)
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/vault/expiring", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(get())).status).toBe(401)
    expect(listExpiring).not.toHaveBeenCalled()
  })

  it("asks for everything up to today plus the window, defaulting to 90 days", async () => {
    const body = await (await GET(get("?today=2026-09-24"))).json()

    expect(listExpiring).toHaveBeenCalledWith("user-1", "2026-12-23")
    expect(body).toMatchObject({ today: "2026-09-24", within: 90, total: 0, documents: [] })
  })

  it("honours a narrower window", async () => {
    await GET(get("?today=2026-09-24&within=30"))

    expect(listExpiring).toHaveBeenCalledWith("user-1", "2026-10-24")
  })

  it("names today's milestone and never sends the number", async () => {
    listExpiring.mockResolvedValue([row()])
    countDocuments.mockResolvedValue(4)

    const body = await (await GET(get("?today=2026-09-24"))).json()

    expect(body.total).toBe(4)
    expect(body.documents).toEqual([
      {
        id: "d1",
        type: "passport",
        title: null,
        holderName: "Papa",
        expiresOn: "2026-10-24",
        daysLeft: 30,
        status: "soon",
        milestone: "30",
      },
    ])
  })
})
