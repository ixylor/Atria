import { describe, expect, it } from "vitest"
import { isUniqueViolation } from "./errors"

describe("isUniqueViolation", () => {
  it("recognises Postgres 23505 on the error itself", () => {
    expect(isUniqueViolation({ code: "23505" })).toBe(true)
  })

  // Drizzle wraps driver errors (DrizzleQueryError) and keeps the original as
  // `cause`, so the code may be one level down.
  it("recognises it on a wrapped cause", () => {
    expect(isUniqueViolation({ message: "Failed query", cause: { code: "23505" } })).toBe(true)
  })

  it("rejects anything else", () => {
    expect(isUniqueViolation({ code: "23503" })).toBe(false)
    expect(isUniqueViolation(new Error("boom"))).toBe(false)
    expect(isUniqueViolation(null)).toBe(false)
    expect(isUniqueViolation("23505")).toBe(false)
  })
})
