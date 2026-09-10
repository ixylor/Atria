import { describe, expect, it } from "vitest"
import { upcomingOccasions, type OccasionSource } from "./occasions"

const base: OccasionSource = {
  contactId: "c1",
  displayName: "Asha",
  hasPhoto: false,
  birthday: null,
  birthdayHasYear: true,
  anniversary: null,
  anniversaryHasYear: true,
  customDates: [],
}

describe("upcomingOccasions", () => {
  it("is empty when nobody has a date", () => {
    expect(upcomingOccasions([base], "2026-09-10", 14)).toEqual([])
  })

  it("finds a birthday today, zero days away", () => {
    const [occasion] = upcomingOccasions(
      [{ ...base, birthday: "1990-09-10" }],
      "2026-09-10",
      14,
    )

    expect(occasion).toMatchObject({
      contactId: "c1",
      displayName: "Asha",
      kind: "birthday",
      date: "2026-09-10",
      daysAway: 0,
      turningAge: 36,
    })
  })

  it("finds a birthday later in the window", () => {
    const [occasion] = upcomingOccasions([{ ...base, birthday: "1990-09-15" }], "2026-09-10", 14)

    expect(occasion.daysAway).toBe(5)
  })

  it("excludes a birthday beyond the window", () => {
    expect(upcomingOccasions([{ ...base, birthday: "1990-09-30" }], "2026-09-10", 14)).toEqual([])
  })

  it("excludes a birthday that has already passed this year", () => {
    expect(upcomingOccasions([{ ...base, birthday: "1990-09-09" }], "2026-09-10", 14)).toEqual([])
  })

  // The wrap is the case a naive month/day comparison gets wrong.
  it("wraps December into January", () => {
    const [occasion] = upcomingOccasions([{ ...base, birthday: "1990-01-02" }], "2026-12-28", 14)

    expect(occasion).toMatchObject({ date: "2027-01-02", daysAway: 5, turningAge: 37 })
  })

  it("has no age when the year of birth is unknown", () => {
    const [occasion] = upcomingOccasions(
      [{ ...base, birthday: "2000-09-12", birthdayHasYear: false }],
      "2026-09-10",
      14,
    )

    expect(occasion).toMatchObject({ daysAway: 2, turningAge: null })
  })

  // 2027 is not a leap year, so the 29th is observed on the 28th.
  it("observes a 29 February birthday on the 28th in a common year", () => {
    const [occasion] = upcomingOccasions(
      [{ ...base, birthday: "1992-02-29" }],
      "2027-02-20",
      14,
    )

    expect(occasion).toMatchObject({ date: "2027-02-28", daysAway: 8 })
  })

  it("keeps a 29 February birthday on the 29th in a leap year", () => {
    const [occasion] = upcomingOccasions(
      [{ ...base, birthday: "1992-02-29" }],
      "2028-02-20",
      14,
    )

    expect(occasion).toMatchObject({ date: "2028-02-29", daysAway: 9 })
  })

  it("reports an anniversary as its own kind", () => {
    const [occasion] = upcomingOccasions(
      [{ ...base, anniversary: "2015-09-12" }],
      "2026-09-10",
      14,
    )

    expect(occasion).toMatchObject({ kind: "anniversary", daysAway: 2, turningAge: 11 })
  })

  it("reports a custom date with its own label", () => {
    const [occasion] = upcomingOccasions(
      [
        {
          ...base,
          customDates: [{ label: "Met", date: "2019-09-11", hasYear: true }],
        },
      ],
      "2026-09-10",
      14,
    )

    expect(occasion).toMatchObject({ kind: "custom", label: "Met", daysAway: 1 })
  })

  it("returns one occasion per date, so a birthday and an anniversary are both listed", () => {
    const occasions = upcomingOccasions(
      [{ ...base, birthday: "1990-09-12", anniversary: "2015-09-11" }],
      "2026-09-10",
      14,
    )

    expect(occasions.map((o) => o.kind)).toEqual(["anniversary", "birthday"])
  })

  it("sorts by how soon, then by name", () => {
    const occasions = upcomingOccasions(
      [
        { ...base, contactId: "c2", displayName: "Ravi", birthday: "1990-09-12" },
        { ...base, contactId: "c1", displayName: "Asha", birthday: "1990-09-12" },
        { ...base, contactId: "c3", displayName: "Bina", birthday: "1990-09-11" },
      ],
      "2026-09-10",
      14,
    )

    expect(occasions.map((o) => o.displayName)).toEqual(["Bina", "Asha", "Ravi"])
  })

  it("treats a zero-day window as today only", () => {
    expect(upcomingOccasions([{ ...base, birthday: "1990-09-11" }], "2026-09-10", 0)).toEqual([])
    expect(upcomingOccasions([{ ...base, birthday: "1990-09-10" }], "2026-09-10", 0)).toHaveLength(
      1,
    )
  })
})
