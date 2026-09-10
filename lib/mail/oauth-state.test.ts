import { describe, expect, it } from "vitest"
import { decodeState, encodeState } from "./oauth-state"

describe("oauth state", () => {
  it("round-trips a sync window", () => {
    expect(decodeState(encodeState(90))?.syncWindowDays).toBe(90)
  })

  it("round-trips all-mail as null", () => {
    // Null and 0 mean different things, and only one of them is valid.
    expect(decodeState(encodeState(null))?.syncWindowDays).toBeNull()
  })

  it("differs every time", () => {
    expect(encodeState(30)).not.toBe(encodeState(30))
  })

  it("rejects a tampered payload", () => {
    // The attack this exists to stop: choosing someone else's sync window, or
    // handing the callback a state it never issued.
    const [payload, signature] = encodeState(30).split(".")
    const forged = Buffer.from(JSON.stringify({ syncWindowDays: 99999, nonce: "x" })).toString("base64url")

    expect(decodeState(`${forged}.${signature}`)).toBeNull()
    expect(payload).not.toBe(forged)
  })

  it("rejects a truncated signature without throwing", () => {
    // timingSafeEqual throws on a length mismatch, so this must be checked
    // before the comparison rather than caught after it.
    const [payload] = encodeState(30).split(".")
    expect(decodeState(`${payload}.aaa`)).toBeNull()
  })

  it("rejects a state with no signature", () => {
    expect(decodeState("just-a-payload")).toBeNull()
  })

  it("rejects a missing state", () => {
    expect(decodeState(null)).toBeNull()
  })

  it("rejects a nonsensical window that was correctly signed", () => {
    expect(decodeState(encodeState(-5))).toBeNull()
  })
})
