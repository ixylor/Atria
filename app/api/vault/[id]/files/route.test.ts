import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const {
  getApiSession,
  ownsDocument,
  groupUsedElsewhere,
  upsertFile,
  pickStorageChannel,
  sendDocument,
} = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  ownsDocument: vi.fn(),
  groupUsedElsewhere: vi.fn(),
  upsertFile: vi.fn(),
  pickStorageChannel: vi.fn(),
  sendDocument: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/vault/repository", () => ({ ownsDocument }))
vi.mock("@/lib/vault/files", () => ({ groupUsedElsewhere, upsertFile }))
vi.mock("@/lib/upload/channel", () => ({ pickStorageChannel }))
vi.mock("@/lib/telegram/fetch-bytes", () => ({ fetchStoredBytes: vi.fn() }))
vi.mock("@/lib/telegram/client", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/lib/telegram/client")>()),
  sendDocument,
}))

const { TelegramError } = await import("@/lib/telegram/client")
const { POST } = await import("./route")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const GROUP = "cccccccc-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const params = (id = ID) => ({ params: Promise.resolve({ id }) })

function upload(query: string, bytes: Uint8Array = new Uint8Array([1, 2, 3])) {
  return new Request(`http://localhost:3000/api/vault/${ID}/files${query}`, {
    method: "POST",
    body: bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) as ArrayBuffer,
  })
}

const original = (extra = "") =>
  upload(`?variant=original&group=${GROUP}&type=image%2Fjpeg&name=Front.jpg&w=1200&h=800${extra}`)

beforeEach(() => {
  vi.spyOn(console, "error").mockImplementation(() => {})
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  ownsDocument.mockResolvedValue(true)
  groupUsedElsewhere.mockResolvedValue(false)
  upsertFile.mockResolvedValue(true)
  pickStorageChannel.mockResolvedValue("-100123")
  sendDocument.mockResolvedValue({ message_id: 7, document: { file_unique_id: "u1", file_id: "f1" } })
})

// Clear call history as well as restoring the console spy, or a
// not.toHaveBeenCalled() would see the previous test's calls.
afterEach(() => {
  vi.clearAllMocks()
  vi.restoreAllMocks()
})

