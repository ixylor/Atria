import { afterEach, describe, expect, it, vi } from "vitest"
import { callTelegram, sendMessage, TelegramError } from "./client"

function mockFetchOnce(body: unknown, status = 200) {
  return vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(
    new Response(JSON.stringify(body), {
      status,
      headers: { "content-type": "application/json" },
    }),
  )
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe("callTelegram", () => {
  it("posts to the method URL and unwraps the result envelope", async () => {
    const fetchSpy = mockFetchOnce({ ok: true, result: { message_id: 7 } })

    const result = await callTelegram<{ message_id: number }>("sendMessage", { chat_id: 1, text: "hi" })

    expect(result).toEqual({ message_id: 7 })
    const [url, init] = fetchSpy.mock.calls[0]
    expect(String(url)).toBe("https://api.telegram.org/bot123456:TEST-TOKEN/sendMessage")
    expect(init?.method).toBe("POST")
    expect(JSON.parse(String(init?.body))).toEqual({ chat_id: 1, text: "hi" })
  })

  it("never leaks the bot token in the thrown error", async () => {
    mockFetchOnce({ ok: false, error_code: 400, description: "Bad Request: chat not found" }, 400)

    const error: unknown = await callTelegram("sendMessage", { chat_id: 1 }).catch((e) => e)

    expect(error).toBeInstanceOf(TelegramError)
    const telegramError = error as TelegramError
    expect(telegramError.message).not.toContain("TEST-TOKEN")
    expect(telegramError.description).toBe("Bad Request: chat not found")
    expect(telegramError.errorCode).toBe(400)
  })

  it("surfaces retry_after on 429 so callers can back off correctly", async () => {
    mockFetchOnce(
      {
        ok: false,
        error_code: 429,
        description: "Too Many Requests: retry after 12",
        parameters: { retry_after: 12 },
      },
      429,
    )

    const error: unknown = await callTelegram("sendMessage", { chat_id: 1 }).catch((e) => e)

    expect(error).toBeInstanceOf(TelegramError)
    const telegramError = error as TelegramError
    expect(telegramError.retryAfter).toBe(12)
  })
})

describe("sendMessage", () => {
  it("passes the chat id and text through", async () => {
    const fetchSpy = mockFetchOnce({ ok: true, result: { message_id: 3 } })

    await sendMessage("-1001234567890", "signed in")

    expect(JSON.parse(String(fetchSpy.mock.calls[0][1]?.body))).toEqual({
      chat_id: "-1001234567890",
      text: "signed in",
    })
  })
})
