import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, exchangeCode, upsertAccount } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  exchangeCode: vi.fn(),
  upsertAccount: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/mail/gmail", () => ({ gmail: { exchangeCode } }))
vi.mock("@/lib/mail/repository", () => ({ upsertAccount }))

const { GET } = await import("./route")
const { encodeState } = await import("@/lib/mail/oauth-state")
const { ProviderError } = await import("@/lib/mail/provider")

const get = (query: string) =>
  new Request(`http://localhost:3000/api/mail/connect/gmail/callback${query}`)

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  exchangeCode.mockResolvedValue({
    accessToken: "a",
    refreshToken: "r",
    expiresAt: new Date(),
    email: "owner@example.com",
  })
  upsertAccount.mockResolvedValue("acc-1")
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/mail/connect/gmail/callback", () => {
  it("401s without a session", async () => {
    // An authorization code is not proof of who is asking, and this writes.
    getApiSession.mockResolvedValue(null)

    expect((await GET(get(`?code=x&state=${encodeState(90)}`))).status).toBe(401)
    expect(upsertAccount).not.toHaveBeenCalled()
  })

  it("connects the mailbox with the window from the state", async () => {
    const response = await GET(get(`?code=abc&state=${encodeState(365)}`))

    expect(await response.json()).toEqual({
      connected: true,
      accountId: "acc-1",
      email: "owner@example.com",
    })
    expect(upsertAccount).toHaveBeenCalledWith(
      expect.objectContaining({ ownerId: "user-1", provider: "gmail", syncWindowDays: 365 }),
    )
  })

  it("carries all-mail through as null", async () => {
    await GET(get(`?code=abc&state=${encodeState(null)}`))

    expect(upsertAccount).toHaveBeenCalledWith(expect.objectContaining({ syncWindowDays: null }))
  })

  it("takes the address from the provider, not the query string", async () => {
    await GET(get(`?code=abc&state=${encodeState(90)}&email=attacker@evil.com`))

    expect(upsertAccount).toHaveBeenCalledWith(
      expect.objectContaining({ email: "owner@example.com" }),
    )
  })

  it("rejects a forged state", async () => {
    const response = await GET(get("?code=abc&state=forged.signature"))

    expect(response.status).toBe(400)
    expect(await response.json()).toMatchObject({ error: "bad-state" })
    expect(exchangeCode).not.toHaveBeenCalled()
  })

  it("rejects a missing code", async () => {
    expect((await GET(get(`?state=${encodeState(90)}`))).status).toBe(400)
  })

  it("reports a denied consent as such", async () => {
    const response = await GET(get("?error=access_denied"))

    expect(response.status).toBe(400)
    expect(await response.json()).toMatchObject({ error: "consent-denied" })
  })

  it("turns a provider failure into a 400 with the reason", async () => {
    exchangeCode.mockRejectedValue(new ProviderError("no refresh token", "permanent"))

    const response = await GET(get(`?code=abc&state=${encodeState(90)}`))

    expect(response.status).toBe(400)
    expect(await response.json()).toMatchObject({ detail: "no refresh token" })
  })
})
