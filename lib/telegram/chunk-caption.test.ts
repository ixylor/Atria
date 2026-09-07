import { describe, expect, it } from "vitest"
import { CAPTION_MAX_LENGTH, chunkCaption } from "./chunk-caption"

const base = {
  nodeId: "11111111-2222-3333-4444-555555555555",
  index: 3,
  totalChunks: 12,
  name: "report.pdf",
  size: 48_000_000,
}

describe("chunkCaption", () => {
  it("stamps enough identity to rebuild the file offline", () => {
    const parsed = JSON.parse(chunkCaption(base))
    expect(parsed).toEqual({
      v: 1,
      node: base.nodeId,
      i: 3,
      n: 12,
      size: 48_000_000,
      name: "report.pdf",
    })
  })

  it("drops the name rather than exceeding Telegram's caption limit", () => {
    const caption = chunkCaption({ ...base, name: "x".repeat(2000) })
    expect(caption.length).toBeLessThanOrEqual(CAPTION_MAX_LENGTH)
    const parsed = JSON.parse(caption)
    expect(parsed.name).toBeUndefined()
    // The pointer back to Postgres survives; only the convenience field goes.
    expect(parsed.node).toBe(base.nodeId)
  })
})
