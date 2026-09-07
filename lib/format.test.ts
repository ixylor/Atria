import { describe, expect, it } from "vitest"
import { formatBytes, formatUtcStamp } from "./format"

describe("formatBytes", () => {
  it.each([
    [0, "0 B"],
    [1, "1 B"],
    [1023, "1023 B"],
    [1024, "1.0 KB"],
    [1536, "1.5 KB"],
    [4 * 1024 * 1024, "4.0 MB"],
    [1024 ** 3 * 2.5, "2.5 GB"],
  ])("formats %i as %s", (bytes, expected) => {
    expect(formatBytes(bytes)).toBe(expected)
  })
})

describe("formatUtcStamp", () => {
  it("renders an ISO instant without consulting locale or time zone", () => {
    expect(formatUtcStamp("2026-09-07T04:01:48.811Z")).toBe("2026-09-07 04:01 UTC")
  })

  it("is stable regardless of the process time zone, unlike toLocaleString", () => {
    const iso = "2026-09-07T23:30:00.000Z"
    const first = formatUtcStamp(iso)
    const previous = process.env.TZ
    process.env.TZ = "Asia/Kolkata"
    expect(formatUtcStamp(iso)).toBe(first)
    process.env.TZ = previous
  })
})
