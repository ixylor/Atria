import { describe, expect, it } from "vitest"
import {
  CHUNK_SIZE,
  MAX_FILE_SIZE,
  MAX_PREVIEW_BYTES,
  PREVIEW_MAX_EDGE,
  expectedChunkLength,
  nodeNameSchema,
  totalChunksFor,
} from "./rules"

describe("CHUNK_SIZE", () => {
  it("is exactly 4 MiB, the one size that fits Vercel's request cap and getFile's ceiling", () => {
    expect(CHUNK_SIZE).toBe(4194304)
  })
})

describe("totalChunksFor", () => {
  it("needs no chunks for an empty file", () => {
    expect(totalChunksFor(0)).toBe(0)
  })

  it("needs one chunk for anything up to the chunk size", () => {
    expect(totalChunksFor(1)).toBe(1)
    expect(totalChunksFor(CHUNK_SIZE)).toBe(1)
  })

  it("needs two chunks one byte past the boundary", () => {
    expect(totalChunksFor(CHUNK_SIZE + 1)).toBe(2)
  })

  it("refuses a file past the ceiling instead of minting an unusable session", () => {
    expect(() => totalChunksFor(MAX_FILE_SIZE + 1)).toThrow(/too large/i)
  })
})

describe("expectedChunkLength", () => {
  it("is a full chunk for every index but the last", () => {
    expect(expectedChunkLength(CHUNK_SIZE * 2 + 10, 0)).toBe(CHUNK_SIZE)
    expect(expectedChunkLength(CHUNK_SIZE * 2 + 10, 1)).toBe(CHUNK_SIZE)
  })

  it("is the remainder for the last index", () => {
    expect(expectedChunkLength(CHUNK_SIZE * 2 + 10, 2)).toBe(10)
  })

  it("is a full chunk when the size divides evenly", () => {
    expect(expectedChunkLength(CHUNK_SIZE * 2, 1)).toBe(CHUNK_SIZE)
  })

  it("rejects an index past the end", () => {
    expect(() => expectedChunkLength(10, 1)).toThrow(/out of range/i)
    expect(() => expectedChunkLength(10, -1)).toThrow(/out of range/i)
  })
})

describe("nodeNameSchema", () => {
  it("accepts an ordinary filename", () => {
    expect(nodeNameSchema.parse("Quarterly Report.pdf")).toBe("Quarterly Report.pdf")
  })

  it("trims surrounding whitespace", () => {
    expect(nodeNameSchema.parse("  report.pdf  ")).toBe("report.pdf")
  })

  it.each(["../../etc/passwd", "a/b.txt", "a\\b.txt", "bad\x00name", ".", "..", "", "   "])(
    "rejects %j, which could escape the node's parent or break the unique index",
    (name) => {
      expect(nodeNameSchema.safeParse(name).success).toBe(false)
    },
  )

  it("rejects a name longer than 255 characters", () => {
    expect(nodeNameSchema.safeParse("x".repeat(256)).success).toBe(false)
  })
})

describe("preview limits", () => {
  it("caps a preview at 100 KB", () => {
    expect(MAX_PREVIEW_BYTES).toBe(102_400)
  })

  it("caps a preview's long edge at 512 px", () => {
    expect(PREVIEW_MAX_EDGE).toBe(512)
  })

  // The whole point of a preview is that it is far cheaper than a chunk.
  it("keeps a preview far smaller than one chunk", () => {
    expect(MAX_PREVIEW_BYTES).toBeLessThan(CHUNK_SIZE / 10)
  })
})
