import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, getMessage, setRead, syncableAccounts, markRead, providerFor } = vi.hoisted(
  () => ({
    getApiSession: vi.fn(),
    getMessage: vi.fn(),
    setRead: vi.fn(),
    syncableAccounts: vi.fn(),
    markRead: vi.fn(),
    providerFor: vi.fn(),
  }),
)

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/mail/repository", () => ({ getMessage, setRead, syncableAccounts }))
vi.mock("@/lib/mail/gmail", () => ({ providerFor }))

const { GET, PATCH } = await import("./route")

const ID = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
const params = (id: string) => ({ params: Promise.resolve({ id }) })

const request = (body?: unknown) =>
  new Request(`http://localhost:3000/api/mail/messages/${ID}`, {
    method: body === undefined ? "GET" : "PATCH",
    body: body === undefined ? undefined : JSON.stringify(body),
  })

const message = {
  id: ID,
  accountId: "acc-1",
  providerMessageId: "gmail-1",
  subject: "Hello",
  attachments: [],
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  getMessage.mockResolvedValue(message)
  setRead.mockResolvedValue(true)
  syncableAccounts.mockResolvedValue([{ id: "acc-1", provider: "gmail", accessToken: "a" }])
  providerFor.mockReturnValue({ markRead })
  markRead.mockResolvedValue(undefined)
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/mail/messages/[id]", () => {
  it("401s without a session", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(request(), params(ID))).status).toBe(401)
  })

  it("returns the message", async () => {
    expect((await (await GET(request(), params(ID))).json()).message.id).toBe(ID)
  })

  it("404s for someone else's message", async () => {
    // The repository scopes by owner, so this is the same answer a message
    // that does not exist gets — the API cannot be used to probe for ids.
    getMessage.mockResolvedValue(null)

    expect((await GET(request(), params(ID))).status).toBe(404)
  })

  it("404s on an id that is not a uuid, without querying", async () => {
    expect((await GET(request(), params("../../etc/passwd"))).status).toBe(404)
    expect(getMessage).not.toHaveBeenCalled()
  })
})

describe("PATCH /api/mail/messages/[id]", () => {
  it("401s without a session", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await PATCH(request({ isRead: true }), params(ID))).status).toBe(401)
    expect(setRead).not.toHaveBeenCalled()
  })

  it("marks read locally and at the provider", async () => {
    const body = await (await PATCH(request({ isRead: true }), params(ID))).json()

    expect(setRead).toHaveBeenCalledWith("user-1", ID, true)
    expect(markRead).toHaveBeenCalledWith(expect.anything(), "gmail-1", true)
    expect(body).toEqual({ isRead: true, syncedToProvider: true })
  })

  it("marks unread too", async () => {
    await PATCH(request({ isRead: false }), params(ID))

    expect(markRead).toHaveBeenCalledWith(expect.anything(), "gmail-1", false)
  })

  it("still succeeds when the provider push fails", async () => {
    // Refusing to mark a message read because Gmail is down would be worse
    // than the two disagreeing until the next incremental sync.
    markRead.mockRejectedValue(new Error("gmail is down"))

    const response = await PATCH(request({ isRead: true }), params(ID))

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ isRead: true, syncedToProvider: false })
  })

  it("succeeds when the account has no live token", async () => {
    syncableAccounts.mockResolvedValue([])

    expect((await (await PATCH(request({ isRead: true }), params(ID))).json()).syncedToProvider).toBe(false)
  })

  it("400s on a body that is not a boolean flag", async () => {
    expect((await PATCH(request({ isRead: "yes" }), params(ID))).status).toBe(400)
  })

  it("404s for someone else's message", async () => {
    getMessage.mockResolvedValue(null)

    expect((await PATCH(request({ isRead: true }), params(ID))).status).toBe(404)
    expect(setRead).not.toHaveBeenCalled()
  })
})
