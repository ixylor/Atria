import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { CHUNK_SIZE } from "@/lib/upload/rules"
import { TelegramError } from "@/lib/telegram/client"

// vi.hoisted, not plain consts: the static `TelegramError` import above
// resolves the mocked client module and runs its factory before ordinary
// top-level consts are initialised.
const { getApiSession, loadSessionContext, findChunk, insertChunk, pickStorageChannel, sendDocument } =
  vi.hoisted(() => ({
    getApiSession: vi.fn(),
    loadSessionContext: vi.fn(),
    findChunk: vi.fn(),
    insertChunk: vi.fn(),
    pickStorageChannel: vi.fn(),
    sendDocument: vi.fn(),
  }))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({ loadSessionContext, findChunk, insertChunk }))
vi.mock("@/lib/upload/channel", () => ({ pickStorageChannel }))
vi.mock("@/lib/telegram/client", async () => {
  const actual = await vi.importActual<typeof import("@/lib/telegram/client")>("@/lib/telegram/client")
  return { ...actual, sendDocument }
})

const { POST } = await import("./route")

const SESSION_ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

function chunkRequest(bytes: ArrayBuffer, params = `session=${SESSION_ID}&index=1`) {
  return new Request(`http://localhost:3000/api/upload/chunk?${params}`, {
    method: "POST",
    headers: { "content-type": "application/octet-stream" },
    body: bytes,
  })
}

const context = {
  sessionId: SESSION_ID,
  nodeId: "node-1",
  ownerId: "user-1",
  name: "report.pdf",
  size: CHUNK_SIZE * 2 + 10,
  totalChunks: 3,
  status: "active" as const,
  expiresAt: new Date(Date.now() + 60_000),
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  loadSessionContext.mockResolvedValue(context)
  findChunk.mockResolvedValue(null)
  pickStorageChannel.mockResolvedValue("-1001234567890")
  sendDocument.mockResolvedValue({
    message_id: 4242,
    document: { file_id: "F", file_unique_id: "U", file_size: CHUNK_SIZE },
  })
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/upload/chunk", () => {
  it("refuses an anonymous caller before touching Telegram", async () => {
    getApiSession.mockResolvedValue(null)

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(401)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("stores the chunk and records the durable (chatId, messageId) pointer", async () => {
    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(200)
    expect(await response.json()).toMatchObject({
      index: 1,
      sizeBytes: CHUNK_SIZE,
      deduplicated: false,
    })
    expect(insertChunk).toHaveBeenCalledWith(
      expect.objectContaining({
        nodeId: "node-1",
        index: 1,
        chatId: "-1001234567890",
        messageId: 4242,
        fileUniqueId: "U",
        fileId: "F",
        sizeBytes: CHUNK_SIZE,
      }),
    )
  })

  it("hides another user's session rather than admitting it exists", async () => {
    loadSessionContext.mockResolvedValue({ ...context, ownerId: "someone-else" })

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(404)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("rejects a chunk whose length is not what the index requires", async () => {
    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE - 1)))

    expect(response.status).toBe(400)
    expect((await response.json()).error).toBe("chunk-size-mismatch")
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("accepts the short final chunk", async () => {
    const response = await POST(chunkRequest(new ArrayBuffer(10), `session=${SESSION_ID}&index=2`))

    expect(response.status).toBe(200)
    expect(sendDocument).toHaveBeenCalled()
  })

  it("rejects an index past the end of the file", async () => {
    const response = await POST(chunkRequest(new ArrayBuffer(10), `session=${SESSION_ID}&index=3`))

    expect(response.status).toBe(400)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("refuses an expired session", async () => {
    loadSessionContext.mockResolvedValue({ ...context, expiresAt: new Date(Date.now() - 1) })

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(409)
    expect((await response.json()).error).toBe("session-expired")
  })

  it("is idempotent: a re-sent chunk costs no Telegram call", async () => {
    findChunk.mockResolvedValue({ id: "chunk-1", sizeBytes: CHUNK_SIZE })

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(200)
    expect((await response.json()).deduplicated).toBe(true)
    expect(sendDocument).not.toHaveBeenCalled()
    expect(insertChunk).not.toHaveBeenCalled()
  })

  it("rejects a chunk whose bytes do not match the digest the client claimed", async () => {
    const request = new Request(
      `http://localhost:3000/api/upload/chunk?session=${SESSION_ID}&index=2`,
      { method: "POST", headers: { "x-chunk-sha256": "0".repeat(64) }, body: new ArrayBuffer(10) },
    )

    const response = await POST(request)

    expect(response.status).toBe(400)
    expect((await response.json()).error).toBe("chunk-corrupt")
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("passes Telegram's retry_after straight through as Retry-After", async () => {
    sendDocument.mockRejectedValue(
      new TelegramError("sendDocument", {
        ok: false,
        error_code: 429,
        description: "Too Many Requests",
        parameters: { retry_after: 9 },
      }),
    )

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(429)
    expect(response.headers.get("retry-after")).toBe("9")
    expect(insertChunk).not.toHaveBeenCalled()
  })

  it("answers 503 when the storage channel cannot be read, rather than an unhandled 500", async () => {
    pickStorageChannel.mockRejectedValue(new Error("connection terminated"))

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(503)
    expect((await response.json()).error).toBe("storage-unavailable")
    expect(sendDocument).not.toHaveBeenCalled()
    expect(insertChunk).not.toHaveBeenCalled()
  })

  // Distinct from 503: the user fixes this by picking a channel, so the client
  // must be able to tell it apart from a deployment fault it can only retry.
  it("answers 409 onboarding-required when the user has selected no channel", async () => {
    pickStorageChannel.mockResolvedValue(null)

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(409)
    expect((await response.json()).error).toBe("onboarding-required")
    expect(sendDocument).not.toHaveBeenCalled()
    expect(insertChunk).not.toHaveBeenCalled()
  })

  it("picks the channel belonging to the caller, never a global one", async () => {
    await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(pickStorageChannel).toHaveBeenCalledWith("user-1")
  })

  it("reports a non-rate-limit Telegram failure as a gateway error, without the bot token", async () => {
    sendDocument.mockRejectedValue(
      new TelegramError("sendDocument", {
        ok: false,
        error_code: 400,
        description: "Bad Request: chat not found",
      }),
    )

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(502)
    expect(JSON.stringify(await response.json())).not.toContain("TEST-TOKEN")
  })
})
