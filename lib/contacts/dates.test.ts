import { describe, expect, it } from "vitest"
import {
  PLACEHOLDER_YEAR,
  ageOn,
  formatPartialDate,
  isLeapYear,
  monthDay,
  observedMonthDay,
  parsePartialDate,
} from "./dates"

describe("isLeapYear", () => {
  it("follows the full rule, not just divisible-by-four", () => {
    expect(isLeapYear(2024)).toBe(true)
    expect(isLeapYear(2027)).toBe(false)
    expect(isLeapYear(1900)).toBe(false)
    expect(isLeapYear(2000)).toBe(true)
  })
})

describe("parsePartialDate", () => {
  it("reads a full date", () => {
    expect(parsePartialDate("1990-03-14")).toEqual({ date: "1990-03-14", hasYear: true })
  })

  // Android's Event.START_DATE uses this form for a date with no year.
  it("reads a yearless date into the placeholder year", () => {
    expect(parsePartialDate("--03-14")).toEqual({
      date: `${PLACEHOLDER_YEAR}-03-14`,
      hasYear: false,
    })
  })

  // The whole reason the placeholder is 2000 rather than 1900 or 2001.
  it("can represent a yearless 29 February", () => {
    expect(parsePartialDate("--02-29")).toEqual({
      date: `${PLACEHOLDER_YEAR}-02-29`,
      hasYear: false,
    })
  })

  it("rejects a day that does not exist in its month", () => {
    expect(parsePartialDate("2027-02-29")).toBeNull()
    expect(parsePartialDate("1990-04-31")).toBeNull()
    expect(parsePartialDate("1990-13-01")).toBeNull()
    expect(parsePartialDate("1990-00-10")).toBeNull()
  })

  it("rejects anything that is not one of the two forms", () => {
    expect(parsePartialDate("14/03/1990")).toBeNull()
    expect(parsePartialDate("1990-3-14")).toBeNull()
    expect(parsePartialDate("")).toBeNull()
  })
})

describe("formatPartialDate", () => {
  it("round-trips both forms", () => {
    for (const raw of ["1990-03-14", "--03-14", "--02-29"]) {
      expect(formatPartialDate(parsePartialDate(raw)!)).toBe(raw)
    }
  })
})

describe("monthDay", () => {
  // Reading the string rather than constructing a Date: new Date("2000-03-14")
  // is UTC midnight, which is 13 March in any negative-offset zone.
  it("does not shift across a timezone", () => {
    expect(monthDay({ date: "2000-03-14", hasYear: false })).toEqual({ month: 3, day: 14 })
    expect(monthDay({ date: "1990-01-01", hasYear: true })).toEqual({ month: 1, day: 1 })
  })
})

describe("observedMonthDay", () => {
  it("leaves an ordinary date alone", () => {
    expect(observedMonthDay({ date: "1990-03-14", hasYear: true }, 2027)).toEqual({
      month: 3,
      day: 14,
    })
  })

  it("keeps 29 February on the 29th in a leap year", () => {
    expect(observedMonthDay({ date: "1992-02-29", hasYear: true }, 2028)).toEqual({
      month: 2,
      day: 29,
    })
  })

  it("observes 29 February on the 28th in a common year", () => {
    expect(observedMonthDay({ date: "1992-02-29", hasYear: true }, 2027)).toEqual({
      month: 2,
      day: 28,
    })
  })
})

describe("ageOn", () => {
  it("counts the years", () => {
    expect(ageOn({ date: "1990-03-14", hasYear: true }, 2026)).toBe(36)
  })

  it("is null when the year of birth is unknown", () => {
    expect(ageOn({ date: "2000-03-14", hasYear: false }, 2026)).toBeNull()
  })
})
