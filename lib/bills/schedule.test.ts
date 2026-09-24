import { describe, expect, it } from "vitest"
import {
  OVERDUE_LOOKBACK,
  billState,
  daysBetween,
  daysInMonth,
  isOccurrence,
  lastIndexBefore,
  occurrenceAt,
  occurrences,
  type Schedule,
} from "./schedule"

const monthly = (firstDueOn: string): Schedule => ({ repeat: "monthly", firstDueOn })
const yearly = (firstDueOn: string): Schedule => ({ repeat: "yearly", firstDueOn })
const once = (firstDueOn: string): Schedule => ({ repeat: "once", firstDueOn })
const paid = (...dates: string[]) => new Set(dates)

describe("daysInMonth", () => {
  it("knows February in common and leap years", () => {
    expect(daysInMonth(2026, 2)).toBe(28)
    expect(daysInMonth(2028, 2)).toBe(29)
    expect(daysInMonth(2100, 2)).toBe(28)
    expect(daysInMonth(2026, 4)).toBe(30)
    expect(daysInMonth(2026, 12)).toBe(31)
  })
})

describe("daysBetween", () => {
  it("preserves four-digit years below 100 across the century boundary", () => {
    expect(daysBetween("0099-12-31", "0100-01-01")).toBe(1)
    expect(daysBetween("0004-02-28", "0004-03-01")).toBe(2)
  })
  it("counts calendar days across months and years, signed", () => {
    expect(daysBetween("2026-09-24", "2026-09-27")).toBe(3)
    expect(daysBetween("2026-09-24", "2026-09-24")).toBe(0)
    expect(daysBetween("2026-09-24", "2026-09-05")).toBe(-19)
    expect(daysBetween("2026-12-30", "2027-01-02")).toBe(3)
  })
})

describe("occurrenceAt", () => {
  it("stops before expanded years can break ISO date ordering", () => {
    expect(occurrenceAt(monthly("9999-12-31"), 1)).toBeNull()
    expect(occurrenceAt(yearly("9999-12-31"), 1)).toBeNull()
    expect(occurrenceAt(monthly("2026-01-31"), Number.MAX_SAFE_INTEGER)).toBeNull()
  })
  it("clamps the 31st to short months and returns to the 31st after", () => {
    const rent = monthly("2026-01-31")
    expect([0, 1, 2, 3].map((n) => occurrenceAt(rent, n))).toEqual([
      "2026-01-31",
      "2026-02-28",
      "2026-03-31",
      "2026-04-30",
    ])
  })

  it("uses 29 February in a leap year", () => {
    expect(occurrenceAt(monthly("2028-01-31"), 1)).toBe("2028-02-29")
  })

  it("rolls over the year end", () => {
    expect(occurrenceAt(monthly("2026-11-15"), 2)).toBe("2027-01-15")
  })

  it("observes a 29 February yearly bill on the 28th in common years", () => {
    const leap = yearly("2028-02-29")
    expect(occurrenceAt(leap, 1)).toBe("2029-02-28")
    expect(occurrenceAt(leap, 4)).toBe("2032-02-29")
  })

  it("has exactly one occurrence for a once bill", () => {
    expect(occurrenceAt(once("2026-10-01"), 0)).toBe("2026-10-01")
    expect(occurrenceAt(once("2026-10-01"), 1)).toBeNull()
  })

  it("has nothing before the first due date", () => {
    expect(occurrenceAt(monthly("2026-10-01"), -1)).toBeNull()
  })
})

describe("lastIndexBefore", () => {
  it("is -1 when nothing is due before the date", () => {
    expect(lastIndexBefore(monthly("2026-09-05"), "2026-09-05")).toBe(-1)
    expect(lastIndexBefore(monthly("2026-09-05"), "2026-01-01")).toBe(-1)
  })

  it("finds the last occurrence strictly before the date", () => {
    expect(lastIndexBefore(monthly("2026-01-31"), "2026-03-01")).toBe(1)
    expect(lastIndexBefore(monthly("2026-01-31"), "2026-03-31")).toBe(1)
    expect(lastIndexBefore(yearly("2028-02-29"), "2029-02-28")).toBe(0)
    expect(lastIndexBefore(once("2026-09-01"), "2026-09-24")).toBe(0)
  })
})

