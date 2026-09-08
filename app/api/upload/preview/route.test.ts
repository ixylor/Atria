import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { TelegramError } from "@/lib/telegram/client"
import { MAX_PREVIEW_BYTES } from "@/lib/upload/rules"

const { getApiSession, loadPreviewTarget, upsertPreview, pickStorageChannel, sendDocument } =
  vi.hoisted(() => ({
    getApiSession: vi.fn(),
    loadPreviewTarget: vi.fn(),
    upsertPreview: vi.fn(),
    pickStorageChannel: vi.fn(),
    sendDocument: vi.fn(),
  }))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({ loadPreviewTarget, upsertPreview }))
vi.mock("@/lib/upload/channel", () => ({ pickStorageChannel }))
vi.mock("@/lib/telegram/client", async () => {
  const actual = await vi.importActual<typeof import("@/lib/telegram/client")>(
    "@/lib/telegram/client",
  )
  return { ...actual, sendDocument }
})

const { POST } = await import("./route")

const NODE_ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

function previewRequest(bytes: ArrayBuffer, params = `node=${NODE_ID}&w=512&h=384`) {
  return new Request(`http://localhost:3000/api/upload/preview?${params}`, {
    method: "POST",
    headers: { "content-type": "image/jpeg" },
    body: bytes,
  })
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  loadPreviewTarget.mockResolvedValue({ ownerId: "user-1", kind: "file", status: "ready" })
  pickStorageChannel.mockResolvedValue("-1001234567890")
  sendDocument.mockResolvedValue({
    message_id: 77,
    document: { file_id: "F", file_unique_id: "U", file_size: 2048 },
  })
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/upload/preview", () => {
  it("refuses an anonymous caller before touching Telegram", async () => {
    getApiSession.mockResolvedValue(null)

    const response = await POST(previewRequest(new ArrayBuffer(2048)))

    expect(response.status).toBe(401)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("stores the preview and records the durable pointer with its dimensions", async () => {
    const response = await POST(previewRequest(new ArrayBuffer(2048)))

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ stored: true })
    expect(upsertPreview).toHaveBeenCalledWith({
      nodeId: NODE_ID,
      chatId: "-1001234567890",
      messageId: 77,
      fileUniqueId: "U",
      fileId: "F",
      sizeBytes: 2048,
      width: 512,
      height: 384,
    })
  })

  // Telegram must not sniff a type and re-encode: the same reason chunks are
  // sent with detection disabled.
  it("sends the preview as an opaque document", async () => {
    await POST(previewRequest(new ArrayBuffer(2048)))

    expect(sendDocument).toHaveBeenCalledWith(
      expect.objectContaining({ chatId: "-1001234567890", filename: `${NODE_ID}.preview.jpg` }),
    )
  })

  it("rejects a body over the 100 KB cap", async () => {
    const response = await POST(previewRequest(new ArrayBuffer(MAX_PREVIEW_BYTES + 1)))

    expect(response.status).toBe(413)
    expect(await response.json()).toEqual({ error: "preview-too-large" })
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("rejects an empty body", async () => {
    const response = await POST(previewRequest(new ArrayBuffer(0)))

    expect(response.status).toBe(400)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("answers 404 for another owner's node, exactly as for a missing one", async () => {
    loadPreviewTarget.mockResolvedValue({ ownerId: "user-2", kind: "file", status: "ready" })

    expect((await POST(previewRequest(new ArrayBuffer(2048)))).status).toBe(404)
  })

  it("answers 404 for a missing node", async () => {
    loadPreviewTarget.mockResolvedValue(null)

    expect((await POST(previewRequest(new ArrayBuffer(2048)))).status).toBe(404)
  })

  // A preview belongs to a finished file. A pending node has no listing row to
  // decorate yet, and completing may still fail.
  it("refuses a node that is not yet ready", async () => {
    loadPreviewTarget.mockResolvedValue({ ownerId: "user-1", kind: "file", status: "pending" })

    expect((await POST(previewRequest(new ArrayBuffer(2048)))).status).toBe(409)
  })

  it("refuses a folder", async () => {
    loadPreviewTarget.mockResolvedValue({ ownerId: "user-1", kind: "folder", status: "ready" })

    expect((await POST(previewRequest(new ArrayBuffer(2048)))).status).toBe(409)
  })

  it("requires a node id", async () => {
    expect((await POST(previewRequest(new ArrayBuffer(2048), "w=1&h=1"))).status).toBe(400)
  })

  it("requires positive integer dimensions", async () => {
    const response = await POST(previewRequest(new ArrayBuffer(2048), `node=${NODE_ID}&w=0&h=-4`))

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "dimensions-required" })
  })

  it("answers 503 when the storage channel cannot be read", async () => {
    pickStorageChannel.mockRejectedValue(new Error("connection terminated"))

    expect((await POST(previewRequest(new ArrayBuffer(2048)))).status).toBe(503)
  })

  // The user fixes this in onboarding, so it must not look like a 503 the
  // client can only retry.
  it("answers 409 onboarding-required when the user has selected no channel", async () => {
    pickStorageChannel.mockResolvedValue(null)

    const response = await POST(previewRequest(new ArrayBuffer(2048)))

    expect(response.status).toBe(409)
    expect(await response.json()).toEqual({ error: "onboarding-required" })
  })

  it("picks the channel belonging to the caller, never a global one", async () => {
    await POST(previewRequest(new ArrayBuffer(2048)))

    expect(pickStorageChannel).toHaveBeenCalledWith("user-1")
  })

  it("relays a Telegram rate limit with retry-after", async () => {
    sendDocument.mockRejectedValue(
      new TelegramError("sendDocument", {
        ok: false,
        error_code: 429,
        description: "Too Many Requests",
        parameters: { retry_after: 9 },
      }),
    )

    const response = await POST(previewRequest(new ArrayBuffer(2048)))

    expect(response.status).toBe(429)
    expect(response.headers.get("retry-after")).toBe("9")
  })
})
