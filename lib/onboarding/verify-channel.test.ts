import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { TelegramError } from "@/lib/telegram/client"

const { getChat, getChatMember, getMe } = vi.hoisted(() => ({
  getChat: vi.fn(),
  getChatMember: vi.fn(),
  getMe: vi.fn(),
}))

vi.mock("@/lib/telegram/client", async () => {
  const actual = await vi.importActual<typeof import("@/lib/telegram/client")>(
    "@/lib/telegram/client",
  )
  return { ...actual, getChat, getChatMember, getMe }
})

const { verifyChannel } = await import("./verify-channel")

function telegramError(errorCode: number, description = "boom") {
  return new TelegramError("getChat", { ok: false, error_code: errorCode, description })
}

beforeEach(() => {
  getChat.mockResolvedValue({ id: -1001234567890, type: "channel", title: "Vault" })
  getMe.mockResolvedValue({ id: 777 })
  getChatMember.mockResolvedValue({ status: "administrator", can_post_messages: true })
})

afterEach(() => vi.clearAllMocks())

describe("verifyChannel", () => {
  it("accepts a channel where the bot is a post-capable admin", async () => {
    await expect(verifyChannel("@vault")).resolves.toEqual({
      ok: true,
      chatId: "-1001234567890",
      title: "Vault",
    })
  })

  // Resolving @name to the numeric id here is what makes the stored chat id
  // stable: a username can be changed or transferred, the id cannot.
  it("stores the numeric id rather than the username it was given", async () => {
    const result = await verifyChannel("@vault")

    expect(result).toMatchObject({ chatId: "-1001234567890" })
    expect(getChatMember).toHaveBeenCalledWith("-1001234567890", 777)
  })

  it("rejects a group, which cannot serve as storage", async () => {
    getChat.mockResolvedValue({ id: -900, type: "supergroup", title: "Chat" })

    await expect(verifyChannel("@chat")).resolves.toEqual({ ok: false, reason: "not-a-channel" })
    expect(getChatMember).not.toHaveBeenCalled()
  })

  it("rejects a plain member", async () => {
    getChatMember.mockResolvedValue({ status: "member" })

    await expect(verifyChannel("@vault")).resolves.toEqual({ ok: false, reason: "bot-not-admin" })
  })

  // An admin without post rights would pass the status check and then fail on
  // the very first chunk, so it is refused up front.
  it("rejects an admin that may not post", async () => {
    getChatMember.mockResolvedValue({ status: "administrator", can_post_messages: false })

    await expect(verifyChannel("@vault")).resolves.toEqual({ ok: false, reason: "bot-not-admin" })
  })

  it("reads a 400 as a bad chat and a 403 as a missing bot", async () => {
    getChat.mockRejectedValueOnce(telegramError(400, "Bad Request: chat not found"))
    await expect(verifyChannel("@nope")).resolves.toEqual({ ok: false, reason: "not-a-channel" })

    getChat.mockRejectedValueOnce(telegramError(403, "Forbidden: bot is not a member"))
    await expect(verifyChannel("@nope")).resolves.toEqual({ ok: false, reason: "bot-not-admin" })
  })

  it("reports anything else as unreachable, so a Telegram outage is not blamed on the user", async () => {
    getChat.mockRejectedValue(new TypeError("fetch failed"))

    await expect(verifyChannel("@vault")).resolves.toEqual({
      ok: false,
      reason: "telegram-unreachable",
    })
  })
})
