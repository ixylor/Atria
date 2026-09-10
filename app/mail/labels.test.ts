import { afterEach, describe, expect, it, vi } from "vitest"
import { CATEGORY_COLORS, CATEGORY_LABELS, formatSentAt, formatSize } from "./labels"
import { MAIL_CATEGORIES } from "@/lib/db/schema"

afterEach(() => vi.useRealTimers())

describe("category labels", () => {
  it("covers every category in the enum", () => {
    // A category added to the schema without a label here would render as
    // undefined rather than failing anywhere visible.
    for (const category of MAIL_CATEGORIES) {
      expect(CATEGORY_LABELS[category]).toBeTruthy()
      expect(CATEGORY_COLORS[category]).toBeTruthy()
    }
  })

  it("renders the enum's underscore as human text", () => {
    expect(CATEGORY_LABELS.spam_ish).toBe("Spam-ish")
  })
})

describe("formatSentAt", () => {
  it("shows a time for today", () => {
    vi.setSystemTime(new Date("2026-09-10T18:00:00Z"))

    expect(formatSentAt("2026-09-10T09:30:00Z")).toMatch(/\d/)
    expect(formatSentAt("2026-09-10T09:30:00Z")).not.toMatch(/Sep/)
  })

  it("shows a weekday earlier this week", () => {
    vi.setSystemTime(new Date("2026-09-10T18:00:00Z"))

    expect(formatSentAt("2026-09-08T09:30:00Z")).toMatch(/^[A-Z][a-z]{2}$/)
  })

  it("shows a date for anything older", () => {
    vi.setSystemTime(new Date("2026-09-10T18:00:00Z"))

    expect(formatSentAt("2026-01-02T09:30:00Z")).toMatch(/Jan/)
  })
})

describe("formatSize", () => {
  it("keeps small attachments in bytes", () => {
    expect(formatSize(512)).toBe("512 B")
  })

  it("rounds kilobytes", () => {
    expect(formatSize(2048)).toBe("2 KB")
  })

  it("gives megabytes a decimal", () => {
    expect(formatSize(3_500_000)).toBe("3.3 MB")
  })
})
