import { describe, expect, it } from "vitest"
import { uploadErrorMessage } from "./messages"

describe("uploadErrorMessage", () => {
  it("explains a name collision in terms of what to do next", () => {
    expect(uploadErrorMessage("name-taken")).toContain("Rename")
  })

  it("falls back to a message that still names the code", () => {
    expect(uploadErrorMessage("weird-new-thing")).toContain("weird-new-thing")
  })
})
