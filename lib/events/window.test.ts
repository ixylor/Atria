import { describe, expect, it } from "vitest"
import { DEFAULT_WINDOW_DAYS, MAX_WINDOW_DAYS, addDays, resolveWindow, toUtcDays } from "./window"

describe("toUtcDays", () => {
  it("counts whole days between two dates", () => {
    expect(toUtcDays("2026-09-11") - toUtcDays("2026-09-10")).toBe(1)
  })

  it("counts across a month end", () => {
    expect(toUtcDays("2026-10-01") - toUtcDays("2026-09-30")).toBe(1)
  })

  it("counts across a leap day", () => {
    expect(toUtcDays("2028-03-01") - toUtcDays("2028-02-28")).toBe(2)
  })
})

describe("addDays", () => {
  it("moves forward inside a month", () => {
    expect(addDays("2026-09-10", 5)).toBe("2026-09-15")
  })

  it("moves across a year end", () => {
    expect(addDays("2026-12-30", 3)).toBe("2027-01-02")
  })

  it("moves backwards", () => {
    expect(addDays("2026-01-01", -1)).toBe("2025-12-31")
  })

  it("pads month and day, so the result is always yyyy-mm-dd", () => {
    expect(addDays("2026-01-05", 1)).toBe("2026-01-06")
  })
})

describe("resolveWindow", () => {
  it("defaults to today through today plus the default window", () => {
    expect(resolveWindow(null, null, "2026-09-10")).toEqual({
      ok: true,
      window: { from: "2026-09-10", to: addDays("2026-09-10", DEFAULT_WINDOW_DAYS) },
    })
  })

  it("defaults the end to a window after an explicit start", () => {
    expect(resolveWindow("2026-01-01", null, "2026-09-10")).toEqual({
      ok: true,
      window: { from: "2026-01-01", to: addDays("2026-01-01", DEFAULT_WINDOW_DAYS) },
    })
  })

  it("defaults the start to today when only the end is given", () => {
    expect(resolveWindow(null, "2026-09-20", "2026-09-10")).toEqual({
      ok: true,
      window: { from: "2026-09-10", to: "2026-09-20" },
    })
  })

  it("accepts both ends", () => {
    expect(resolveWindow("2026-09-01", "2026-09-30", "2026-09-10")).toEqual({
      ok: true,
      window: { from: "2026-09-01", to: "2026-09-30" },
    })
  })

  it("accepts a window of a single day", () => {
    expect(resolveWindow("2026-09-10", "2026-09-10", "2026-09-10")).toEqual({
      ok: true,
      window: { from: "2026-09-10", to: "2026-09-10" },
    })
  })

  it("rejects a window that runs backwards", () => {
    expect(resolveWindow("2026-09-30", "2026-09-01", "2026-09-10")).toEqual({
      ok: false,
      error: "invalid-range",
    })
  })

  it("rejects a date that is not a date", () => {
    expect(resolveWindow("last tuesday", null, "2026-09-10")).toEqual({
      ok: false,
      error: "invalid-range",
    })
  })

  // Postgres would take 2026-02-30, so it is caught here instead.
  it("rejects a day that does not exist", () => {
    expect(resolveWindow("2026-02-30", "2026-03-01", "2026-09-10")).toEqual({
      ok: false,
      error: "invalid-range",
    })
  })

  it("rejects a yearless date, which this endpoint has no meaning for", () => {
    expect(resolveWindow("--09-10", null, "2026-09-10")).toEqual({
      ok: false,
      error: "invalid-range",
    })
  })

  it("accepts a window of exactly the maximum length", () => {
    const to = addDays("2026-01-01", MAX_WINDOW_DAYS)

    expect(resolveWindow("2026-01-01", to, "2026-09-10")).toEqual({
      ok: true,
      window: { from: "2026-01-01", to },
    })
  })

  it("rejects a window one day past the maximum", () => {
    expect(resolveWindow("2026-01-01", addDays("2026-01-01", MAX_WINDOW_DAYS + 1), "2026-09-10")).toEqual(
      { ok: false, error: "window-too-large" },
    )
  })
})
