import { describe, expect, it } from "vitest"
import { downloadErrorMessage } from "./messages"

describe("downloadErrorMessage", () => {
  it("explains a checksum mismatch in terms of what happened", () => {
    expect(downloadErrorMessage("hash-mismatch")).toContain("checksum")
  })

  it("falls back to a message that still names the code", () => {
    expect(downloadErrorMessage("weird-new-thing")).toContain("weird-new-thing")
  })
})
