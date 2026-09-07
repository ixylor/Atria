import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { CHUNK_SIZE } from "@/lib/upload/rules"

const getApiSession = vi.fn()
const loadSessionContext = vi.fn()
const summariseChunks = vi.fn()
const finalise = vi.fn()

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({ loadSessionContext, summariseChunks, finalise }))

const { POST } = await import("./route")

const SESSION_ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const SHA = "a".repeat(64)

function completeRequest(body: unknown = { sessionId: SESSION_ID, sha256: SHA }) {
  return new Request("http://localhost:3000/api/upload/complete", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  })
}

const context = {
  sessionId: SESSION_ID,
  nodeId: "node-1",
  ownerId: "user-1",
  size: CHUNK_SIZE * 2 + 10,
  totalChunks: 3,
  status: "active" as const,
  nodeStatus: "pending" as const,
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  loadSessionContext.mockResolvedValue(context)
  summariseChunks.mockResolvedValue({ indices: [0, 1, 2], totalBytes: CHUNK_SIZE * 2 + 10 })
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/upload/complete", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(completeRequest())).status).toBe(401)
    expect(finalise).not.toHaveBeenCalled()
  })

  it("flips the node to ready and records the whole-file hash", async () => {
    const response = await POST(completeRequest())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ nodeId: "node-1", status: "ready" })
    expect(finalise).toHaveBeenCalledWith({
      nodeId: "node-1",
      sessionId: SESSION_ID,
      sha256: SHA,
      size: CHUNK_SIZE * 2 + 10,
    })
  })

  it("names the missing indices instead of a bare failure, so the client can resend them", async () => {
    summariseChunks.mockResolvedValue({ indices: [0, 2], totalBytes: CHUNK_SIZE + 10 })

    const response = await POST(completeRequest())

    expect(response.status).toBe(409)
    expect(await response.json()).toMatchObject({ error: "missing-chunks", missing: [1] })
    expect(finalise).not.toHaveBeenCalled()
  })

  it("refuses to finalise when the stored bytes do not add up to the declared size", async () => {
    summariseChunks.mockResolvedValue({ indices: [0, 1, 2], totalBytes: 5 })

    const response = await POST(completeRequest())

    expect(response.status).toBe(409)
    expect((await response.json()).error).toBe("size-mismatch")
    expect(finalise).not.toHaveBeenCalled()
  })

  it("finalises an empty file with no chunks at all", async () => {
    loadSessionContext.mockResolvedValue({ ...context, size: 0, totalChunks: 0 })
    summariseChunks.mockResolvedValue({ indices: [], totalBytes: 0 })

    expect((await POST(completeRequest())).status).toBe(200)
    expect(finalise).toHaveBeenCalled()
  })

  it("is idempotent for a session that already completed", async () => {
    loadSessionContext.mockResolvedValue({ ...context, status: "completed", nodeStatus: "ready" })

    const response = await POST(completeRequest())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ nodeId: "node-1", status: "ready" })
    expect(finalise).not.toHaveBeenCalled()
  })

  it("hides another user's session", async () => {
    loadSessionContext.mockResolvedValue({ ...context, ownerId: "someone-else" })

    expect((await POST(completeRequest())).status).toBe(404)
  })

  it("rejects a hash that is not 64 hex characters", async () => {
    const response = await POST(completeRequest({ sessionId: SESSION_ID, sha256: "nope" }))

    expect(response.status).toBe(400)
    expect(finalise).not.toHaveBeenCalled()
  })
})
