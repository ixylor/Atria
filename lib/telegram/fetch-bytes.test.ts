import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { TelegramError } from "./client"

const { getFile, downloadFileBytes, forwardMessage, deleteMessage } = vi.hoisted(() => ({
  getFile: vi.fn(),
  downloadFileBytes: vi.fn(),
  forwardMessage: vi.fn(),
  deleteMessage: vi.fn(),
}))

vi.mock("./client", async () => {
  const actual = await vi.importActual<typeof import("./client")>("./client")
  return { ...actual, getFile, downloadFileBytes, forwardMessage, deleteMessage }
})

const { fetchStoredBytes, StoredBytesUnavailableError } = await import("./fetch-bytes")

const BYTES = new Uint8Array([1, 2, 3]).buffer
const pointer = { chatId: "-100123", messageId: 42, fileId: "CACHED" }

function telegramError(description: string, errorCode = 400) {
  return new TelegramError("getFile", { ok: false, error_code: errorCode, description })
}

let persistFileId: (fileId: string) => Promise<void>

beforeEach(() => {
  persistFileId = vi.fn().mockResolvedValue(undefined)
  getFile.mockResolvedValue({ file_id: "CACHED", file_unique_id: "U", file_path: "docs/a.bin" })
  downloadFileBytes.mockResolvedValue(BYTES)
  forwardMessage.mockResolvedValue({
    message_id: 999,
    document: { file_id: "FRESH", file_unique_id: "U" },
  })
  deleteMessage.mockResolvedValue(true)
})

afterEach(() => vi.clearAllMocks())

describe("fetchStoredBytes", () => {
  it("resolves the path fresh on every call and returns the bytes", async () => {
    const bytes = await fetchStoredBytes(pointer, { persistFileId })

    expect(bytes).toBe(BYTES)
    expect(getFile).toHaveBeenCalledWith("CACHED")
    expect(downloadFileBytes).toHaveBeenCalledWith("docs/a.bin")
    // Nothing to repair, so the durable pointer is never touched.
    expect(forwardMessage).not.toHaveBeenCalled()
    expect(persistFileId).not.toHaveBeenCalled()
  })

  it("rebuilds a rejected file_id from the durable pointer and retries once", async () => {
    getFile
      .mockRejectedValueOnce(telegramError("Bad Request: wrong file_id or file identifier"))
      .mockResolvedValueOnce({ file_id: "FRESH", file_unique_id: "U", file_path: "docs/b.bin" })

    const bytes = await fetchStoredBytes(pointer, { persistFileId })

    expect(bytes).toBe(BYTES)
    expect(forwardMessage).toHaveBeenCalledWith({
      chatId: "-100123",
      fromChatId: "-100123",
      messageId: 42,
    })
    expect(persistFileId).toHaveBeenCalledWith("FRESH")
    expect(downloadFileBytes).toHaveBeenCalledWith("docs/b.bin")
  })

  it("deletes the forwarded copy so the channel does not accumulate duplicates", async () => {
    getFile
      .mockRejectedValueOnce(telegramError("Bad Request: wrong file_id"))
      .mockResolvedValueOnce({ file_id: "FRESH", file_unique_id: "U", file_path: "docs/b.bin" })

    await fetchStoredBytes(pointer, { persistFileId })

    expect(deleteMessage).toHaveBeenCalledWith("-100123", 999)
  })

  it("still serves the bytes when deleting the forwarded copy fails", async () => {
    getFile
      .mockRejectedValueOnce(telegramError("Bad Request: wrong file_id"))
      .mockResolvedValueOnce({ file_id: "FRESH", file_unique_id: "U", file_path: "docs/b.bin" })
    deleteMessage.mockRejectedValue(telegramError("Bad Request: message can't be deleted"))

    await expect(fetchStoredBytes(pointer, { persistFileId })).resolves.toBe(BYTES)
  })

  it("starts from the durable pointer when there is no cached file_id at all", async () => {
    await fetchStoredBytes({ ...pointer, fileId: null }, { persistFileId })

    expect(forwardMessage).toHaveBeenCalled()
    expect(persistFileId).toHaveBeenCalledWith("FRESH")
  })

  it("gives up after one rebuild rather than looping", async () => {
    getFile.mockRejectedValue(telegramError("Bad Request: wrong file_id"))

    await expect(fetchStoredBytes(pointer, { persistFileId })).rejects.toBeInstanceOf(
      StoredBytesUnavailableError,
    )
    expect(forwardMessage).toHaveBeenCalledTimes(1)
  })

  it("does not rebuild on a rate limit — that is a wait, not a lost file", async () => {
    getFile.mockRejectedValue(
      new TelegramError("getFile", {
        ok: false,
        error_code: 429,
        description: "Too Many Requests",
        parameters: { retry_after: 5 },
      }),
    )

    await expect(fetchStoredBytes(pointer, { persistFileId })).rejects.toBeInstanceOf(TelegramError)
    expect(forwardMessage).not.toHaveBeenCalled()
  })
})
