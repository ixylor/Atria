import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, deleteNode } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  deleteNode: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/drive/delete", () => ({ deleteNode }))

const { DELETE } = await import("./route")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const params = (id = ID) => ({ params: Promise.resolve({ id }) })

function request() {
  return new Request(`http://localhost:3000/api/files/${ID}`, { method: "DELETE" })
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  deleteNode.mockResolvedValue(true)
})

afterEach(() => vi.clearAllMocks())

describe("DELETE /api/files/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    const response = await DELETE(request(), params())

    expect(response.status).toBe(401)
    expect(deleteNode).not.toHaveBeenCalled()
  })

  it("soft-deletes the file", async () => {
    const response = await DELETE(request(), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ ok: true })
    expect(deleteNode).toHaveBeenCalledWith("user-1", ID)
  })

  it("answers 404 for a file the caller does not own, or that never existed", async () => {
    deleteNode.mockResolvedValue(false)

    const response = await DELETE(request(), params())

    expect(response.status).toBe(404)
  })

  it("answers 404 for a malformed id without querying", async () => {
    const response = await DELETE(request(), params("not-a-uuid"))

    expect(response.status).toBe(404)
    expect(deleteNode).not.toHaveBeenCalled()
  })
})
