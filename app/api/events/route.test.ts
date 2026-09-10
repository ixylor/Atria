import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listEventOccurrences, createEvent, getEvent } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  listEventOccurrences: vi.fn(),
  createEvent: vi.fn(),
  getEvent: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/events/repository", () => ({
  listEventOccurrences,
  createEvent,
  getEvent,
  updateEvent: vi.fn(),
  softDeleteEvent: vi.fn(),
}))

const { GET, POST } = await import("./route")
const { DEFAULT_WINDOW_DAYS, MAX_WINDOW_DAYS, addDays } = await import("@/lib/events/window")

const TODAY = "2026-09-10"

const get = (query = "") => new Request(`http://localhost:3000/api/events${query}`)

const post = (body: unknown) =>
  new Request("http://localhost:3000/api/events", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  })

const stored = {
  id: "e1",
  title: "Dentist",
  notes: null,
  startsOn: "2026-09-12",
  startsAtMinutes: null,
  endsAtMinutes: null,
  allDay: true,
  repeatsYearly: false,
  location: null,
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listEventOccurrences.mockResolvedValue([])
  createEvent.mockResolvedValue("e1")
  getEvent.mockResolvedValue(stored)
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/events", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(get())).status).toBe(401)
    expect(listEventOccurrences).not.toHaveBeenCalled()
  })

  it("returns the occurrences in the window", async () => {
    listEventOccurrences.mockResolvedValue([
      { ...stored, date: "2026-09-12", repeatOccurrence: false },
    ])

    const response = await GET(get(`?from=${TODAY}&to=2026-09-30`))

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({
      from: TODAY,
      to: "2026-09-30",
      events: [{ ...stored, date: "2026-09-12", repeatOccurrence: false }],
    })
    expect(listEventOccurrences).toHaveBeenCalledWith("user-1", TODAY, "2026-09-30")
  })

  // Without parameters the endpoint is still useful: it is the month ahead,
  // which is what a calendar screen opens on.
  it("defaults to today through today plus the default window", async () => {
    await GET(get(`?today=${TODAY}`))

    expect(listEventOccurrences).toHaveBeenCalledWith(
      "user-1",
      TODAY,
      addDays(TODAY, DEFAULT_WINDOW_DAYS),
    )
  })

  it("accepts a window of a single day", async () => {
    await GET(get(`?from=${TODAY}&to=${TODAY}`))

    expect(listEventOccurrences).toHaveBeenCalledWith("user-1", TODAY, TODAY)
  })

  it("rejects a window that runs backwards", async () => {
    const response = await GET(get("?from=2026-09-30&to=2026-09-01"))

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "invalid-range" })
    expect(listEventOccurrences).not.toHaveBeenCalled()
  })

  it("rejects a date that is not a date", async () => {
    expect((await GET(get("?from=soon"))).status).toBe(400)
    expect(listEventOccurrences).not.toHaveBeenCalled()
  })

  it("rejects a window longer than the maximum", async () => {
    const to = addDays(TODAY, MAX_WINDOW_DAYS + 1)

    const response = await GET(get(`?from=${TODAY}&to=${to}`))

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "window-too-large" })
    expect(listEventOccurrences).not.toHaveBeenCalled()
  })

  it("accepts a window of exactly the maximum length", async () => {
    const to = addDays(TODAY, MAX_WINDOW_DAYS)

    expect((await GET(get(`?from=${TODAY}&to=${to}`))).status).toBe(200)
  })
})

describe("POST /api/events", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(post({ title: "Dentist", startsOn: TODAY }))).status).toBe(401)
    expect(createEvent).not.toHaveBeenCalled()
  })

  it("creates an all-day event", async () => {
    const response = await POST(post({ title: "Dentist", startsOn: "2026-09-12" }))

    expect(response.status).toBe(201)
    expect(await response.json()).toEqual({ event: stored })
    expect(createEvent).toHaveBeenCalledWith(
      "user-1",
      expect.objectContaining({
        title: "Dentist",
        startsOn: "2026-09-12",
        startsAtMinutes: null,
        allDay: true,
        repeatsYearly: false,
      }),
    )
  })

  it("creates a timed event", async () => {
    await POST(
      post({
        title: "Standup",
        startsOn: "2026-09-12",
        startsAtMinutes: 570,
        endsAtMinutes: 585,
      }),
    )

    expect(createEvent).toHaveBeenCalledWith(
      "user-1",
      expect.objectContaining({ startsAtMinutes: 570, endsAtMinutes: 585, allDay: false }),
    )
  })

  it("answers 400 on a body that is not JSON", async () => {
    const response = await POST(
      new Request("http://localhost:3000/api/events", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: "{not json",
      }),
    )

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "invalid-body" })
    expect(createEvent).not.toHaveBeenCalled()
  })

  it("rejects an event with no title", async () => {
    expect((await POST(post({ title: "   ", startsOn: TODAY }))).status).toBe(400)
    expect(createEvent).not.toHaveBeenCalled()
  })

  it("rejects a start date that is not a date", async () => {
    expect((await POST(post({ title: "Dentist", startsOn: "2026-02-30" }))).status).toBe(400)
    expect(createEvent).not.toHaveBeenCalled()
  })

  // Minutes past local midnight, so anything outside a day is a client bug
  // rather than a very late meeting.
  it("rejects a start time outside the day", async () => {
    expect(
      (await POST(post({ title: "Dentist", startsOn: TODAY, startsAtMinutes: 1440 }))).status,
    ).toBe(400)
  })

  it("rejects an end before the start", async () => {
    const response = await POST(
      post({ title: "Dentist", startsOn: TODAY, startsAtMinutes: 600, endsAtMinutes: 540 }),
    )

    expect(response.status).toBe(400)
    expect(createEvent).not.toHaveBeenCalled()
  })

  it("accepts an end equal to the start, which is a zero-length marker", async () => {
    expect(
      (await POST(post({ title: "Dentist", startsOn: TODAY, startsAtMinutes: 600, endsAtMinutes: 600 })))
        .status,
    ).toBe(201)
  })

  it("accepts an end at midnight, the far edge of the day", async () => {
    expect(
      (await POST(post({ title: "Dentist", startsOn: TODAY, startsAtMinutes: 600, endsAtMinutes: 1440 })))
        .status,
    ).toBe(201)
  })

  // An end with no start would render as a time nobody can read.
  it("rejects an end time with no start time", async () => {
    expect((await POST(post({ title: "Dentist", startsOn: TODAY, endsAtMinutes: 600 }))).status).toBe(
      400,
    )
  })

  it("rejects an all-day event that also has a start time", async () => {
    expect(
      (await POST(post({ title: "Dentist", startsOn: TODAY, allDay: true, startsAtMinutes: 600 })))
        .status,
    ).toBe(400)
  })

  it("rejects a timed event that has no start time", async () => {
    expect((await POST(post({ title: "Dentist", startsOn: TODAY, allDay: false }))).status).toBe(400)
  })

  it("keeps a yearly repeat", async () => {
    await POST(post({ title: "Birthday", startsOn: "1990-09-12", repeatsYearly: true }))

    expect(createEvent).toHaveBeenCalledWith(
      "user-1",
      expect.objectContaining({ repeatsYearly: true }),
    )
  })
})
