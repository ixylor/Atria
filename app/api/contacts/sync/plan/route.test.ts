import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, planSync } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  planSync: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/contacts/sync", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/lib/contacts/sync")>()),
  planSync,
}))

const { POST } = await import("./route")

function post(body: unknown) {
  return new Request("http://localhost:3000/api/contacts/sync/plan", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  })
}

const entries = [
  { sourceKey: "device-1:a", sourceHash: "h1" },
  { sourceKey: "device-1:b", sourceHash: "h2" },
]

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  planSync.mockResolvedValue({ stale: [], adopted: 0 })
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/contacts/sync/plan", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(post({ entries }))).status).toBe(401)
    expect(planSync).not.toHaveBeenCalled()
  })

  // An unchanged address book is one small request and no writes at all.
  it("asks for nothing when the phone has not changed", async () => {
    const response = await POST(post({ entries }))

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ stale: [], adopted: 0 })
    expect(planSync).toHaveBeenCalledWith("user-1", entries)
  })

  it("returns the keys the server needs in full", async () => {
    planSync.mockResolvedValue({ stale: ["device-1:b"], adopted: 0 })

    expect(await (await POST(post({ entries }))).json()).toEqual({ stale: ["device-1:b"], adopted: 0 })
  })

  it("accepts an empty phone", async () => {
    const response = await POST(post({ entries: [] }))

    expect(response.status).toBe(200)
    expect(planSync).toHaveBeenCalledWith("user-1", [])
  })

  it("rejects more entries than one request may carry", async () => {
    const response = await POST(
      post({
        entries: Array.from({ length: 2001 }, (_, index) => ({
          sourceKey: `device-1:${index}`,
          sourceHash: "h",
        })),
      }),
    )

    expect(response.status).toBe(400)
    expect(planSync).not.toHaveBeenCalled()
  })

  it("rejects an entry missing its hash", async () => {
    const response = await POST(post({ entries: [{ sourceKey: "device-1:a" }] }))

    expect(response.status).toBe(400)
    expect(planSync).not.toHaveBeenCalled()
  })

  // A device id (36-char UUID) plus a colon plus an Android lookup key: a
  // contact aggregated from several accounts (Google, a SIM, WhatsApp, …)
  // produces a lookup key well past 300 characters on a real phone, so the
  // bound has to hold a realistic one, not just a short example.
  it("accepts a source key as long as a heavily-merged phone contact produces", async () => {
    const longSourceKey = "a".repeat(347)
    const response = await POST(post({ entries: [{ sourceKey: longSourceKey, sourceHash: "h1" }] }))

    expect(response.status).toBe(200)
    expect(planSync).toHaveBeenCalledWith("user-1", [{ sourceKey: longSourceKey, sourceHash: "h1" }])
  })

  it("answers 400 on a body that is not JSON", async () => {
    const response = await POST(
      new Request("http://localhost:3000/api/contacts/sync/plan", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: "{not json",
      }),
    )

    expect(response.status).toBe(400)
    expect(planSync).not.toHaveBeenCalled()
  })
})
