import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, findDuplicates, removeDuplicates } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  findDuplicates: vi.fn(),
  removeDuplicates: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/contacts/duplicates", () => ({ findDuplicates, removeDuplicates }))

const { GET, POST } = await import("./route")

const request = (method: string) =>
  new Request("http://localhost:3000/api/contacts/duplicates", { method })

function row(id: string) {
  return {
    id,
    displayName: "Asha Patel",
    organization: null,
    starred: false,
    hasPhoto: false,
    lastSyncedAt: null,
    createdAt: new Date(),
    phones: ["555"],
    emails: [],
  }
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  findDuplicates.mockResolvedValue([])
  removeDuplicates.mockResolvedValue({ removed: 0 })
})

afterEach(() => vi.clearAllMocks())

describe("/api/contacts/duplicates", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(request("GET"))).status).toBe(401)
    expect((await POST(request("POST"))).status).toBe(401)
    expect(findDuplicates).not.toHaveBeenCalled()
    expect(removeDuplicates).not.toHaveBeenCalled()
  })

  it("previews what would be kept and removed, for this owner only", async () => {
    findDuplicates.mockResolvedValue([{ keep: row("a"), remove: [row("b"), row("c")] }])

    const body = await (await GET(request("GET"))).json()

    expect(findDuplicates).toHaveBeenCalledWith("user-1")
    expect(body).toEqual({
      groups: [
        {
          keep: { id: "a", displayName: "Asha Patel", phone: "555" },
          remove: [
            { id: "b", displayName: "Asha Patel", phone: "555" },
            { id: "c", displayName: "Asha Patel", phone: "555" },
          ],
        },
      ],
      removable: 2,
    })
  })

  it("removes duplicates for this owner", async () => {
    removeDuplicates.mockResolvedValue({ removed: 3 })

    expect(await (await POST(request("POST"))).json()).toEqual({ removed: 3 })
    expect(removeDuplicates).toHaveBeenCalledWith("user-1")
  })
})