describe("occurrences", () => {
  it("terminates at the last supported calendar month", () => {
    expect(occurrences(monthly("9999-11-30"), "9999-12-01", "9999-12-31")).toEqual(["9999-12-30"])
    expect(occurrences(yearly("9999-12-31"), "9999-12-01", "9999-12-31")).toEqual(["9999-12-31"])
  })
  it("lists every due date in the window, clamped", () => {
    expect(occurrences(monthly("2026-01-31"), "2026-02-01", "2026-04-30")).toEqual([
      "2026-02-28",
      "2026-03-31",
      "2026-04-30",
    ])
  })

  it("never lists a date before the first due date", () => {
    expect(occurrences(monthly("2026-09-05"), "2026-01-01", "2026-10-31")).toEqual([
      "2026-09-05",
      "2026-10-05",
    ])
  })

  it("is inclusive at both ends", () => {
    expect(occurrences(monthly("2026-09-05"), "2026-09-05", "2026-10-05")).toEqual([
      "2026-09-05",
      "2026-10-05",
    ])
  })

  it("lists a once bill only inside the window", () => {
    expect(occurrences(once("2026-09-10"), "2026-09-01", "2026-09-30")).toEqual(["2026-09-10"])
    expect(occurrences(once("2026-09-10"), "2026-10-01", "2026-10-31")).toEqual([])
  })

  it("is empty for a backwards window", () => {
    expect(occurrences(monthly("2026-09-05"), "2026-10-01", "2026-09-01")).toEqual([])
  })
})

describe("isOccurrence", () => {
  it("accepts a clamped date and rejects its neighbours", () => {
    const rent = monthly("2026-01-31")
    expect(isOccurrence(rent, "2026-02-28")).toBe(true)
    expect(isOccurrence(rent, "2026-02-27")).toBe(false)
    expect(isOccurrence(rent, "2025-12-31")).toBe(false)
  })
})

describe("billState", () => {
  const TODAY = "2026-09-24"
  it("never marks a repeating bill done at the supported calendar boundary", () => {
    expect(billState(monthly("9999-12-31"), paid("9999-12-31"), "9999-12-31")).toEqual({
      status: "due", nextDueOn: null, daysAway: null,
    })
  })

  // The spec's own example: nothing is overdue on a bill added today.
  it("has nothing overdue before the first due date", () => {
    expect(billState(monthly("2026-10-05"), paid(), TODAY)).toEqual({
      status: "due",
      nextDueOn: "2026-10-05",
      daysAway: 11,
    })
  })

  it("is due, not overdue, on the day itself", () => {
    expect(billState(monthly("2026-08-24"), paid("2026-08-24"), TODAY)).toEqual({
      status: "due",
      nextDueOn: "2026-09-24",
      daysAway: 0,
    })
  })

  it("is overdue on the earliest unpaid past occurrence", () => {
    expect(billState(monthly("2026-08-05"), paid("2026-08-05"), TODAY)).toEqual({
      status: "overdue",
      nextDueOn: "2026-09-05",
      daysAway: -19,
    })
  })

  it("finds a gap between payments", () => {
    const state = billState(monthly("2026-01-05"), paid("2026-01-05", "2026-03-05"), "2026-04-10")
    expect(state).toEqual({ status: "overdue", nextDueOn: "2026-02-05", daysAway: -64 })
  })

  it("moves on to the next occurrence once the past is paid", () => {
    expect(billState(monthly("2026-08-05"), paid("2026-08-05", "2026-09-05"), TODAY)).toEqual({
      status: "due",
      nextDueOn: "2026-10-05",
      daysAway: 11,
    })
  })

  it("skips occurrences paid in advance", () => {
    const state = billState(
      monthly("2026-08-05"),
      paid("2026-08-05", "2026-09-05", "2026-10-05"),
      TODAY,
    )
    expect(state).toEqual({ status: "due", nextDueOn: "2026-11-05", daysAway: 42 })
  })

  // A bill abandoned for years is not a daily alarm about 2020.
  it(`looks back at most ${OVERDUE_LOOKBACK} occurrences`, () => {
    expect(billState(monthly("2020-01-05"), paid(), TODAY)).toEqual({
      status: "overdue",
      nextDueOn: "2025-10-05",
      daysAway: -354,
    })
  })

  it("ignores a payment for a date that is no longer an occurrence", () => {
    // The bill was edited from the 1st to the 5th after September was paid.
    expect(billState(monthly("2026-09-05"), paid("2026-09-01"), TODAY)).toMatchObject({
      status: "overdue",
      nextDueOn: "2026-09-05",
    })
  })

  it("is overdue on a yearly bill's missed year", () => {
    expect(billState(yearly("2025-03-01"), paid(), TODAY)).toMatchObject({
      status: "overdue",
      nextDueOn: "2025-03-01",
    })
  })

  it("handles a once bill in each state", () => {
    expect(billState(once("2026-10-01"), paid(), TODAY)).toEqual({
      status: "due",
      nextDueOn: "2026-10-01",
      daysAway: 7,
    })
    expect(billState(once("2026-09-20"), paid(), TODAY)).toEqual({
      status: "overdue",
      nextDueOn: "2026-09-20",
      daysAway: -4,
    })
    expect(billState(once("2026-09-20"), paid("2026-09-20"), TODAY)).toEqual({
      status: "done",
      nextDueOn: null,
      daysAway: null,
    })
    expect(billState(once("2026-10-01"), paid("2026-10-01"), TODAY).status).toBe("done")
  })
})
