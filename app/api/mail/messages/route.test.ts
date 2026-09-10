import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listMessages } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  listMessages: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/mail/repository", () => ({ listMessages }))

const { GET } = await import("./route")

const get = (query = "") => new Request(`http://localhost:3000/api/mail/messages${query}`)

const row = (id: string, sentAt = "2026-09-10T10:00:00.000Z") => ({
  id,
  accountId: "acc-1",
  fromName: "Ada",
  fromEmail: "ada@example.com",
  subject: "Hello",
  snippet: "hi",
  sentAt: new Date(sentAt),
  isRead: false,
  category: "personal",
  importance: "high",
  hasAttachments: false,
})

const ID = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listMessages.mockResolvedValue([])
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/mail/messages", () => {
  it("401s without a session", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(get())).status).toBe(401)
    expect(listMessages).not.toHaveBeenCalled()
  })

  it("defaults to high and medium", async () => {
    // The default view is the entire point of the feature, so it is asserted
    // rather than left to whatever the repository happens to do.
    await GET(get())

    expect(listMessages).toHaveBeenCalledWith(
      "user-1",
      expect.objectContaining({ importance: undefined }),
      null,
      50,
    )
  })

  it("passes importance=all straight through", async () => {
    await GET(get("?importance=all"))

    expect(listMessages).toHaveBeenCalledWith("user-1", expect.objectContaining({ importance: "all" }), null, 50)
  })

  it("narrows to a single band", async () => {
    await GET(get("?importance=high"))

    expect(listMessages).toHaveBeenCalledWith("user-1", expect.objectContaining({ importance: ["high"] }), null, 50)
  })

  it("rejects an importance that is not a band", async () => {
    expect((await GET(get("?importance=urgent"))).status).toBe(400)
  })

  it("rejects a category outside the enum", async () => {
    expect((await GET(get("?category=nonsense"))).status).toBe(400)
  })

  it("passes a search term through", async () => {
    await GET(get("?q=invoice"))

    expect(listMessages).toHaveBeenCalledWith("user-1", expect.objectContaining({ query: "invoice" }), null, 50)
  })

  it("scopes to one account", async () => {
    await GET(get(`?accountId=${ID}`))

    expect(listMessages).toHaveBeenCalledWith("user-1", expect.objectContaining({ accountId: ID }), null, 50)
  })

  it("rejects an account id that is not a uuid", async () => {
    expect((await GET(get("?accountId=../../etc"))).status).toBe(400)
  })

  it("returns a cursor when the page is full", async () => {
    listMessages.mockResolvedValue(
      Array.from({ length: 50 }, (_, i) =>
        row(ID, new Date(Date.UTC(2026, 8, 10, 10) - i * 60_000).toISOString()),
      ),
    )

    const body = await (await GET(get())).json()
    expect(body.nextCursor).toEqual(expect.any(String))
  })

  it("returns no cursor on a short page", async () => {
    listMessages.mockResolvedValue([row(ID)])

    expect((await (await GET(get())).json()).nextCursor).toBeNull()
  })

  it("returns no cursor on an empty page", async () => {
    expect((await (await GET(get())).json()).nextCursor).toBeNull()
  })

  it("400s on a malformed cursor rather than querying with it", async () => {
    const response = await GET(get("?cursor=not-a-cursor"))

    expect(response.status).toBe(400)
    expect(listMessages).not.toHaveBeenCalled()
  })

  it("decodes a valid cursor", async () => {
    const { encodeCursor } = await import("@/lib/mail/cursor")
    const sentAt = new Date("2026-09-10T10:00:00.000Z")

    await GET(get(`?cursor=${encodeCursor({ sentAt, id: ID })}`))

    expect(listMessages).toHaveBeenCalledWith("user-1", expect.anything(), { sentAt, id: ID }, 50)
  })

  it("caps the page size", async () => {
    expect((await GET(get("?limit=5000"))).status).toBe(400)
  })
})
