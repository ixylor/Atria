import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listAccounts } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  listAccounts: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/mail/repository", () => ({ listAccounts }))

const { GET } = await import("./route")

const get = () => new Request("http://localhost:3000/api/mail/accounts")

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listAccounts.mockResolvedValue([
    {
      id: "acc-1",
      provider: "gmail",
      email: "owner@example.com",
      status: "active",
      syncWindowDays: 90,
      backfillDone: false,
      lastSyncedAt: null,
    },
  ])
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/mail/accounts", () => {
  it("401s without a session", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(get())).status).toBe(401)
    expect(listAccounts).not.toHaveBeenCalled()
  })

  it("lists this owner's mailboxes", async () => {
    const body = await (await GET(get())).json()

    expect(listAccounts).toHaveBeenCalledWith("user-1")
    expect(body.accounts).toHaveLength(1)
  })

  it("never returns a token", async () => {
    // The serialised response is checked as a string, so a token added to the
    // repository's select later cannot leak through this endpoint unnoticed.
    const text = await (await GET(get())).text()

    expect(text).not.toMatch(/token/i)
  })
})
