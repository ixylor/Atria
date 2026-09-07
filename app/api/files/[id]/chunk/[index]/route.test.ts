import { createHash } from "node:crypto"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { TelegramError } from "@/lib/telegram/client"
import { CHUNK_SIZE } from "@/lib/upload/rules"

const { getApiSession, loadChunkPointer, persistChunkFileId, fetchStoredBytes } = vi.hoisted(
  () => ({
    getApiSession: vi.fn(),
    loadChunkPointer: vi.fn(),
    persistChunkFileId: vi.fn(),
    fetchStoredBytes: vi.fn(),
  }),
)

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({ loadChunkPointer, persistChunkFileId }))
vi.mock("@/lib/telegram/fetch-bytes", async () => {
  const actual =
    await vi.importActual<typeof import("@/lib/telegram/fetch-bytes")>("@/lib/telegram/fetch-bytes")
  return { ...actual, fetchStoredBytes }
})

const { GET } = await import("./route")

const NODE_ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const BYTES = new Uint8Array([1, 2, 3, 4])
const DIGEST = createHash("sha256").update(BYTES).digest("hex")

function chunkRequest(id = NODE_ID, index = "0") {
  return {
    request: new Request(`http://localhost:3000/api/files/${id}/chunk/${index}`),
    context: { params: Promise.resolve({ id, index }) },
  }
}

const pointer = {
  ownerId: "user-1",
  // One chunk of 4 bytes, so index 0 is the only valid index.
  nodeSize: 4,
  nodeStatus: "ready" as const,
  chunkId: "chunk-1",
  chatId: "-100123",
  messageId: 42,
  fileId: "F",
  sha256: DIGEST,
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  loadChunkPointer.mockResolvedValue(pointer)
  fetchStoredBytes.mockResolvedValue(BYTES.buffer)
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/files/[id]/chunk/[index]", () => {
  it("refuses an anonymous caller before touching Telegram", async () => {
    getApiSession.mockResolvedValue(null)
    const { request, context } = chunkRequest()

    const response = await GET(request, context)

    expect(response.status).toBe(401)
    expect(fetchStoredBytes).not.toHaveBeenCalled()
  })

  it("serves the chunk bytes as an opaque stream", async () => {
    const { request, context } = chunkRequest()

    const response = await GET(request, context)

    expect(response.status).toBe(200)
    expect(response.headers.get("content-type")).toBe("application/octet-stream")
    expect(new Uint8Array(await response.arrayBuffer())).toEqual(BYTES)
  })

  // An unknown node and someone else's node must be indistinguishable, or the
  // endpoint becomes a probe for which node ids exist.
  it("answers 404 for another owner's node, exactly as for a missing one", async () => {
    loadChunkPointer.mockResolvedValue({ ...pointer, ownerId: "user-2" })
    const { request, context } = chunkRequest()

    const response = await GET(request, context)

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
    expect(fetchStoredBytes).not.toHaveBeenCalled()
  })

  it("answers 404 for a malformed id without touching Telegram", async () => {
    const { request, context } = chunkRequest("not-a-uuid")

    const response = await GET(request, context)

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
    expect(loadChunkPointer).not.toHaveBeenCalled()
    expect(fetchStoredBytes).not.toHaveBeenCalled()
  })

  it("answers 404 when the chunk row does not exist", async () => {
    loadChunkPointer.mockResolvedValue(null)
    const { request, context } = chunkRequest()

    const response = await GET(request, context)

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
  })

  it("rejects an index beyond the node's chunk count", async () => {
    const { request, context } = chunkRequest(NODE_ID, "7")

    const response = await GET(request, context)

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "index-out-of-range" })
  })

  it("rejects a non-numeric index", async () => {
    const { request, context } = chunkRequest(NODE_ID, "abc")

    expect((await GET(request, context)).status).toBe(400)
  })

  /**
   * The entire reason `chunk.sha256` exists per chunk: a download verifies each
   * piece independently instead of discovering corruption only at the end.
   */
  it("answers 502 rather than serving bytes that fail their stored digest", async () => {
    fetchStoredBytes.mockResolvedValue(new Uint8Array([9, 9, 9, 9]).buffer)
    const { request, context } = chunkRequest()

    const response = await GET(request, context)

    expect(response.status).toBe(502)
    expect(await response.json()).toEqual({ error: "chunk-corrupt" })
  })

  it("passes a persist callback that writes back to this chunk row", async () => {
    const { request, context } = chunkRequest()

    await GET(request, context)

    const options = fetchStoredBytes.mock.calls[0][1] as {
      persistFileId: (id: string) => Promise<void>
    }
    await options.persistFileId("FRESH")
    expect(persistChunkFileId).toHaveBeenCalledWith("chunk-1", "FRESH")
  })

  it("relays a Telegram rate limit as a 429 with retry-after", async () => {
    fetchStoredBytes.mockRejectedValue(
      new TelegramError("getFile", {
        ok: false,
        error_code: 429,
        description: "Too Many Requests",
        parameters: { retry_after: 6 },
      }),
    )
    const { request, context } = chunkRequest()

    const response = await GET(request, context)

    expect(response.status).toBe(429)
    expect(response.headers.get("retry-after")).toBe("6")
  })

  it("answers 502 when the bytes cannot be read at all", async () => {
    fetchStoredBytes.mockRejectedValue(new Error("gone"))
    const { request, context } = chunkRequest()

    const response = await GET(request, context)

    expect(response.status).toBe(502)
    expect(await response.json()).toEqual({ error: "storage-unavailable" })
  })

  it("refuses a node that is still pending", async () => {
    loadChunkPointer.mockResolvedValue({ ...pointer, nodeStatus: "pending" })
    const { request, context } = chunkRequest()

    const response = await GET(request, context)

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
  })

  it("accepts the last index of a multi-chunk file", async () => {
    loadChunkPointer.mockResolvedValue({ ...pointer, nodeSize: CHUNK_SIZE * 2 + 10 })
    const { request, context } = chunkRequest(NODE_ID, "2")

    expect((await GET(request, context)).status).toBe(200)
  })
})
