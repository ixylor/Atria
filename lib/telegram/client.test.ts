import { afterEach, describe, expect, it, vi } from "vitest"
import { callTelegram, deleteMessage, downloadFileBytes, forwardMessage, getFile, sendDocument, sendMessage, TelegramError } from "./client"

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

describe("getFile", () => {
  it("asks Telegram to prepare the file for download", async () => {
    const fetchSpy = mockFetchOnce({
      ok: true,
      result: { file_id: "F", file_unique_id: "U", file_size: 1024, file_path: "documents/file_1.bin" },
    })

    const file = await getFile("F")

    expect(file.file_path).toBe("documents/file_1.bin")
    expect(String(fetchSpy.mock.calls[0][0])).toBe(
      "https://api.telegram.org/bot123456:TEST-TOKEN/getFile",
    )
    expect(JSON.parse(String(fetchSpy.mock.calls[0][1]?.body))).toEqual({ file_id: "F" })
  })
})

describe("downloadFileBytes", () => {
  it("reads the bytes from the file endpoint", async () => {
    const fetchSpy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(new Response(new Uint8Array([7, 8, 9])))

    const bytes = await downloadFileBytes("documents/file_1.bin")

    expect(new Uint8Array(bytes)).toEqual(new Uint8Array([7, 8, 9]))
    expect(String(fetchSpy.mock.calls[0][0])).toBe(
      "https://api.telegram.org/file/bot123456:TEST-TOKEN/documents/file_1.bin",
    )
  })

  // The download URL embeds the bot token, so an error that quotes the URL
  // leaks full bot control into any log aggregator.
  it("never puts the token or the URL in the thrown error", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(new Response("nope", { status: 404 }))

    const error = (await downloadFileBytes("documents/file_1.bin").catch((e) => e)) as Error

    expect(error.message).toContain("404")
    expect(error.message).not.toContain("TEST-TOKEN")
    expect(error.message).not.toContain("documents/file_1.bin")
  })
})

describe("forwardMessage", () => {
  // copyMessage returns only a MessageId, so it cannot rebuild a file_id.
  // forwardMessage returns the full Message, which is the whole point here.
  it("forwards by durable pointer and returns the fresh document", async () => {
    const fetchSpy = mockFetchOnce({
      ok: true,
      result: { message_id: 555, document: { file_id: "FRESH", file_unique_id: "U" } },
    })

    const message = await forwardMessage({
      chatId: "-100123",
      fromChatId: "-100123",
      messageId: 42,
    })

    expect(message.document.file_id).toBe("FRESH")
    expect(JSON.parse(String(fetchSpy.mock.calls[0][1]?.body))).toEqual({
      chat_id: "-100123",
      from_chat_id: "-100123",
      message_id: 42,
      disable_notification: true,
    })
  })
})

describe("deleteMessage", () => {
  it("removes the temporary forwarded copy", async () => {
    const fetchSpy = mockFetchOnce({ ok: true, result: true })

    await deleteMessage("-100123", 555)

    expect(JSON.parse(String(fetchSpy.mock.calls[0][1]?.body))).toEqual({
      chat_id: "-100123",
      message_id: 555,
    })
  })
})
