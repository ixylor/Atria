import { describe, expect, it } from "vitest"
import { staleSourceKeys } from "./sync"

describe("staleSourceKeys", () => {
  it("asks for everything when the server knows nothing", () => {
    const stale = staleSourceKeys(new Map(), [
      { sourceKey: "d1:a", sourceHash: "h1" },
      { sourceKey: "d1:b", sourceHash: "h2" },
    ])

    expect(stale).toEqual(["d1:a", "d1:b"])
  })

  // The whole point: a routine sync of a phone that has not changed moves
  // nothing.
  it("asks for nothing when every hash matches", () => {
    const known = new Map([
      ["d1:a", "h1"],
      ["d1:b", "h2"],
    ])

    expect(
      staleSourceKeys(known, [
        { sourceKey: "d1:a", sourceHash: "h1" },
        { sourceKey: "d1:b", sourceHash: "h2" },
      ]),
    ).toEqual([])
  })

  it("asks only for the ones that changed", () => {
    const known = new Map([
      ["d1:a", "h1"],
      ["d1:b", "h2"],
    ])

    expect(
      staleSourceKeys(known, [
        { sourceKey: "d1:a", sourceHash: "h1" },
        { sourceKey: "d1:b", sourceHash: "CHANGED" },
      ]),
    ).toEqual(["d1:b"])
  })

  // A row synced before hashes existed, or one written by an older client.
  it("asks for a contact the server holds with no hash at all", () => {
    const known = new Map<string, string | null>([["d1:a", null]])

    expect(staleSourceKeys(known, [{ sourceKey: "d1:a", sourceHash: "h1" }])).toEqual(["d1:a"])
  })

  it("does not ask twice for a key the phone sent twice", () => {
    expect(
      staleSourceKeys(new Map(), [
        { sourceKey: "d1:a", sourceHash: "h1" },
        { sourceKey: "d1:a", sourceHash: "h1" },
      ]),
    ).toEqual(["d1:a"])
  })

  it("ignores contacts the server knows that the phone did not mention", () => {
    const known = new Map([
      ["d1:a", "h1"],
      ["d1:gone", "h9"],
    ])

    expect(staleSourceKeys(known, [{ sourceKey: "d1:a", sourceHash: "h1" }])).toEqual([])
  })
})

describe("staleSourceKeys with deleted contacts", () => {
  // Removing a duplicate, or deleting a contact by hand, must survive the next
  // sync of a phone that still has it.
  it("never asks again for a key only a deleted contact carries", () => {
    expect(
      staleSourceKeys(new Map(), [{ sourceKey: "d1:a", sourceHash: "h1" }], new Set(["d1:a"])),
    ).toEqual([])
  })

  // A live row with the same key wins: that key was re-used after a delete.
  it("still compares a key that also has a live row", () => {
    expect(
      staleSourceKeys(
        new Map([["d1:a", "h1"]]),
        [{ sourceKey: "d1:a", sourceHash: "CHANGED" }],
        new Set(["d1:a"]),
      ),
    ).toEqual(["d1:a"])
  })
})
