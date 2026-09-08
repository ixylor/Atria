import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, selectChannel } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  selectChannel: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/onboarding/repository", () => ({ selectChannel }))

const { POST } = await import("./route")

const CHANNEL_ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

function selectRequest(body: unknown) {
  return new Request("http://localhost:3000/api/onboarding/select", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  })
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  selectChannel.mockResolvedValue(true)
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/onboarding/select", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(selectRequest({ channelId: CHANNEL_ID }))).status).toBe(401)
    expect(selectChannel).not.toHaveBeenCalled()
  })

  it("selects the caller's channel", async () => {
    const response = await POST(selectRequest({ channelId: CHANNEL_ID }))

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ ok: true })
    expect(selectChannel).toHaveBeenCalledWith("user-1", CHANNEL_ID)
  })

  it("answers 404 for a channel the caller does not own", async () => {
    selectChannel.mockResolvedValue(false)

    const response = await POST(selectRequest({ channelId: CHANNEL_ID }))

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "channel-not-found" })
  })

  // Same answer as someone else's channel, so this cannot be used to tell a
  // real channel id from a made-up one.
  it("answers 404 for a malformed id without querying", async () => {
    const response = await POST(selectRequest({ channelId: "not-a-uuid" }))

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "channel-not-found" })
    expect(selectChannel).not.toHaveBeenCalled()
  })

  it("answers 404 rather than throwing on a body that is not JSON", async () => {
    const response = await POST(
      new Request("http://localhost:3000/api/onboarding/select", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: "{not json",
      }),
    )

    expect(response.status).toBe(404)
    expect(selectChannel).not.toHaveBeenCalled()
  })
})
