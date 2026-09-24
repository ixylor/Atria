import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, ownsContact, listDocuments, listFileRows, createDocument, getDocument } =
  vi.hoisted(() => ({
    getApiSession: vi.fn(),
    ownsContact: vi.fn(),
    listDocuments: vi.fn(),
    listFileRows: vi.fn(),
    createDocument: vi.fn(),
    getDocument: vi.fn(),
  }))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/contacts/photo", () => ({ ownsContact }))
vi.mock("@/lib/vault/repository", () => ({
  listDocuments,
  listFileRows,
  createDocument,
  getDocument,
}))

const { GET, POST } = await import("./route")

const HOLDER = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const NEW_ID = "bbbbbbbb-bbbb-4ccc-8ddd-eeeeeeeeeeee"

const row = (over: Record<string, unknown> = {}) => ({
  id: NEW_ID,
  type: "passport",
  title: null,
  holderContactId: null,
  holderName: null,
  number: "P1234567",
  issuedOn: null,
  expiresOn: null,
  notes: null,
  createdAt: new Date("2026-01-01T00:00:00Z"),
  updatedAt: new Date("2026-01-01T00:00:00Z"),
  ...over,
})

const get = (query = "?today=2026-09-24") => new Request(`http://localhost:3000/api/vault${query}`)

function post(body: unknown) {
  return new Request("http://localhost:3000/api/vault?today=2026-09-24", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  })
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  ownsContact.mockResolvedValue(true)
  listDocuments.mockResolvedValue([])
  listFileRows.mockResolvedValue([])
  createDocument.mockResolvedValue(NEW_ID)
  getDocument.mockResolvedValue(row())
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/vault", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(get())).status).toBe(401)
    expect(listDocuments).not.toHaveBeenCalled()
  })

  it("lists only the caller's documents", async () => {
    await GET(get())

    expect(listDocuments).toHaveBeenCalledWith("user-1")
  })

  it("orders by soonest expiry, never-expiring last", async () => {
    listDocuments.mockResolvedValue([
      row({ id: "never" }),
      row({ id: "later", expiresOn: "2030-01-01" }),
      row({ id: "expired", expiresOn: "2026-09-01" }),
    ])

    const { documents } = await (await GET(get())).json()

    expect(documents.map((d: { id: string }) => d.id)).toEqual(["expired", "later", "never"])
    expect(documents[0]).toMatchObject({ status: "expired", daysLeft: -23 })
  })

  it("reads files only for the documents it listed", async () => {
    listDocuments.mockResolvedValue([row({ id: "a" }), row({ id: "b" })])

    await GET(get())

    expect(listFileRows).toHaveBeenCalledWith(["a", "b"])
  })

  it("is never cached", async () => {
    expect((await GET(get())).headers.get("cache-control")).toBe("private, no-store")
  })
})

describe("POST /api/vault", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(post({ type: "passport" }))).status).toBe(401)
    expect(createDocument).not.toHaveBeenCalled()
  })

  it("creates and answers with the stored document", async () => {
    const response = await POST(post({ type: "passport", number: "P1234567" }))

    expect(response.status).toBe(201)
    expect(createDocument).toHaveBeenCalledWith("user-1", {
      type: "passport",
      title: null,
      holderContactId: null,
      number: "P1234567",
      issuedOn: null,
      expiresOn: null,
      notes: null,
    })
    expect((await response.json()).document).toMatchObject({ id: NEW_ID, files: [] })
  })

  it("answers 400 title-required for Other without a title", async () => {
    const response = await POST(post({ type: "other" }))

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "title-required" })
    expect(createDocument).not.toHaveBeenCalled()
  })

  it("answers 400 for a malformed body", async () => {
    const response = await POST(post({ type: "ration_card" }))

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "invalid-body" })
  })

  // Someone else's contact id must never become a holder here, and the answer
  // must not reveal whether that contact exists.
  it("answers 400 invalid-holder for a contact the caller does not own", async () => {
    ownsContact.mockResolvedValue(false)

    const response = await POST(post({ type: "passport", holderContactId: HOLDER }))

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "invalid-holder" })
    expect(ownsContact).toHaveBeenCalledWith("user-1", HOLDER)
    expect(createDocument).not.toHaveBeenCalled()
  })

  it("checks no holder when the document is the owner's own", async () => {
    await POST(post({ type: "passport" }))

    expect(ownsContact).not.toHaveBeenCalled()
  })
})
