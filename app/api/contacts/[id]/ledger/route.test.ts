import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listEntries, addEntry, balanceFor } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  listEntries: vi.fn(),
  addEntry: vi.fn(),
  balanceFor: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/ledger/repository", () => ({
  listEntries,
  addEntry,
  balanceFor,
  listBalances: vi.fn(),
  softDeleteEntry: vi.fn(),
}))

const { GET, POST } = await import("./route")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const params = (id = ID) => ({ params: Promise.resolve({ id }) })

function request(method = "GET", body?: unknown) {
  return new Request(`http://localhost:3000/api/contacts/${ID}/ledger`, {
    method,
    headers: { "content-type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
}

const entry = {
  direction: "lent",
  amountMinor: 500000,
  occurredOn: "2026-09-01",
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listEntries.mockResolvedValue([])
  addEntry.mockResolvedValue({ id: "entry-1", ...entry, currency: "INR", note: null })
  balanceFor.mockResolvedValue(500000)
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/contacts/[id]/ledger", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(request(), params())).status).toBe(401)
    expect(listEntries).not.toHaveBeenCalled()
  })

  it("returns the entries and the running balance", async () => {
    const response = await GET(request(), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ entries: [], balanceMinor: 500000, currency: "INR" })
  })

  it("answers 404 for a contact the caller does not own", async () => {
    listEntries.mockResolvedValue(null)

    const response = await GET(request(), params())

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
  })

  it("answers 404 for a malformed id without querying", async () => {
    expect((await GET(request(), params("not-a-uuid"))).status).toBe(404)
    expect(listEntries).not.toHaveBeenCalled()
  })
})

describe("POST /api/contacts/[id]/ledger", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(request("POST", entry), params())).status).toBe(401)
    expect(addEntry).not.toHaveBeenCalled()
  })

  it("records an entry", async () => {
    const response = await POST(request("POST", entry), params())

    expect(response.status).toBe(201)
    expect(addEntry).toHaveBeenCalledWith("user-1", ID, {
      direction: "lent",
      amountMinor: 500000,
      currency: "INR",
      occurredOn: "2026-09-01",
      note: null,
    })
  })

  // Settling up is not a special endpoint — it is an entry the other way.
  it("records a repayment as an ordinary opposite entry", async () => {
    await POST(request("POST", { ...entry, direction: "borrowed" }), params())

    expect(addEntry).toHaveBeenCalledWith(
      "user-1",
      ID,
      expect.objectContaining({ direction: "borrowed" }),
    )
  })

  it("rejects a non-integer amount, because money is counted in whole paise", async () => {
    const response = await POST(request("POST", { ...entry, amountMinor: 12.5 }), params())

    expect(response.status).toBe(400)
    expect(addEntry).not.toHaveBeenCalled()
  })

  it("rejects a zero or negative amount, since direction carries the sign", async () => {
    expect((await POST(request("POST", { ...entry, amountMinor: 0 }), params())).status).toBe(400)
    expect((await POST(request("POST", { ...entry, amountMinor: -1 }), params())).status).toBe(400)
    expect(addEntry).not.toHaveBeenCalled()
  })

  it("rejects an unknown direction", async () => {
    const response = await POST(request("POST", { ...entry, direction: "gifted" }), params())

    expect(response.status).toBe(400)
    expect(addEntry).not.toHaveBeenCalled()
  })

  it("rejects a date that is not a real date", async () => {
    const response = await POST(request("POST", { ...entry, occurredOn: "2027-02-29" }), params())

    expect(response.status).toBe(400)
    expect(addEntry).not.toHaveBeenCalled()
  })

  it("answers 404 for a contact the caller does not own", async () => {
    addEntry.mockResolvedValue(null)

    const response = await POST(request("POST", entry), params())

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
  })

  it("answers 400 on a body that is not JSON", async () => {
    const response = await POST(
      new Request(`http://localhost:3000/api/contacts/${ID}/ledger`, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: "{not json",
      }),
      params(),
    )

    expect(response.status).toBe(400)
    expect(addEntry).not.toHaveBeenCalled()
  })
})
