import { describe, expect, it } from "vitest"
import { decodeCursor, encodeCursor } from "./cursor"

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

describe("contact cursor", () => {
  it("round-trips", () => {
    const cursor = { displayName: "Asha Patel", id: ID }
    expect(decodeCursor(encodeCursor(cursor))).toEqual(cursor)
  })

  it("survives a name containing punctuation and non-ASCII", () => {
    const cursor = { displayName: "O'Brien — आशा", id: ID }
    expect(decodeCursor(encodeCursor(cursor))).toEqual(cursor)
  })

  it("is url-safe", () => {
    expect(encodeCursor({ displayName: "?&=/+", id: ID })).toMatch(/^[A-Za-z0-9_-]+$/)
  })

  it("rejects a cursor that is not base64 of the expected shape", () => {
    expect(decodeCursor("not-a-cursor")).toBeNull()
    expect(decodeCursor(Buffer.from("no separator", "utf8").toString("base64url"))).toBeNull()
  })

  // A forged cursor must not become a fragment of SQL or a lookup for another row.
  it("rejects a cursor whose id is not a uuid", () => {
    expect(decodeCursor(Buffer.from("Asha ' or 1=1--", "utf8").toString("base64url"))).toBeNull()
  })
})
