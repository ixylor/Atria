import { describe, expect, it } from "vitest"
import { decryptToken, encryptToken } from "./crypto"

describe("token encryption", () => {
  it("round-trips a token", () => {
    const token = "1//0gK3xample-refresh-token_with.punctuation"
    expect(decryptToken(encryptToken(token))).toBe(token)
  })

  it("produces a different ciphertext each time", () => {
    // A fresh iv per call. Without one, two accounts holding the same token
    // would be visibly identical in the table.
    expect(encryptToken("same")).not.toBe(encryptToken("same"))
  })

  it("round-trips an empty string", () => {
    expect(decryptToken(encryptToken(""))).toBe("")
  })

  it("round-trips non-ascii", () => {
    const token = "tökèn-é中文"
    expect(decryptToken(encryptToken(token))).toBe(token)
  })

  it("refuses a tampered ciphertext", () => {
    // The point of GCM over CBC: a flipped bit is detected rather than
    // decrypting to garbage that some later parser has to notice.
    const encrypted = encryptToken("secret")
    const [iv, tag, body] = encrypted.split(":")
    const flipped = Buffer.from(body, "base64")
    flipped[0] ^= 0xff

    expect(() => decryptToken(`${iv}:${tag}:${flipped.toString("base64")}`)).toThrow()
  })

  it("refuses a tampered auth tag", () => {
    const encrypted = encryptToken("secret")
    const [iv, , body] = encrypted.split(":")
    const forged = Buffer.alloc(16).toString("base64")

    expect(() => decryptToken(`${iv}:${forged}:${body}`)).toThrow()
  })

  it("rejects a malformed payload rather than reading undefined", () => {
    expect(() => decryptToken("not-encrypted")).toThrow(/malformed/i)
  })
})
