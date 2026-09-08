import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, hasSelectedChannel } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  hasSelectedChannel: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/onboarding/repository", () => ({ hasSelectedChannel }))

const { GET } = await import("./route")

const request = () => new Request("http://localhost:3000/api/onboarding/status")

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  hasSelectedChannel.mockResolvedValue(true)
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/onboarding/status", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    const response = await GET(request())

    expect(response.status).toBe(401)
    expect(await response.json()).toEqual({ error: "unauthorized" })
    expect(hasSelectedChannel).not.toHaveBeenCalled()
  })

  it("reports no onboarding needed once a channel is selected", async () => {
    const response = await GET(request())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ needsOnboarding: false })
    expect(hasSelectedChannel).toHaveBeenCalledWith("user-1")
  })

  it("asks for onboarding while the user has no selected channel", async () => {
    hasSelectedChannel.mockResolvedValue(false)

    expect(await (await GET(request())).json()).toEqual({ needsOnboarding: true })
  })
})
