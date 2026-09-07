import { describe, expect, it } from "vitest"
import type { DriveEntry } from "@/lib/drive/list"
import { fileFamilyFor, tileKindFor } from "./tile-kind"

function entry(overrides: Partial<DriveEntry> = {}): DriveEntry {
  return {
    id: "n1",
    kind: "file",
    name: "photo.jpg",
    mimeType: "image/jpeg",
    size: 1024,
    sha256: "a".repeat(64),
    updatedAt: "2026-09-07T04:01:16.505Z",
    preview: { width: 512, height: 384 },
    ...overrides,
  }
}

describe("tileKindFor", () => {
  it("renders a stored preview as a media tile", () => {
    expect(tileKindFor(entry())).toBe("media")
  })

  it("renders a folder as a folder tile even though it has no preview", () => {
    expect(tileKindFor(entry({ kind: "folder", preview: null }))).toBe("folder")
  })

  /**
   * The presence of a preview row is the only signal — not the MIME type. An
   * image whose preview failed to generate must get a placeholder, or the tile
   * requests bytes that do not exist.
   */
  it("renders an image with no preview as a placeholder, not a broken tile", () => {
    expect(tileKindFor(entry({ mimeType: "image/heic", preview: null }))).toBe("placeholder")
  })

  it("renders a non-media file as a placeholder", () => {
    expect(tileKindFor(entry({ mimeType: "application/pdf", preview: null }))).toBe("placeholder")
  })
})

describe("fileFamilyFor", () => {
  it("groups the types a placeholder tile needs an icon for", () => {
    expect(fileFamilyFor("image/png")).toBe("image")
    expect(fileFamilyFor("video/mp4")).toBe("video")
    expect(fileFamilyFor("audio/mpeg")).toBe("audio")
    expect(fileFamilyFor("application/pdf")).toBe("pdf")
    expect(fileFamilyFor("application/zip")).toBe("archive")
    expect(fileFamilyFor("text/plain")).toBe("text")
  })

  it("falls back to a generic family for an unknown or absent type", () => {
    expect(fileFamilyFor("application/x-whatever")).toBe("other")
    expect(fileFamilyFor(null)).toBe("other")
  })
})
