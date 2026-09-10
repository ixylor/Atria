import { describe, expect, it } from "vitest"
import { expandEvents, type StoredEvent } from "./expand"

const base: StoredEvent = {
  id: "e1",
  title: "Dentist",
  notes: null,
  startsOn: "2026-09-10",
  startsAtMinutes: null,
  endsAtMinutes: null,
  allDay: true,
  repeatsYearly: false,
  location: null,
  createdAt: new Date("2026-01-01T00:00:00.000Z"),
  updatedAt: new Date("2026-01-01T00:00:00.000Z"),
}

const on = (startsOn: string, rest: Partial<StoredEvent> = {}): StoredEvent => ({
  ...base,
  startsOn,
  ...rest,
})

const dates = (events: StoredEvent[], from: string, to: string) =>
  expandEvents(events, from, to).map((occurrence) => occurrence.date)

describe("expandEvents", () => {
  it("is empty when there is nothing to expand", () => {
    expect(expandEvents([], "2026-09-01", "2026-09-30")).toEqual([])
  })

  it("returns a one-off event that falls inside the window", () => {
    const [occurrence] = expandEvents([on("2026-09-10")], "2026-09-01", "2026-09-30")

    expect(occurrence).toMatchObject({
      id: "e1",
      title: "Dentist",
      date: "2026-09-10",
      repeatOccurrence: false,
    })
  })

  it("carries the stored row through untouched", () => {
    const stored = on("2026-09-10", { startsAtMinutes: 570, endsAtMinutes: 630, allDay: false })

    const [occurrence] = expandEvents([stored], "2026-09-10", "2026-09-10")

    expect(occurrence).toMatchObject(stored)
  })

  it("drops a one-off event before the window", () => {
    expect(dates([on("2026-08-31")], "2026-09-01", "2026-09-30")).toEqual([])
  })

  it("drops a one-off event after the window", () => {
    expect(dates([on("2026-10-01")], "2026-09-01", "2026-09-30")).toEqual([])
  })

  // Both edges are inclusive, so an event on the last day of the window is in
  // it — off-by-one here is a whole day of the calendar going missing.
  it("includes an event on either edge of the window", () => {
    expect(dates([on("2026-09-01"), on("2026-09-30")], "2026-09-01", "2026-09-30")).toEqual([
      "2026-09-01",
      "2026-09-30",
    ])
  })

  it("handles a single-day window where from equals to", () => {
    expect(dates([on("2026-09-10"), on("2026-09-11")], "2026-09-10", "2026-09-10")).toEqual([
      "2026-09-10",
    ])
  })

  describe("yearly repeats", () => {
    const yearly = (startsOn: string, rest: Partial<StoredEvent> = {}) =>
      on(startsOn, { repeatsYearly: true, ...rest })

    it("observes a repeat in a later year, on the same month and day", () => {
      const [occurrence] = expandEvents([yearly("1990-09-12")], "2026-09-01", "2026-09-30")

      expect(occurrence).toMatchObject({ date: "2026-09-12", repeatOccurrence: true })
    })

    it("marks the first occurrence as the event itself, not a repeat", () => {
      const [occurrence] = expandEvents([yearly("2026-09-12")], "2026-09-01", "2026-09-30")

      expect(occurrence).toMatchObject({ date: "2026-09-12", repeatOccurrence: false })
    })

    // The window is the question being asked; an anniversary set up for next
    // year is not yet an anniversary.
    it("never appears before its own start year", () => {
      expect(dates([yearly("2030-09-12")], "2026-09-01", "2026-09-30")).toEqual([])
    })

    it("appears in the start year itself when the window reaches it", () => {
      expect(dates([yearly("2026-09-12")], "2026-01-01", "2026-12-31")).toEqual(["2026-09-12"])
    })

    // A window that crosses new year must produce one occurrence per calendar
    // year it touches — the case a plain month/day comparison gets wrong.
    it("produces one occurrence per year a window spans", () => {
      expect(dates([yearly("1990-01-05")], "2025-12-20", "2027-02-01")).toEqual([
        "2026-01-05",
        "2027-01-05",
      ])
    })

    it("produces nothing when the repeat's day is outside every year in the window", () => {
      expect(dates([yearly("1990-07-04")], "2025-12-20", "2026-01-10")).toEqual([])
    })

    it("is on its own date in a leap year for a 29 February repeat", () => {
      expect(dates([yearly("1992-02-29")], "2028-01-01", "2028-12-31")).toEqual(["2028-02-29"])
    })

    // The rule itself lives in lib/contacts/dates.ts; this only checks that it
    // is the rule being applied, rather than a second copy that could drift.
    it("is observed on 28 February in a common year", () => {
      expect(dates([yearly("1992-02-29")], "2026-01-01", "2026-12-31")).toEqual(["2026-02-28"])
    })

    it("catches the observed 28 February even when the window ends that day", () => {
      expect(dates([yearly("1992-02-29")], "2026-02-01", "2026-02-28")).toEqual(["2026-02-28"])
    })

    it("misses 29 February entirely in a common year window that starts on 1 March", () => {
      expect(dates([yearly("1992-02-29")], "2026-03-01", "2026-12-31")).toEqual([])
    })

    it("still counts the start year as its own occurrence when 29 February is observed early", () => {
      const [occurrence] = expandEvents([yearly("2026-02-28")], "2026-01-01", "2026-12-31")

      expect(occurrence.repeatOccurrence).toBe(false)
    })
  })

  describe("ordering", () => {
    it("sorts by date, all-day first, then start time, then title", () => {
      const events = [
        on("2026-09-11", { id: "later-day", title: "Later day" }),
        on("2026-09-10", { id: "noon", title: "Noon", startsAtMinutes: 720, allDay: false }),
        on("2026-09-10", { id: "morning", title: "Morning", startsAtMinutes: 540, allDay: false }),
        on("2026-09-10", { id: "all-day", title: "All day" }),
      ]

      expect(expandEvents(events, "2026-09-01", "2026-09-30").map((o) => o.id)).toEqual([
        "all-day",
        "morning",
        "noon",
        "later-day",
      ])
    })

    it("breaks a full tie on title, so the order does not depend on the database", () => {
      const events = [on("2026-09-10", { id: "b", title: "Bank" }), on("2026-09-10", { id: "a", title: "Airport" })]

      expect(expandEvents(events, "2026-09-10", "2026-09-10").map((o) => o.id)).toEqual(["a", "b"])
    })
  })
})
