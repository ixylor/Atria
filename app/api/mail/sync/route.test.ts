import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, syncAll } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  syncAll: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/mail/sync", () => ({ syncAll }))
vi.mock("@/lib/mail/gmail", () => ({ providerFor: vi.fn() }))

const { POST } = await import("./route")

function post(body?: unknown) {
  return new Request("http://localhost:3000/api/mail/sync", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
}

const ok = { accounts: [], ingested: 0, done: true }

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  syncAll.mockResolvedValue(ok)
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/mail/sync", () => {
  it("401s without a session", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(post())).status).toBe(401)
    expect(syncAll).not.toHaveBeenCalled()
  })

  it("sweeps every account when none is named", async () => {
    await POST(post())

    expect(syncAll).toHaveBeenCalledWith("user-1", expect.any(Function), undefined)
  })

  it("accepts an empty body", async () => {
    // Pull-to-refresh sends no body at all.
    expect((await POST(post())).status).toBe(200)
  })

  it("scopes to one account", async () => {
    const id = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
    await POST(post({ accountId: id }))

    expect(syncAll).toHaveBeenCalledWith("user-1", expect.any(Function), id)
  })

  it("400s on an account id that is not a uuid", async () => {
    expect((await POST(post({ accountId: "nope" }))).status).toBe(400)
  })

  it("still answers 200 when one account failed", async () => {
    // Three working mailboxes and one dead one is not a failed request.
    syncAll.mockResolvedValue({
      accounts: [
        { accountId: "a", email: "a@x.com", outcome: "error", ingested: 0, done: false },
        { accountId: "b", email: "b@x.com", outcome: "ok", ingested: 4, done: true },
      ],
      ingested: 4,
      done: false,
    })

    const response = await POST(post())

    expect(response.status).toBe(200)
    expect((await response.json()).done).toBe(false)
  })

  it("surfaces the longest retry-after a rate-limited account asked for", async () => {
    syncAll.mockResolvedValue({
      accounts: [
        { accountId: "a", email: "a@x.com", outcome: "rate_limited", ingested: 0, done: false, retryAfterSeconds: 30 },
        { accountId: "b", email: "b@x.com", outcome: "rate_limited", ingested: 0, done: false, retryAfterSeconds: 120 },
      ],
      ingested: 0,
      done: false,
    })

    expect((await POST(post())).headers.get("retry-after")).toBe("120")
  })

  it("sets no retry-after when nothing was limited", async () => {
    expect((await POST(post())).headers.get("retry-after")).toBeNull()
  })
})