describe("POST /api/vault/[id]/files", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(original(), params())).status).toBe(401)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("stores an original and records what the client reported", async () => {
    const response = await POST(original(), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ stored: true, groupId: GROUP })
    expect(upsertFile).toHaveBeenCalledWith({
      documentId: ID,
      groupId: GROUP,
      variant: "original",
      fileName: "Front.jpg",
      mimeType: "image/jpeg",
      sizeBytes: 3,
      width: 1200,
      height: 800,
      chatId: "-100123",
      messageId: 7,
      fileUniqueId: "u1",
      fileId: "f1",
    })
  })

  // The channel is the owner's, but a message named "Papa passport.pdf" or
  // even one ending in .pdf says more than it needs to.
  it("uses a neutral Telegram filename and sends ciphertext", async () => {
    await POST(original(), params())

    expect(sendDocument).toHaveBeenCalledWith(
      expect.objectContaining({ filename: `${GROUP}.original.vault` }),
    )
    const sent = sendDocument.mock.calls[0][0].bytes as ArrayBuffer
    expect(new Uint8Array(sent)).not.toEqual(new Uint8Array([1, 2, 3]))
  })

  it("stores a PDF without dimensions", async () => {
    const response = await POST(
      upload(`?variant=original&group=${GROUP}&type=application%2Fpdf&name=policy.pdf`),
      params(),
    )

    expect(response.status).toBe(200)
    expect(upsertFile).toHaveBeenCalledWith(
      expect.objectContaining({ mimeType: "application/pdf", width: null, height: null }),
    )
  })

  it("requires a variant", async () => {
    const response = await POST(upload(`?group=${GROUP}&type=image%2Fjpeg`), params())

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "variant-required" })
  })

  it("requires a uuid group", async () => {
    const response = await POST(upload("?variant=original&group=abc&type=image%2Fjpeg"), params())

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "group-required" })
  })

  it("answers 415 for a type the vault will not serve", async () => {
    const response = await POST(
      upload(`?variant=original&group=${GROUP}&type=image%2Fsvg%2Bxml`),
      params(),
    )

    expect(response.status).toBe(415)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("answers 415 for a missing type", async () => {
    expect((await POST(upload(`?variant=original&group=${GROUP}`), params())).status).toBe(415)
  })

  it("answers 415 for a preview that is not a JPEG", async () => {
    const response = await POST(
      upload(`?variant=preview&group=${GROUP}&type=image%2Fpng&w=10&h=10`),
      params(),
    )

    expect(response.status).toBe(415)
  })

  it("requires dimensions for a preview", async () => {
    const response = await POST(
      upload(`?variant=preview&group=${GROUP}&type=image%2Fjpeg`),
      params(),
    )

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "dimensions-required" })
  })

  it("refuses nonsense dimensions", async () => {
    const response = await POST(
      upload(`?variant=original&group=${GROUP}&type=image%2Fjpeg&w=-4&h=10`),
      params(),
    )

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "invalid-dimensions" })
  })

  it("answers 404 for a document the caller does not own", async () => {
    ownsDocument.mockResolvedValue(false)

    expect((await POST(original(), params())).status).toBe(404)
    expect(ownsDocument).toHaveBeenCalledWith("user-1", ID)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("answers 404 for a malformed document id", async () => {
    expect((await POST(original(), params("nope"))).status).toBe(404)
    expect(ownsDocument).not.toHaveBeenCalled()
  })

  it("rejects an empty body", async () => {
    const response = await POST(
      upload(`?variant=original&group=${GROUP}&type=image%2Fjpeg&w=1&h=1`, new Uint8Array()),
      params(),
    )

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "empty-file" })
  })

  it("answers 413 for an original over 4 MiB", async () => {
    const tooBig = new Uint8Array(4 * 1024 * 1024 + 1)

    const response = await POST(
      upload(`?variant=original&group=${GROUP}&type=application%2Fpdf`, tooBig),
      params(),
    )

    expect(response.status).toBe(413)
    expect(await response.json()).toEqual({ error: "file-too-large", limit: 4 * 1024 * 1024 })
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("answers 413 for a preview over 100 KB", async () => {
    const tooBig = new Uint8Array(100 * 1024 + 1)

    const response = await POST(
      upload(`?variant=preview&group=${GROUP}&type=image%2Fjpeg&w=1&h=1`, tooBig),
      params(),
    )

    expect(response.status).toBe(413)
  })

  // A client-chosen group must never let one document write into another's
  // files, least of all another owner's.
  it("answers 409 group-conflict for a group that belongs to another document", async () => {
    groupUsedElsewhere.mockResolvedValue(true)

    const response = await POST(original(), params())

    expect(response.status).toBe(409)
    expect(await response.json()).toEqual({ error: "group-conflict" })
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("answers 409 group-conflict when the upsert finds the group taken after all", async () => {
    upsertFile.mockResolvedValue(false)

    expect((await POST(original(), params())).status).toBe(409)
  })

  it("asks the caller to finish onboarding when there is no channel", async () => {
    pickStorageChannel.mockResolvedValue(null)

    const response = await POST(original(), params())

    expect(response.status).toBe(409)
    expect(await response.json()).toEqual({ error: "onboarding-required" })
  })

  it("passes a Telegram rate limit on as 429 with retry-after", async () => {
    sendDocument.mockRejectedValue(
      new TelegramError("sendDocument", {
        ok: false,
        description: "Too Many Requests",
        error_code: 429,
        parameters: { retry_after: 4 },
      }),
    )

    const response = await POST(original(), params())

    expect(response.status).toBe(429)
    expect(response.headers.get("retry-after")).toBe("4")
    expect(upsertFile).not.toHaveBeenCalled()
  })
})
