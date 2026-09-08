import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listOwnedChannels, findChannelOwner, upsertOwnedChannel, verifyChannel } =
  vi.hoisted(() => ({
    getApiSession: vi.fn(),
    listOwnedChannels: vi.fn(),
    findChannelOwner: vi.fn(),
    upsertOwnedChannel: vi.fn(),
    verifyChannel: vi.fn(),
  }))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/onboarding/repository", () => ({
  listOwnedChannels,
  findChannelOwner,
  upsertOwnedChannel,
}))
vi.mock("@/lib/onboarding/verify-channel", () => ({ verifyChannel }))

const { GET, POST } = await import("./route")

const CHANNEL_ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

const listRequest = () => new Request("http://localhost:3000/api/onboarding/channels")

function claimRequest(body: unknown) {
  return new Request("http://localhost:3000/api/onboarding/channels", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  })
}

const claimed = { id: CHANNEL_ID, chatId: "-1001234567890", title: "Vault", selected: false }

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listOwnedChannels.mockResolvedValue([claimed])
  findChannelOwner.mockResolvedValue(undefined)
  upsertOwnedChannel.mockResolvedValue(claimed)
  verifyChannel.mockResolvedValue({ ok: true, chatId: "-1001234567890", title: "Vault" })
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/onboarding/channels", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(listRequest())).status).toBe(401)
    expect(listOwnedChannels).not.toHaveBeenCalled()
  })

  // The whole point of the feature: nobody may see, or be handed, the
  // operator's channel or anyone else's.
  it("lists only the caller's own channels", async () => {
    const response = await GET(listRequest())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ channels: [claimed] })
    expect(listOwnedChannels).toHaveBeenCalledWith("user-1")
  })
})

describe("POST /api/onboarding/channels", () => {
  it("refuses an anonymous caller before calling Telegram", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(claimRequest({ chat: "@vault" }))).status).toBe(401)
    expect(verifyChannel).not.toHaveBeenCalled()
  })

  it("claims a verified channel for the caller", async () => {
    const response = await POST(claimRequest({ chat: "  @vault  " }))

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ channel: claimed })
    expect(verifyChannel).toHaveBeenCalledWith("@vault")
    expect(upsertOwnedChannel).toHaveBeenCalledWith({
      ownerId: "user-1",
      chatId: "-1001234567890",
      title: "Vault",
    })
  })

  it("rejects a missing chat without asking Telegram", async () => {
    const response = await POST(claimRequest({}))

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "chat-required" })
    expect(verifyChannel).not.toHaveBeenCalled()
  })

  it("passes a verification failure through with the status the client expects", async () => {
    verifyChannel.mockResolvedValue({ ok: false, reason: "not-a-channel" })
    let response = await POST(claimRequest({ chat: "@me" }))
    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "not-a-channel" })

    verifyChannel.mockResolvedValue({ ok: false, reason: "bot-not-admin" })
    response = await POST(claimRequest({ chat: "@vault" }))
    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "bot-not-admin" })

    verifyChannel.mockResolvedValue({ ok: false, reason: "telegram-unreachable" })
    response = await POST(claimRequest({ chat: "@vault" }))
    expect(response.status).toBe(502)
    expect(await response.json()).toEqual({ error: "telegram-unreachable" })

    expect(upsertOwnedChannel).not.toHaveBeenCalled()
  })

  it("refuses a chat another user already owns", async () => {
    findChannelOwner.mockResolvedValue("user-2")

    const response = await POST(claimRequest({ chat: "@vault" }))

    expect(response.status).toBe(409)
    expect(await response.json()).toEqual({ error: "already-claimed" })
    expect(upsertOwnedChannel).not.toHaveBeenCalled()
  })

  // Seeded rows have no owner and must stay unreachable, so an unowned row is
  // refused rather than adopted.
  it("refuses an ownerless legacy row", async () => {
    findChannelOwner.mockResolvedValue(null)

    expect((await POST(claimRequest({ chat: "@vault" }))).status).toBe(409)
    expect(upsertOwnedChannel).not.toHaveBeenCalled()
  })

  it("lets the owner re-claim their own channel, refreshing the title", async () => {
    findChannelOwner.mockResolvedValue("user-1")

    const response = await POST(claimRequest({ chat: "@vault" }))

    expect(response.status).toBe(200)
    expect(upsertOwnedChannel).toHaveBeenCalled()
  })
})
