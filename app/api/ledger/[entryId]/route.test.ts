import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, softDeleteEntry } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  softDeleteEntry: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/ledger/repository", () => ({
  softDeleteEntry,
  listBalances: vi.fn(),
  listEntries: vi.fn(),
  addEntry: vi.fn(),
  balanceFor: vi.fn(),
}))

const { DELETE } = await import("./route")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const params = (entryId = ID) => ({ params: Promise.resolve({ entryId }) })
const request = () =>
  new Request(`http://localhost:3000/api/ledger/${ID}`, { method: "DELETE" })

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  softDeleteEntry.mockResolvedValue(true)
})

afterEach(() => vi.clearAllMocks())

describe("DELETE /api/ledger/[entryId]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await DELETE(request(), params())).status).toBe(401)
    expect(softDeleteEntry).not.toHaveBeenCalled()
  })

  it("deletes the entry", async () => {
    const response = await DELETE(request(), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ deleted: true })
    expect(softDeleteEntry).toHaveBeenCalledWith("user-1", ID)
  })

  it("answers 404 for an entry the caller does not own", async () => {
    softDeleteEntry.mockResolvedValue(false)

    expect((await DELETE(request(), params())).status).toBe(404)
  })

  it("answers 404 for a malformed id without querying", async () => {
    expect((await DELETE(request(), params("not-a-uuid"))).status).toBe(404)
    expect(softDeleteEntry).not.toHaveBeenCalled()
  })
})
