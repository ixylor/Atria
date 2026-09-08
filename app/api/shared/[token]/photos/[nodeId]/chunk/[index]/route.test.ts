import { createHash } from "node:crypto"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { authorizeToken, albumContains, loadChunkPointer, persistChunkFileId, fetchStoredBytes } =
  vi.hoisted(() => ({
    authorizeToken: vi.fn(),
    albumContains: vi.fn(),
    loadChunkPointer: vi.fn(),
    persistChunkFileId: vi.fn(),
    fetchStoredBytes: vi.fn(),
  }))

vi.mock("@/lib/albums/authorize", () => ({ authorizeToken }))
vi.mock("@/lib/albums/repository", () => ({ albumContains }))
vi.mock("@/app/api/files/[id]/chunk/[index]/repository", () => ({
  loadChunkPointer,
  persistChunkFileId,
}))
vi.mock("@/lib/telegram/fetch-bytes", () => ({ fetchStoredBytes }))

const { GET } = await import("./route")

const TOKEN = "a".repeat(43)
const NODE = "aaaaaaaa-bbbb-4ccc-8ddd-000000000001"
const BYTES = Buffer.from("chunk payload")
const DIGEST = createHash("sha256").update(BYTES).digest("hex")

function request() {
  return new Request(`http://localhost:3000/api/shared/${TOKEN}/photos/${NODE}/chunk/0`)
}

function params(overrides: Partial<{ token: string; nodeId: string; index: string }> = {}) {
  return {
    params: Promise.resolve({ token: TOKEN, nodeId: NODE, index: "0", ...overrides }),
  }
}

function granted(download = true) {
  return {
    ok: true,
    access: { as: "public", view: true, download },
    resolved: {
      shareId: "share-1",
      album: { id: "album-1", ownerId: "owner-1", name: "Goa", deletedAt: null },
      share: { kind: "public", telegramUserId: null, allowDownload: download, revokedAt: null },
    },
  }
}

function pointer(overrides: Record<string, unknown> = {}) {
  return {
    ownerId: "owner-1",
    nodeSize: BYTES.byteLength,
    nodeStatus: "ready",
    chunkId: "chunk-1",
    chatId: "-100",
    messageId: 5,
    fileId: null,
    sha256: DIGEST,
    ...overrides,
  }
}

beforeEach(() => {
  authorizeToken.mockResolvedValue(granted())
  albumContains.mockResolvedValue(true)
  loadChunkPointer.mockResolvedValue(pointer())
  fetchStoredBytes.mockResolvedValue(
    BYTES.buffer.slice(BYTES.byteOffset, BYTES.byteOffset + BYTES.byteLength),
  )
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/shared/[token]/photos/[nodeId]/chunk/[index]", () => {
  it("serves the bytes to a link holder with download permission", async () => {
    const response = await GET(request(), params())

    expect(response.status).toBe(200)
    expect(response.headers.get("content-type")).toBe("application/octet-stream")
    expect(Buffer.from(await response.arrayBuffer())).toEqual(BYTES)
  })

  it("refuses a token that grants nothing", async () => {
    authorizeToken.mockResolvedValue({ ok: false })

    const response = await GET(request(), params())

    expect(response.status).toBe(404)
    expect(fetchStoredBytes).not.toHaveBeenCalled()
  })

  /** The whole point of the view-only option. */
  it("refuses a view-only share before reading any bytes", async () => {
    authorizeToken.mockResolvedValue(granted(false))

    const response = await GET(request(), params())

    expect(response.status).toBe(404)
    expect(loadChunkPointer).not.toHaveBeenCalled()
    expect(fetchStoredBytes).not.toHaveBeenCalled()
  })

  /**
   * The escalation this endpoint exists to prevent: one valid share link plus
   * a node id from somewhere else must not read a file outside the album.
   */
  it("refuses a node that is not in the shared album", async () => {
    albumContains.mockResolvedValue(false)

    const response = await GET(request(), params())

    expect(response.status).toBe(404)
    expect(fetchStoredBytes).not.toHaveBeenCalled()
  })

  it("refuses a node owned by someone other than the album's owner", async () => {
    loadChunkPointer.mockResolvedValue(pointer({ ownerId: "someone-else" }))

    const response = await GET(request(), params())

    expect(response.status).toBe(404)
    expect(fetchStoredBytes).not.toHaveBeenCalled()
  })

  it("refuses a node whose upload never finished", async () => {
    loadChunkPointer.mockResolvedValue(pointer({ nodeStatus: "pending" }))

    expect((await GET(request(), params())).status).toBe(404)
  })

  it("refuses a chunk that does not exist", async () => {
    loadChunkPointer.mockResolvedValue(null)

    expect((await GET(request(), params())).status).toBe(404)
  })

  it("rejects a malformed node id without querying", async () => {
    const response = await GET(request(), params({ nodeId: "../../secrets" }))

    expect(response.status).toBe(404)
    expect(authorizeToken).not.toHaveBeenCalled()
  })

  it.each([["-1"], ["abc"], ["1.5"]])("rejects a nonsense index %s", async (index) => {
    const response = await GET(request(), params({ index }))

    expect(response.status).toBe(400)
    expect(fetchStoredBytes).not.toHaveBeenCalled()
  })

  it("refuses an index past the end of the file", async () => {
    const response = await GET(request(), params({ index: "9999" }))

    expect(response.status).toBe(400)
  })

  /** Corruption must not reach the viewer's reassembly as valid bytes. */
  it("refuses bytes whose digest does not match what was stored", async () => {
    loadChunkPointer.mockResolvedValue(pointer({ sha256: "b".repeat(64) }))

    const response = await GET(request(), params())

    expect(response.status).toBe(502)
    await expect(response.json()).resolves.toEqual({ error: "chunk-corrupt" })
  })

  it("keeps the bytes out of any shared cache", async () => {
    const response = await GET(request(), params())

    expect(response.headers.get("cache-control")).toBe("private, max-age=3600")
  })
})
