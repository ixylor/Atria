import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { CHUNK_SIZE } from "@/lib/upload/rules"

const getApiSession = vi.fn()
const findLiveSibling = vi.fn()
const findParent = vi.fn()
const findActiveSession = vi.fn()
const listChunkIndices = vi.fn()
const createNodeAndSession = vi.fn()
const replaceSession = vi.fn()

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({
  findLiveSibling,
  findParent,
  findActiveSession,
  listChunkIndices,
  createNodeAndSession,
  replaceSession,
}))

const { POST } = await import("./route")

function initRequest(body: unknown) {
  return new Request("http://localhost:3000/api/upload/init", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  })
}

const validBody = {
  name: "report.pdf",
  size: CHUNK_SIZE * 2 + 10,
  mimeType: "application/pdf",
  parentId: null,
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  findLiveSibling.mockResolvedValue(null)
  findParent.mockResolvedValue(null)
  createNodeAndSession.mockImplementation(async (input) => ({
    nodeId: input.nodeId,
    sessionId: input.sessionId,
  }))
  listChunkIndices.mockResolvedValue([])
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/upload/init", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(401)
    expect(createNodeAndSession).not.toHaveBeenCalled()
  })

  it("creates a pending node and a session with the derived chunk count", async () => {
    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(200)
    const payload = await response.json()
    expect(payload.chunkSize).toBe(CHUNK_SIZE)
    expect(payload.totalChunks).toBe(3)
    expect(payload.receivedIndices).toEqual([])
    expect(createNodeAndSession).toHaveBeenCalledWith(
      expect.objectContaining({
        ownerId: "user-1",
        name: "report.pdf",
        size: CHUNK_SIZE * 2 + 10,
        totalChunks: 3,
      }),
    )
  })

  it("rejects a name that could escape its parent", async () => {
    const response = await POST(initRequest({ ...validBody, name: "../secrets" }))

    expect(response.status).toBe(400)
    expect(createNodeAndSession).not.toHaveBeenCalled()
  })

  it("refuses to overwrite a file that is already ready", async () => {
    findLiveSibling.mockResolvedValue({ id: "node-9", status: "ready", size: 1 })

    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(409)
    expect((await response.json()).error).toBe("name-taken")
  })

  it("resumes a pending upload and reports which indices already landed", async () => {
    findLiveSibling.mockResolvedValue({ id: "node-9", status: "pending", size: CHUNK_SIZE * 2 + 10 })
    findActiveSession.mockResolvedValue({ id: "session-9", totalChunks: 3 })
    listChunkIndices.mockResolvedValue([0, 2])

    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(200)
    const payload = await response.json()
    expect(payload.nodeId).toBe("node-9")
    expect(payload.sessionId).toBe("session-9")
    expect(payload.receivedIndices).toEqual([0, 2])
    expect(createNodeAndSession).not.toHaveBeenCalled()
  })

  it("mints a fresh session for a pending node whose session expired, keeping the chunks", async () => {
    findLiveSibling.mockResolvedValue({ id: "node-9", status: "pending", size: CHUNK_SIZE * 2 + 10 })
    findActiveSession.mockResolvedValue(null)
    listChunkIndices.mockResolvedValue([0])
    replaceSession.mockResolvedValue({ sessionId: "session-new" })

    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(200)
    const payload = await response.json()
    expect(payload.sessionId).toBe("session-new")
    expect(payload.receivedIndices).toEqual([0])
  })

  it("discards stale chunks when the retry is a different file under the same name", async () => {
    findLiveSibling.mockResolvedValue({ id: "node-9", status: "pending", size: 999 })
    findActiveSession.mockResolvedValue(null)
    replaceSession.mockResolvedValue({ sessionId: "session-new" })

    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(200)
    expect(replaceSession).toHaveBeenCalledWith(
      expect.objectContaining({ nodeId: "node-9", discardChunks: true }),
    )
    expect((await response.json()).receivedIndices).toEqual([])
  })

  it("rejects a parent that is not a folder the caller owns", async () => {
    findParent.mockResolvedValue(null)

    const response = await POST(
      initRequest({ ...validBody, parentId: "11111111-2222-4333-8444-555555555555" }),
    )

    expect(response.status).toBe(404)
    expect((await response.json()).error).toBe("parent-not-found")
  })
})
