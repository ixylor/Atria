import { afterEach, describe, expect, it, vi } from "vitest"
import { callTelegram, sendDocument, sendMessage, TelegramError } from "./client"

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

describe("sendDocument", () => {
  it("posts multipart form data and lets fetch set the boundary", async () => {
    const fetchSpy = mockFetchOnce({
      ok: true,
      result: { message_id: 91, document: { file_id: "F", file_unique_id: "U", file_size: 4 } },
    })

    const result = await sendDocument({
      chatId: "-1001234567890",
      filename: "abc.0.bin",
      bytes: new Uint8Array([1, 2, 3, 4]).buffer,
      caption: '{"v":1}',
    })

    expect(result.message_id).toBe(91)
    expect(result.document.file_unique_id).toBe("U")

    const init = fetchSpy.mock.calls[0][1]
    // A manually set content-type would omit the multipart boundary and
    // Telegram would reject the body.
    expect(init?.headers).toBeUndefined()

    const form = init?.body as FormData
    expect(form).toBeInstanceOf(FormData)
    expect(form.get("chat_id")).toBe("-1001234567890")
    expect(form.get("caption")).toBe('{"v":1}')
    // Opaque bytes: Telegram must not sniff a type and re-encode them.
    expect(form.get("disable_content_type_detection")).toBe("true")
    expect(form.get("disable_notification")).toBe("true")
    const document = form.get("document") as File
    expect(document.name).toBe("abc.0.bin")
    expect(document.size).toBe(4)
  })

  it("throws a TelegramError that carries retry_after and hides the token", async () => {
    mockFetchOnce(
      { ok: false, error_code: 429, description: "Too Many Requests", parameters: { retry_after: 7 } },
      429,
    )

    const error = (await sendDocument({
      chatId: "-1001234567890",
      filename: "abc.0.bin",
      bytes: new ArrayBuffer(4),
    }).catch((e) => e)) as TelegramError

    expect(error).toBeInstanceOf(TelegramError)
    expect(error.retryAfter).toBe(7)
    expect(error.message).not.toContain("TEST-TOKEN")
  })
})
