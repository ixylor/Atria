import { describe, expect, it } from "vitest"
import { isShareToken, mintShareToken, SHARE_TOKEN_BYTES } from "./token"

describe("mintShareToken", () => {
  it("stays in the base64url alphabet so it survives a URL path unescaped", () => {
    for (let attempt = 0; attempt < 50; attempt++) {
      expect(mintShareToken()).toMatch(/^[A-Za-z0-9_-]+$/)
    }
  })

  it("carries the full entropy of its source bytes", () => {
    // base64url is 4 characters per 3 bytes, unpadded.
    const expected = Math.ceil((SHARE_TOKEN_BYTES * 4) / 3)

    expect(mintShareToken()).toHaveLength(expected)
  })

  it("is long enough that a link cannot be found by guessing", () => {
    expect(SHARE_TOKEN_BYTES * 8).toBeGreaterThanOrEqual(128)
  })

  it("never repeats", () => {
    const seen = new Set(Array.from({ length: 500 }, mintShareToken))

    expect(seen.size).toBe(500)
  })
})

describe("isShareToken", () => {
  it("accepts what the minter produces", () => {
    expect(isShareToken(mintShareToken())).toBe(true)
  })

  it.each([
    ["empty", ""],
    ["too short to be a real token", "abc"],
    ["padded base64", "AAAA===="],
    ["standard base64 punctuation", "AAAA+/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"],
    ["a path traversal attempt", "../../etc/passwd"],
    ["a token with a trailing slash", `${"a".repeat(43)}/`],
  ])("rejects %s", (_label, candidate) => {
    expect(isShareToken(candidate)).toBe(false)
  })

  it("rejects something longer than a token, so a prefix match cannot be forced", () => {
    expect(isShareToken("a".repeat(200))).toBe(false)
  })
})
