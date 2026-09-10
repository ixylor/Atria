import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, getEvent, updateEvent, softDeleteEvent } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  getEvent: vi.fn(),
  updateEvent: vi.fn(),
  softDeleteEvent: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/events/repository", () => ({
  getEvent,
  updateEvent,
  softDeleteEvent,
  createEvent: vi.fn(),
  listEventOccurrences: vi.fn(),
}))

const { GET, PATCH, DELETE } = await import("./route")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const params = (id = ID) => ({ params: Promise.resolve({ id }) })

const stored = {
  id: ID,
  title: "Dentist",
  notes: null,
  startsOn: "2026-09-12",
  startsAtMinutes: null,
  endsAtMinutes: null,
  allDay: true,
  repeatsYearly: false,
  location: null,
}

function request(method = "GET", body?: unknown) {
  return new Request(`http://localhost:3000/api/events/${ID}`, {
    method,
    headers: { "content-type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  getEvent.mockResolvedValue(stored)
  updateEvent.mockResolvedValue(true)
  softDeleteEvent.mockResolvedValue(true)
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/events/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(request(), params())).status).toBe(401)
    expect(getEvent).not.toHaveBeenCalled()
  })

  it("returns the event", async () => {
    const response = await GET(request(), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ event: stored })
    expect(getEvent).toHaveBeenCalledWith("user-1", ID)
  })

  // An event belonging to someone else answers exactly as a missing one does,
  // so the API cannot be used to discover which ids exist.
  it("answers 404 for an event the caller does not own", async () => {
    getEvent.mockResolvedValue(null)

    const response = await GET(request(), params())

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
  })

  it("answers 404 for a malformed id without querying", async () => {
    const response = await GET(request(), params("not-a-uuid"))

    expect(response.status).toBe(404)
    expect(getEvent).not.toHaveBeenCalled()
  })
})

describe("PATCH /api/events/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    const response = await PATCH(
      request("PATCH", { title: "Dentist", startsOn: "2026-09-12" }),
      params(),
    )

    expect(response.status).toBe(401)
    expect(updateEvent).not.toHaveBeenCalled()
  })

  it("replaces the event wholesale", async () => {
    const response = await PATCH(
      request("PATCH", { title: "Dentist, moved", startsOn: "2026-09-13" }),
      params(),
    )

    expect(response.status).toBe(200)
    expect(updateEvent).toHaveBeenCalledWith(
      "user-1",
      ID,
      expect.objectContaining({ title: "Dentist, moved", startsOn: "2026-09-13" }),
    )
  })

  // Omitting a field clears it rather than leaving the stored value, which is
  // what an edit form that dropped the time actually means.
  it("clears the fields the body leaves out", async () => {
    await PATCH(request("PATCH", { title: "Dentist", startsOn: "2026-09-12" }), params())

    expect(updateEvent).toHaveBeenCalledWith(
      "user-1",
      ID,
      expect.objectContaining({ notes: null, location: null, startsAtMinutes: null }),
    )
  })

  it("answers 404 for an event the caller does not own", async () => {
    updateEvent.mockResolvedValue(false)

    const response = await PATCH(
      request("PATCH", { title: "Dentist", startsOn: "2026-09-12" }),
      params(),
    )

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
  })

  it("answers 404 for a malformed id without writing", async () => {
    const response = await PATCH(
      request("PATCH", { title: "Dentist", startsOn: "2026-09-12" }),
      params("not-a-uuid"),
    )

    expect(response.status).toBe(404)
    expect(updateEvent).not.toHaveBeenCalled()
  })

  it("answers 400 on a body that is not JSON", async () => {
    const response = await PATCH(
      new Request(`http://localhost:3000/api/events/${ID}`, {
        method: "PATCH",
        headers: { "content-type": "application/json" },
        body: "{not json",
      }),
      params(),
    )

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "invalid-body" })
    expect(updateEvent).not.toHaveBeenCalled()
  })

  it("answers 400 on an end before the start", async () => {
    const response = await PATCH(
      request("PATCH", {
        title: "Dentist",
        startsOn: "2026-09-12",
        startsAtMinutes: 600,
        endsAtMinutes: 540,
      }),
      params(),
    )

    expect(response.status).toBe(400)
    expect(updateEvent).not.toHaveBeenCalled()
  })
})

describe("DELETE /api/events/[id]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await DELETE(request("DELETE"), params())).status).toBe(401)
    expect(softDeleteEvent).not.toHaveBeenCalled()
  })

  it("soft-deletes the event", async () => {
    const response = await DELETE(request("DELETE"), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ deleted: true })
    expect(softDeleteEvent).toHaveBeenCalledWith("user-1", ID)
  })

  it("answers 404 for an event the caller does not own", async () => {
    softDeleteEvent.mockResolvedValue(false)

    const response = await DELETE(request("DELETE"), params())

    expect(response.status).toBe(404)
    expect(await response.json()).toEqual({ error: "not-found" })
  })

  it("answers 404 for a malformed id without writing", async () => {
    const response = await DELETE(request("DELETE"), params("not-a-uuid"))

    expect(response.status).toBe(404)
    expect(softDeleteEvent).not.toHaveBeenCalled()
  })
})
