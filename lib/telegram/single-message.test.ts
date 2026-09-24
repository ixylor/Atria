import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { pickStorageChannel, sendDocument, fetchStoredBytes } = vi.hoisted(() => ({
  pickStorageChannel: vi.fn(),
  sendDocument: vi.fn(),
  fetchStoredBytes: vi.fn(),
}))

vi.mock("@/lib/upload/channel", () => ({ pickStorageChannel }))
vi.mock("@/lib/telegram/fetch-bytes", () => ({ fetchStoredBytes }))
vi.mock("@/lib/telegram/client", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/lib/telegram/client")>()),
  sendDocument,
}))

const { TelegramError } = await import("@/lib/telegram/client")
const { serveStoredMessage, storeSingleMessage } = await import("./single-message")

const tooMany = () =>
  new TelegramError("sendDocument", {
    ok: false,
    description: "Too Many Requests",
    error_code: 429,
    parameters: { retry_after: 7 },
  })

const store = () =>
  storeSingleMessage({
    ownerId: "user-1",
    filename: "g.original.jpg",
    bytes: new Uint8Array([1]).buffer,
    logTag: "test",
  })

const serve = () =>
  serveStoredMessage({
    pointer: { chatId: "-100", messageId: 7, fileId: "f1" },
    mimeType: "application/pdf",
    cacheControl: "private, no-store",
    persistFileId: vi.fn(),
    logTag: "test",
  })

beforeEach(() => {
  vi.spyOn(console, "error").mockImplementation(() => {})
  pickStorageChannel.mockResolvedValue("-100123")
  sendDocument.mockResolvedValue({ message_id: 9, document: { file_unique_id: "u9", file_id: "f9" } })
  fetchStoredBytes.mockResolvedValue(new Uint8Array([1, 2, 3]).buffer)
})

afterEach(() => {
  vi.clearAllMocks()
  vi.restoreAllMocks()
})

describe("storeSingleMessage", () => {
  it("sends into the owner's channel and reports the durable pointer", async () => {
    const outcome = await store()

    expect(pickStorageChannel).toHaveBeenCalledWith("user-1")
    expect(sendDocument).toHaveBeenCalledWith(
      expect.objectContaining({ chatId: "-100123", filename: "g.original.jpg" }),
    )
    expect(outcome).toEqual({
      ok: true,
      message: { chatId: "-100123", messageId: 9, fileUniqueId: "u9", fileId: "f9" },
    })
  })

  it("answers 409 onboarding-required without a channel", async () => {
    pickStorageChannel.mockResolvedValue(null)

    const outcome = await store()

    expect(outcome.ok).toBe(false)
    if (outcome.ok) return
    expect(outcome.response.status).toBe(409)
    expect(await outcome.response.json()).toEqual({ error: "onboarding-required" })
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("answers 503 when the channel cannot be read", async () => {
    pickStorageChannel.mockRejectedValue(new Error("db down"))

    const outcome = await store()

    expect(!outcome.ok && outcome.response.status).toBe(503)
  })

  it("passes Telegram's wait on as 429 with retry-after", async () => {
    sendDocument.mockRejectedValue(tooMany())

    const outcome = await store()

    if (outcome.ok) throw new Error("expected failure")
    expect(outcome.response.status).toBe(429)
    expect(outcome.response.headers.get("retry-after")).toBe("7")
    expect(await outcome.response.json()).toEqual({ error: "rate-limited", retryAfter: 7 })
  })

  it("answers 502 for any other Telegram failure", async () => {
    sendDocument.mockRejectedValue(new Error("boom"))

    const outcome = await store()

    expect(!outcome.ok && outcome.response.status).toBe(502)
  })
})

describe("serveStoredMessage", () => {
  it("serves the bytes as the stored type with the caller's cache policy", async () => {
    const response = await serve()

    expect(response.status).toBe(200)
    expect(response.headers.get("content-type")).toBe("application/pdf")
    expect(response.headers.get("content-length")).toBe("3")
    expect(response.headers.get("cache-control")).toBe("private, no-store")
  })

  it("answers 429 when Telegram asks for a wait", async () => {
    fetchStoredBytes.mockRejectedValue(tooMany())

    const response = await serve()

    expect(response.status).toBe(429)
    expect(response.headers.get("retry-after")).toBe("7")
  })

  it("answers 502 when the bytes cannot be read", async () => {
    fetchStoredBytes.mockRejectedValue(new Error("gone"))

    expect((await serve()).status).toBe(502)
  })

  it("transforms stored bytes before serving them", async () => {
    const response = await serveStoredMessage({
      pointer: { chatId: "-100", messageId: 7, fileId: "f1" },
      mimeType: "application/pdf",
      cacheControl: "private, no-store",
      persistFileId: vi.fn(),
      logTag: "test",
      transformBytes: () => new Uint8Array([9]).buffer,
    })

    expect(new Uint8Array(await response.arrayBuffer())).toEqual(new Uint8Array([9]))
  })

  it("answers 502 when stored bytes fail verification", async () => {
    const response = await serveStoredMessage({
      pointer: { chatId: "-100", messageId: 7, fileId: "f1" },
      mimeType: "application/pdf",
      cacheControl: "private, no-store",
      persistFileId: vi.fn(),
      logTag: "test",
      transformBytes: () => {
        throw new Error("bad tag")
      },
    })

    expect(response.status).toBe(502)
  })
})
