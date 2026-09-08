import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

vi.mock("@/lib/telegram/client", () => ({
  sendMessage: vi.fn().mockResolvedValue({ message_id: 1 }),
}))

vi.mock("@/lib/auth", () => ({
  auth: { api: { telegramBind: vi.fn().mockResolvedValue({ bound: true }) } },
}))

vi.mock("@/lib/onboarding/repository", () => ({
  findUserIdByTelegramId: vi.fn(),
  findChannelOwner: vi.fn(),
  upsertOwnedChannel: vi.fn(),
}))

const { sendMessage } = await import("@/lib/telegram/client")
const { auth } = await import("@/lib/auth")
const { findUserIdByTelegramId, findChannelOwner, upsertOwnedChannel } = await import(
  "@/lib/onboarding/repository"
)
const { POST } = await import("./route")

function webhookRequest(update: unknown, secret: string | null = "test-webhook-secret") {
  const headers: Record<string, string> = { "content-type": "application/json" }
  if (secret !== null) headers["x-telegram-bot-api-secret-token"] = secret
  return new Request("http://localhost:3000/api/telegram/webhook", {
    method: "POST",
    headers,
    body: JSON.stringify(update),
  })
}

beforeEach(() => {
  vi.mocked(findUserIdByTelegramId).mockResolvedValue("user-1")
  vi.mocked(findChannelOwner).mockResolvedValue(undefined)
  vi.mocked(upsertOwnedChannel).mockResolvedValue({
    id: "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee",
    chatId: "-1001234567890",
    title: "Vault",
    selected: false,
  })
})

afterEach(() => {
  vi.clearAllMocks()
  vi.mocked(auth.api.telegramBind).mockResolvedValue({ bound: true })
})

describe("POST /api/telegram/webhook", () => {
  it("rejects a request with no secret header and does not bind", async () => {
    const response = await POST(
      webhookRequest({ message: { from: { id: 1 }, text: "/start abcdefghijklmnopqrstuv" } }, null),
    )

    expect(response.status).toBe(401)
    expect(auth.api.telegramBind).not.toHaveBeenCalled()
  })

  it("rejects a wrong secret header and does not bind", async () => {
    const response = await POST(
      webhookRequest({ message: { from: { id: 1 }, text: "/start abcdefghijklmnopqrstuv" } }, "wrong"),
    )

    expect(response.status).toBe(401)
    expect(auth.api.telegramBind).not.toHaveBeenCalled()
  })

  it("binds the sender to the nonce and confirms in chat", async () => {
    const response = await POST(
      webhookRequest({
        message: {
          chat: { id: 555 },
          from: { id: 42, username: "vikas", first_name: "Vikas" },
          text: "/start abcdefghijklmnopqrstuv",
        },
      }),
    )

    expect(response.status).toBe(200)
    expect(auth.api.telegramBind).toHaveBeenCalledWith({
      body: { nonce: "abcdefghijklmnopqrstuv", telegramId: "42", username: "vikas", firstName: "Vikas" },
    })
    expect(sendMessage).toHaveBeenCalledWith(555, expect.stringContaining("signed in"))
  })

  it("tells the user when the link is stale instead of failing silently", async () => {
    vi.mocked(auth.api.telegramBind).mockResolvedValueOnce({ bound: false })

    const response = await POST(
      webhookRequest({
        message: { chat: { id: 555 }, from: { id: 42 }, text: "/start abcdefghijklmnopqrstuv" },
      }),
    )

    expect(response.status).toBe(200)
    expect(sendMessage).toHaveBeenCalledWith(555, expect.stringContaining("expired"))
  })

  it("acknowledges a non-start message without binding", async () => {
    const response = await POST(webhookRequest({ message: { chat: { id: 555 }, from: { id: 42 }, text: "hello" } }))

    expect(response.status).toBe(200)
    expect(auth.api.telegramBind).not.toHaveBeenCalled()
  })

  it("returns 200 on malformed JSON so Telegram stops retrying", async () => {
    const response = await POST(
      new Request("http://localhost:3000/api/telegram/webhook", {
        method: "POST",
        headers: {
          "content-type": "application/json",
          "x-telegram-bot-api-secret-token": "test-webhook-secret",
        },
        body: "{not json",
      }),
    )

    expect(response.status).toBe(200)
    expect(auth.api.telegramBind).not.toHaveBeenCalled()
  })
})

describe("resilience", () => {
  it("still answers 200 when the confirmation message fails to send", async () => {
    // The bind already happened, so the login is settled. A failed courtesy
    // message must not make Telegram retry the update forever.
    vi.mocked(sendMessage).mockRejectedValueOnce(new Error("Forbidden: bot was blocked by the user"))

    const response = await POST(
      webhookRequest({
        message: { chat: { id: 555 }, from: { id: 42 }, text: "/start abcdefghijklmnopqrstuv" },
      }),
    )

    expect(response.status).toBe(200)
    expect(auth.api.telegramBind).toHaveBeenCalled()
  })
})

describe("my_chat_member", () => {
  function promotion(overrides: Record<string, unknown> = {}) {
    return {
      my_chat_member: {
        chat: { id: -1001234567890, type: "channel", title: "Vault" },
        from: { id: 42, username: "vikas" },
        new_chat_member: { status: "administrator", can_post_messages: true },
        ...overrides,
      },
    }
  }

  it("records the channel against the user who added the bot", async () => {
    const response = await POST(webhookRequest(promotion()))

    expect(response.status).toBe(200)
    expect(findUserIdByTelegramId).toHaveBeenCalledWith("42")
    expect(upsertOwnedChannel).toHaveBeenCalledWith({
      ownerId: "user-1",
      chatId: "-1001234567890",
      title: "Vault",
    })
    expect(auth.api.telegramBind).not.toHaveBeenCalled()
  })

  // Anyone may add a public bot to their channel; only v-drive users get a row.
  it("ignores a promotion by a Telegram account with no v-drive user", async () => {
    vi.mocked(findUserIdByTelegramId).mockResolvedValue(null)

    expect((await POST(webhookRequest(promotion()))).status).toBe(200)
    expect(upsertOwnedChannel).not.toHaveBeenCalled()
  })

  // Re-pointing would silently move the existing owner's uploads elsewhere.
  it("leaves a channel already owned by someone else alone", async () => {
    vi.mocked(findChannelOwner).mockResolvedValue("user-2")

    expect((await POST(webhookRequest(promotion()))).status).toBe(200)
    expect(upsertOwnedChannel).not.toHaveBeenCalled()
  })

  it("ignores a promotion that carries no post rights", async () => {
    const response = await POST(
      webhookRequest(
        promotion({ new_chat_member: { status: "administrator", can_post_messages: false } }),
      ),
    )

    expect(response.status).toBe(200)
    expect(upsertOwnedChannel).not.toHaveBeenCalled()
  })

  it("still answers 200 when the write fails, so Telegram stops retrying", async () => {
    vi.mocked(upsertOwnedChannel).mockRejectedValue(new Error("connection terminated"))

    expect((await POST(webhookRequest(promotion()))).status).toBe(200)
  })

  it("still requires the webhook secret", async () => {
    expect((await POST(webhookRequest(promotion(), null))).status).toBe(401)
    expect(upsertOwnedChannel).not.toHaveBeenCalled()
  })
})
