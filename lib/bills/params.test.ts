import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { DEFAULT_WITHIN_DAYS, MAX_WITHIN_DAYS, isFullDate, todayFrom, withinFrom } from "./params"

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] })
  vi.setSystemTime(new Date("2026-09-24T20:00:00Z"))
})

afterEach(() => vi.useRealTimers())

describe("isFullDate", () => {
  it("accepts a real calendar date only", () => {
    expect(isFullDate("2026-09-24")).toBe(true)
    expect(isFullDate("2028-02-29")).toBe(true)
    expect(isFullDate("2026-02-30")).toBe(false)
    expect(isFullDate("0000-01-01")).toBe(false)
    expect(isFullDate("--09-24")).toBe(false)
    expect(isFullDate("24/09/2026")).toBe(false)
  })
})

describe("todayFrom", () => {
  it("uses the phone's date when it is a real date", () => {
    expect(todayFrom("2026-09-25")).toBe("2026-09-25")
  })

  it("falls back to the server's UTC date for anything else", () => {
    expect(todayFrom(null)).toBe("2026-09-24")
    expect(todayFrom("")).toBe("2026-09-24")
    expect(todayFrom("2026-02-30")).toBe("2026-09-24")
    expect(todayFrom("--09-24")).toBe("2026-09-24")
  })
})

describe("withinFrom", () => {
  it("defaults when absent, blank, negative or not a whole number", () => {
    for (const raw of [null, "", "  ", "-1", "2.5", "abc"]) {
      expect(withinFrom(raw)).toBe(DEFAULT_WITHIN_DAYS)
    }
  })

  it("accepts zero, meaning overdue and today only", () => {
    expect(withinFrom("0")).toBe(0)
  })

  it("caps the window", () => {
    expect(withinFrom("7")).toBe(7)
    expect(withinFrom("999")).toBe(MAX_WITHIN_DAYS)
  })
})
