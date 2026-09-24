import { describe, expect, it } from "vitest"
import {
  bodyError,
  cleanFileName,
  DEFAULT_EXPIRING_WITHIN,
  MAX_EXPIRING_WITHIN,
  todayFrom,
  toDocumentInput,
  vaultDocumentBody,
  withinDays,
} from "./rules"

const HOLDER = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

function parse(body: unknown) {
  return vaultDocumentBody.safeParse(body)
}

describe("vaultDocumentBody", () => {
  it("accepts a bare type and fills every other field with null", () => {
    const parsed = parse({ type: "passport" })

    expect(parsed.success).toBe(true)
    expect(toDocumentInput(parsed.data!)).toEqual({
      type: "passport",
      title: null,
      holderContactId: null,
      number: null,
      issuedOn: null,
      expiresOn: null,
      notes: null,
    })
  })

  it("keeps a full body, trimmed", () => {
    const parsed = parse({
      type: "pan",
      title: "  PAN  ",
      holderContactId: HOLDER,
      number: " ABCDE1234F ",
      issuedOn: "2019-03-14",
      expiresOn: "2039-03-13",
      notes: "Laminated copy in the drawer",
    })

    expect(toDocumentInput(parsed.data!)).toEqual({
      type: "pan",
      title: "PAN",
      holderContactId: HOLDER,
      number: "ABCDE1234F",
      issuedOn: "2019-03-14",
      expiresOn: "2039-03-13",
      notes: "Laminated copy in the drawer",
    })
  })

  // A form that submits an emptied box sends "", and "" is not a title.
  it("treats blank strings as absent", () => {
    const parsed = parse({ type: "aadhaar", title: "   ", number: "", expiresOn: "" })

    expect(toDocumentInput(parsed.data!)).toMatchObject({
      title: null,
      number: null,
      expiresOn: null,
    })
  })

  it("requires a title for Other", () => {
    const parsed = parse({ type: "other" })

    expect(parsed.success).toBe(false)
    expect(bodyError(parsed.error!)).toBe("title-required")
  })

  it("does not accept whitespace as the title for Other", () => {
    const parsed = parse({ type: "other", title: "   " })

    expect(bodyError(parsed.error!)).toBe("title-required")
  })

  it("accepts Other with a title", () => {
    expect(parse({ type: "other", title: "Gas connection" }).success).toBe(true)
  })

  it("refuses an expiry before the issue date", () => {
    const parsed = parse({ type: "passport", issuedOn: "2026-01-01", expiresOn: "2025-12-31" })

    expect(bodyError(parsed.error!)).toBe("expires-before-issued")
  })

  it.each([
    [{ type: "ration_card" }],
    [{ type: "passport", issuedOn: "2026-02-30" }],
    [{ type: "passport", expiresOn: "--03-14" }],
    [{ type: "passport", number: "9".repeat(101) }],
    [{ type: "passport", holderContactId: "not-a-uuid" }],
    [{ type: "other", title: "x".repeat(101) }],
    [null],
  ])("refuses %j as invalid-body", (body) => {
    const parsed = parse(body)

    expect(parsed.success).toBe(false)
    expect(bodyError(parsed.error!)).toBe("invalid-body")
  })
})

describe("todayFrom", () => {
  it("honours a real date", () => {
    expect(todayFrom("2026-09-24")).toBe("2026-09-24")
  })

  it("falls back to the server date for nonsense", () => {
    expect(todayFrom("2027-02-29")).toMatch(/^\d{4}-\d{2}-\d{2}$/)
    expect(todayFrom("2027-02-29")).not.toBe("2027-02-29")
    expect(todayFrom(null)).toMatch(/^\d{4}-\d{2}-\d{2}$/)
  })
})

describe("withinDays", () => {
  it("defaults when absent or blank", () => {
    expect(withinDays(null)).toBe(DEFAULT_EXPIRING_WITHIN)
    expect(withinDays("")).toBe(DEFAULT_EXPIRING_WITHIN)
  })

  it("keeps zero, which means expired or expiring today", () => {
    expect(withinDays("0")).toBe(0)
  })

  it("caps a huge window and ignores a negative one", () => {
    expect(withinDays("999999")).toBe(MAX_EXPIRING_WITHIN)
    expect(withinDays("-3")).toBe(DEFAULT_EXPIRING_WITHIN)
    expect(withinDays("1.5")).toBe(DEFAULT_EXPIRING_WITHIN)
  })
})

describe("cleanFileName", () => {
  it("keeps an ordinary name", () => {
    expect(cleanFileName("Passport front.jpg")).toBe("Passport front.jpg")
  })

  it("strips path separators and control characters", () => {
    expect(cleanFileName("../etc/pass\u0000wd")).toBe("..etcpasswd")
  })

  it("is null when nothing usable is left", () => {
    expect(cleanFileName(null)).toBeNull()
    expect(cleanFileName("  / ")).toBeNull()
  })

  it("caps the length", () => {
    expect(cleanFileName("a".repeat(400))).toHaveLength(255)
  })
})
