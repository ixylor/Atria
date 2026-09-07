import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, loadPreviewPointer, persistPreviewFileId, fetchStoredBytes } = vi.hoisted(
  () => ({
    getApiSession: vi.fn(),
    loadPreviewPointer: vi.fn(),
    persistPreviewFileId: vi.fn(),
    fetchStoredBytes: vi.fn(),
  }),
)

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({ loadPreviewPointer, persistPreviewFileId }))
vi.mock("@/lib/telegram/fetch-bytes", async () => {
  const actual =
    await vi.importActual<typeof import("@/lib/telegram/fetch-bytes")>("@/lib/telegram/fetch-bytes")
  return { ...actual, fetchStoredBytes }
})

const { GET } = await import("./route")

const NODE_ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const JPEG = new Uint8Array([0xff, 0xd8, 0xff, 0xd9])

function previewRequest(id = NODE_ID) {
  return {
    request: new Request(`http://localhost:3000/api/files/${id}/preview`),
    context: { params: Promise.resolve({ id }) },
  }
}

const pointer = {
  ownerId: "user-1",
  previewId: "preview-1",
  chatId: "-100123",
  messageId: 77,
  fileId: "F",
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  loadPreviewPointer.mockResolvedValue(pointer)
  fetchStoredBytes.mockResolvedValue(JPEG.buffer)
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/files/[id]/preview", () => {
  it("refuses an anonymous caller before touching Telegram", async () => {
    getApiSession.mockResolvedValue(null)
    const { request, context } = previewRequest()

    expect((await GET(request, context)).status).toBe(401)
    expect(fetchStoredBytes).not.toHaveBeenCalled()
  })

  it("serves the preview as a JPEG", async () => {
    const { request, context } = previewRequest()

    const response = await GET(request, context)

    expect(response.status).toBe(200)
    expect(response.headers.get("content-type")).toBe("image/jpeg")
    expect(new Uint8Array(await response.arrayBuffer())).toEqual(JPEG)
  })

  /**
   * A preview is private to its owner, so it must never land in a shared
   * cache — but it also never changes, so the viewer's own browser should
   * stop re-fetching it while scrolling a grid.
   */
  it("caches privately and never publicly", async () => {
    const { request, context } = previewRequest()

    const cacheControl = (await GET(request, context)).headers.get("cache-control")

    expect(cacheControl).toContain("private")
    expect(cacheControl).not.toContain("public")
  })

  it("answers 404 for a malformed id without touching Telegram", async () => {
    const { request, context } = previewRequest("not-a-uuid")

    const response = await GET(request, context)

    expect(response.status).toBe(404)
    expect(loadPreviewPointer).not.toHaveBeenCalled()
    expect(fetchStoredBytes).not.toHaveBeenCalled()
  })

  it("answers 404 when the node has no preview", async () => {
    loadPreviewPointer.mockResolvedValue(null)
    const { request, context } = previewRequest()

    expect((await GET(request, context)).status).toBe(404)
  })

  it("answers 404 for another owner's preview", async () => {
    loadPreviewPointer.mockResolvedValue({ ...pointer, ownerId: "user-2" })
    const { request, context } = previewRequest()

    expect((await GET(request, context)).status).toBe(404)
    expect(fetchStoredBytes).not.toHaveBeenCalled()
  })

  it("passes a persist callback that writes back to this preview row", async () => {
    const { request, context } = previewRequest()

    await GET(request, context)

    const options = fetchStoredBytes.mock.calls[0][1] as {
      persistFileId: (id: string) => Promise<void>
    }
    await options.persistFileId("FRESH")
    expect(persistPreviewFileId).toHaveBeenCalledWith("preview-1", "FRESH")
  })

  // A broken tile is a cosmetic problem; it must not read as a server fault
  // the grid has to handle specially.
  it("answers 502 when the bytes cannot be read", async () => {
    fetchStoredBytes.mockRejectedValue(new Error("gone"))
    const { request, context } = previewRequest()

    expect((await GET(request, context)).status).toBe(502)
  })
})
