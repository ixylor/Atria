import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listContacts, createContact, getContact } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  listContacts: vi.fn(),
  createContact: vi.fn(),
  getContact: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/contacts/repository", () => ({
  listContacts,
  createContact,
  getContact,
  DEFAULT_PAGE_SIZE: 50,
  MAX_PAGE_SIZE: 200,
}))

const { GET, POST } = await import("./route")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

function get(url = "http://localhost:3000/api/contacts") {
  return new Request(url)
}

function post(body: unknown) {
  return new Request("http://localhost:3000/api/contacts", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  })
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listContacts.mockResolvedValue({ contacts: [], nextCursor: null })
  createContact.mockResolvedValue(ID)
  getContact.mockResolvedValue({ id: ID, displayName: "Asha Patel", fields: [] })
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/contacts", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(get())).status).toBe(401)
    expect(listContacts).not.toHaveBeenCalled()
  })

  it("lists the caller's contacts", async () => {
    const response = await GET(get())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ contacts: [], nextCursor: null })
    expect(listContacts).toHaveBeenCalledWith("user-1", {
      q: undefined,
      cursor: undefined,
      limit: undefined,
    })
  })

  it("passes the search term and cursor through", async () => {
    await GET(get("http://localhost:3000/api/contacts?q=asha&cursor=abc&limit=10"))

    expect(listContacts).toHaveBeenCalledWith("user-1", { q: "asha", cursor: "abc", limit: 10 })
  })

  it("ignores a limit that is not a positive integer rather than erroring", async () => {
    await GET(get("http://localhost:3000/api/contacts?limit=nonsense"))

    expect(listContacts).toHaveBeenCalledWith("user-1", {
      q: undefined,
      cursor: undefined,
      limit: undefined,
    })
  })
})

describe("POST /api/contacts", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(post({ displayName: "Asha" }))).status).toBe(401)
    expect(createContact).not.toHaveBeenCalled()
  })

  it("creates a contact with only a name", async () => {
    const response = await POST(post({ displayName: "Asha Patel" }))

    expect(response.status).toBe(201)
    expect(createContact).toHaveBeenCalledWith(
      "user-1",
      expect.objectContaining({ displayName: "Asha Patel", fields: [] }),
    )
  })

  // The whole point of the model: everything but a name is optional.
  it("accepts a contact that is only a phone number, naming it after that number", async () => {
    await POST(post({ fields: [{ kind: "phone", value: "555" }] }))

    expect(createContact).toHaveBeenCalledWith(
      "user-1",
      expect.objectContaining({ displayName: "555" }),
    )
  })

  it("rejects a contact with nothing to name it after", async () => {
    const response = await POST(post({ notes: "no idea who this is" }))

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "name-required" })
    expect(createContact).not.toHaveBeenCalled()
  })

  it("accepts a yearless birthday and stores it in the placeholder year", async () => {
    await POST(post({ displayName: "Asha", birthday: "--03-14" }))

    expect(createContact).toHaveBeenCalledWith(
      "user-1",
      expect.objectContaining({ birthday: "2000-03-14", birthdayHasYear: false }),
    )
  })

  it("accepts a full birthday", async () => {
    await POST(post({ displayName: "Asha", birthday: "1990-03-14" }))

    expect(createContact).toHaveBeenCalledWith(
      "user-1",
      expect.objectContaining({ birthday: "1990-03-14", birthdayHasYear: true }),
    )
  })

  it("rejects a birthday that is not a date", async () => {
    const response = await POST(post({ displayName: "Asha", birthday: "14/03/1990" }))

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "invalid-body" })
  })

  it("rejects an unknown field kind", async () => {
    const response = await POST(
      post({ displayName: "Asha", fields: [{ kind: "telepathy", value: "x" }] }),
    )

    expect(response.status).toBe(400)
    expect(createContact).not.toHaveBeenCalled()
  })

  it("rejects more fields than one contact may have", async () => {
    const response = await POST(
      post({
        displayName: "Asha",
        fields: Array.from({ length: 101 }, () => ({ kind: "phone", value: "555" })),
      }),
    )

    expect(response.status).toBe(400)
    expect(createContact).not.toHaveBeenCalled()
  })

  it("answers 400 rather than throwing on a body that is not JSON", async () => {
    const response = await POST(
      new Request("http://localhost:3000/api/contacts", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: "{not json",
      }),
    )

    expect(response.status).toBe(400)
    expect(createContact).not.toHaveBeenCalled()
  })
})
