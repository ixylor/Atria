import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, ownsContact, getDocument, updateDocument, softDeleteDocument, listFileRows } =
  vi.hoisted(() => ({
    getApiSession: vi.fn(),
    ownsContact: vi.fn(),
    getDocument: vi.fn(),
    updateDocument: vi.fn(),
    softDeleteDocument: vi.fn(),
    listFileRows: vi.fn(),
  }))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/contacts/photo", () => ({ ownsContact }))
vi.mock("@/lib/vault/repository", () => ({
  getDocument,
  updateDocument,
  softDeleteDocument,
  listFileRows,
}))

const { GET, PATCH, DELETE } = await import("./route")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const HOLDER = "cccccccc-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const OTHER_HOLDER = "dddddddd-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const params = (id = ID) => ({ params: Promise.resolve({ id }) })

const stored = {
  id: ID,
  type: "passport",
  title: null,
  holderContactId: HOLDER,
  holderName: "Papa",
  number: "P1234567",
  issuedOn: null,
  expiresOn: "2026-10-18",
  notes: "in the safe",
  createdAt: new Date("2026-01-01T00:00:00Z"),
  updatedAt: new Date("2026-01-01T00:00:00Z"),
}

function request(method = "GET", body?: unknown) {
  return new Request(`http://localhost:3000/api/vault/${ID}?today=2026-09-24`, {
    method,
    headers: { "content-type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  ownsContact.mockResolvedValue(true)
  getDocument.mockResolvedValue(stored)
  updateDocument.mockResolvedValue(true)
  softDeleteDocument.mockResolvedValue(true)
  listFileRows.mockResolvedValue([
    {
      documentId: ID,
      groupId: "g1",
      variant: "original",
      position: 0,
      fileName: "front.jpg",
      mimeType: "image/jpeg",
      sizeBytes: 10,
      width: 1,
      height: 1,
    },
  ])
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/vault/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(request(), params())).status).toBe(401)
    expect(getDocument).not.toHaveBeenCalled()
  })

  it("returns the document with its files, notes and expiry", async () => {
    const response = await GET(request(), params())

    expect(response.status).toBe(200)
    expect(response.headers.get("cache-control")).toBe("private, no-store")
    const { document } = await response.json()
    expect(document).toMatchObject({
      id: ID,
      notes: "in the safe",
      holderName: "Papa",
      status: "soon",
      daysLeft: 24,
    })
    expect(document.files).toHaveLength(1)
    expect(listFileRows).toHaveBeenCalledWith([ID])
  })

  it("answers 404 for a document the caller does not own", async () => {
    getDocument.mockResolvedValue(null)

    const response = await GET(request(), params())

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
    expect(listFileRows).not.toHaveBeenCalled()
  })

  it("answers 404 for a malformed id without querying", async () => {
    expect((await GET(request(), params("nope"))).status).toBe(404)
    expect(getDocument).not.toHaveBeenCalled()
  })
})

describe("PATCH /api/vault/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await PATCH(request("PATCH", { type: "passport" }), params())).status).toBe(401)
    expect(updateDocument).not.toHaveBeenCalled()
  })

  it("replaces the editable fields", async () => {
    const response = await PATCH(
      request("PATCH", { type: "passport", holderContactId: HOLDER, expiresOn: "2036-10-18" }),
      params(),
    )

    expect(response.status).toBe(200)
    expect(updateDocument).toHaveBeenCalledWith("user-1", ID, {
      type: "passport",
      title: null,
      holderContactId: HOLDER,
      number: null,
      issuedOn: null,
      expiresOn: "2036-10-18",
      notes: null,
    })
  })

  // The holder may have been soft-deleted since. Re-saving an edit that never
  // touched the holder must not start failing because of that.
  it("does not re-check a holder that has not changed", async () => {
    ownsContact.mockResolvedValue(false)

    const response = await PATCH(request("PATCH", { type: "passport", holderContactId: HOLDER }), params())

    expect(response.status).toBe(200)
    expect(ownsContact).not.toHaveBeenCalled()
  })

  it("answers 400 invalid-holder when changing to someone else's contact", async () => {
    ownsContact.mockResolvedValue(false)

    const response = await PATCH(
      request("PATCH", { type: "passport", holderContactId: OTHER_HOLDER }),
      params(),
    )

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "invalid-holder" })
    expect(updateDocument).not.toHaveBeenCalled()
  })

  it("answers 400 title-required when changing to Other without a title", async () => {
    const response = await PATCH(request("PATCH", { type: "other" }), params())

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "title-required" })
  })

  it("answers 404 for a document the caller does not own", async () => {
    getDocument.mockResolvedValue(null)

    expect((await PATCH(request("PATCH", { type: "passport" }), params())).status).toBe(404)
    expect(updateDocument).not.toHaveBeenCalled()
  })

  it("answers 404 when the document vanished between read and write", async () => {
    updateDocument.mockResolvedValue(false)

    expect((await PATCH(request("PATCH", { type: "passport" }), params())).status).toBe(404)
  })
})

describe("DELETE /api/vault/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await DELETE(request("DELETE"), params())).status).toBe(401)
    expect(softDeleteDocument).not.toHaveBeenCalled()
  })

  it("soft-deletes", async () => {
    const response = await DELETE(request("DELETE"), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ deleted: true })
    expect(softDeleteDocument).toHaveBeenCalledWith("user-1", ID)
  })

  it("answers 404 for a document the caller does not own", async () => {
    softDeleteDocument.mockResolvedValue(false)

    expect((await DELETE(request("DELETE"), params())).status).toBe(404)
  })
})
