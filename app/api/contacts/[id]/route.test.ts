import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, getContact, updateContact, softDeleteContact } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  getContact: vi.fn(),
  updateContact: vi.fn(),
  softDeleteContact: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/contacts/repository", () => ({
  getContact,
  updateContact,
  softDeleteContact,
  createContact: vi.fn(),
  listContacts: vi.fn(),
  DEFAULT_PAGE_SIZE: 50,
  MAX_PAGE_SIZE: 200,
}))

const { GET, PATCH, DELETE } = await import("./route")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const params = (id = ID) => ({ params: Promise.resolve({ id }) })

function request(method = "GET", body?: unknown) {
  return new Request(`http://localhost:3000/api/contacts/${ID}`, {
    method,
    headers: { "content-type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  getContact.mockResolvedValue({ id: ID, displayName: "Asha Patel", fields: [] })
  updateContact.mockResolvedValue(true)
  softDeleteContact.mockResolvedValue(true)
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/contacts/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(request(), params())).status).toBe(401)
    expect(getContact).not.toHaveBeenCalled()
  })

  it("returns the contact", async () => {
    const response = await GET(request(), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({
      contact: { id: ID, displayName: "Asha Patel", fields: [] },
    })
  })

  // A contact belonging to someone else answers exactly as a missing one does,
  // so the API cannot be used to discover which ids exist.
  it("answers 404 for a contact the caller does not own", async () => {
    getContact.mockResolvedValue(null)

    const response = await GET(request(), params())

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
  })

  it("answers 404 for a malformed id without querying", async () => {
    const response = await GET(request(), params("not-a-uuid"))

    expect(response.status).toBe(404)
    expect(getContact).not.toHaveBeenCalled()
  })
})

describe("PATCH /api/contacts/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await PATCH(request("PATCH", { displayName: "A" }), params())).status).toBe(401)
    expect(updateContact).not.toHaveBeenCalled()
  })

  it("updates the contact", async () => {
    const response = await PATCH(request("PATCH", { displayName: "Asha Patel" }), params())

    expect(response.status).toBe(200)
    expect(updateContact).toHaveBeenCalledWith(
      "user-1",
      ID,
      expect.objectContaining({ displayName: "Asha Patel" }),
    )
  })

  // Wholesale replacement: an empty list means the user removed every field.
  it("replaces the field list wholesale, empty included", async () => {
    await PATCH(request("PATCH", { displayName: "Asha", fields: [] }), params())

    expect(updateContact).toHaveBeenCalledWith(
      "user-1",
      ID,
      expect.objectContaining({ fields: [] }),
    )
  })

  it("answers 404 for a contact the caller does not own", async () => {
    updateContact.mockResolvedValue(false)

    const response = await PATCH(request("PATCH", { displayName: "Asha" }), params())

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
  })

  it("answers 400 on a body that is not JSON", async () => {
    const response = await PATCH(
      new Request(`http://localhost:3000/api/contacts/${ID}`, {
        method: "PATCH",
        headers: { "content-type": "application/json" },
        body: "{not json",
      }),
      params(),
    )

    expect(response.status).toBe(400)
    expect(updateContact).not.toHaveBeenCalled()
  })

  it("rejects an update that would leave the contact unnameable", async () => {
    const response = await PATCH(request("PATCH", { notes: "hmm" }), params())

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "name-required" })
    expect(updateContact).not.toHaveBeenCalled()
  })
})

describe("DELETE /api/contacts/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await DELETE(request("DELETE"), params())).status).toBe(401)
    expect(softDeleteContact).not.toHaveBeenCalled()
  })

  it("soft-deletes the contact", async () => {
    const response = await DELETE(request("DELETE"), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ deleted: true })
    expect(softDeleteContact).toHaveBeenCalledWith("user-1", ID)
  })

  it("answers 404 for a contact the caller does not own", async () => {
    softDeleteContact.mockResolvedValue(false)

    expect((await DELETE(request("DELETE"), params())).status).toBe(404)
  })
})
