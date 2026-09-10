import { describe, expect, it } from "vitest"
import { decodeCursor, encodeCursor } from "./cursor"

const id = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
const encode = (raw: string) => Buffer.from(raw, "utf8").toString("base64url")

describe("message cursor", () => {
  it("round-trips", () => {
    const cursor = { sentAt: new Date("2026-09-10T12:34:56.789Z"), id }
    expect(decodeCursor(encodeCursor(cursor))).toEqual(cursor)
  })

  it("keeps millisecond precision", () => {
    // Truncating to the second would make the tie-break on id pointless and
    // silently drop messages that arrived within the same second.
    const cursor = { sentAt: new Date("2026-09-10T12:34:56.001Z"), id }
    expect(decodeCursor(encodeCursor(cursor))?.sentAt.toISOString()).toBe("2026-09-10T12:34:56.001Z")
  })

  it("is url-safe", () => {
    expect(encodeCursor({ sentAt: new Date(0), id })).not.toMatch(/[+/=]/)
  })

  it("rejects a non-uuid id", () => {
    expect(decodeCursor(encode("2026-01-01T00:00:00.000Z not-a-uuid"))).toBeNull()
  })

  it("rejects an unparseable date", () => {
    expect(decodeCursor(encode(`not-a-date ${id}`))).toBeNull()
  })

  it("rejects a cursor with no separator", () => {
    expect(decodeCursor(encode("garbage"))).toBeNull()
  })
})
