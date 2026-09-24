import { describe, expect, it } from "vitest"
import { daysLeft, expiryStatus, milestoneOn } from "./expiry"

const TODAY = "2026-09-24"

describe("daysLeft", () => {
  it("counts whole days forward", () => {
    expect(daysLeft("2026-10-24", TODAY)).toBe(30)
  })

  it("is negative once expired", () => {
    expect(daysLeft("2026-09-17", TODAY)).toBe(-7)
  })

  it("carries across a leap February", () => {
    expect(daysLeft("2028-03-01", "2028-02-01")).toBe(29)
  })
})

describe("milestoneOn", () => {
  it.each([
    ["2026-12-23", "90"],
    ["2026-10-24", "30"],
    ["2026-10-01", "7"],
    ["2026-09-24", "0"],
  ])("expiry %s is milestone %s today", (expiresOn, milestone) => {
    expect(milestoneOn(expiresOn, TODAY)).toBe(milestone)
  })

  it.each(["2026-12-24", "2026-12-22", "2026-10-23", "2026-10-02", "2026-09-30", "2026-09-25"])(
    "expiry %s is not a milestone day",
    (expiresOn) => {
      expect(milestoneOn(expiresOn, TODAY)).toBeNull()
    },
  )

  it("repeats weekly once expired, counting the weeks", () => {
    expect(milestoneOn("2026-09-17", TODAY)).toBe("expired-1")
    expect(milestoneOn("2026-09-10", TODAY)).toBe("expired-2")
    expect(milestoneOn("2025-09-25", TODAY)).toBe("expired-52")
  })

  it("stays quiet between the weekly reminders", () => {
    for (const expiresOn of ["2026-09-23", "2026-09-18", "2026-09-16", "2026-09-11"]) {
      expect(milestoneOn(expiresOn, TODAY)).toBeNull()
    }
  })

  it("has nothing to say about a document that never expires", () => {
    expect(milestoneOn(null, TODAY)).toBeNull()
  })
})

describe("expiryStatus", () => {
  it("is expired the day after", () => {
    expect(expiryStatus("2026-09-23", TODAY)).toBe("expired")
  })

  it("is soon on the day itself, not expired", () => {
    expect(expiryStatus("2026-09-24", TODAY)).toBe("soon")
  })

  it("is soon at exactly thirty days", () => {
    expect(expiryStatus("2026-10-24", TODAY)).toBe("soon")
  })

  it("is ok from thirty-one days", () => {
    expect(expiryStatus("2026-10-25", TODAY)).toBe("ok")
  })

  it("is none without an expiry", () => {
    expect(expiryStatus(null, TODAY)).toBe("none")
  })
})
