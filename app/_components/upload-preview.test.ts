import { describe, expect, it } from "vitest"
import { PREVIEW_MAX_EDGE } from "@/lib/upload/rules"
import { fitWithin, previewKindFor } from "./upload-preview"

describe("previewKindFor", () => {
  it("recognises images and videos", () => {
    expect(previewKindFor("image/jpeg")).toBe("image")
    expect(previewKindFor("image/png")).toBe("image")
    expect(previewKindFor("video/mp4")).toBe("video")
  })

  /**
   * Null is a normal outcome, not a failure: it is the signal that this file
   * gets a placeholder tile with a download button.
   */
  it("returns null for anything that is not media", () => {
    expect(previewKindFor("application/pdf")).toBeNull()
    expect(previewKindFor("text/plain")).toBeNull()
    expect(previewKindFor(null)).toBeNull()
    expect(previewKindFor(undefined)).toBeNull()
    expect(previewKindFor("")).toBeNull()
  })

  // A browser cannot decode these, so promising a preview would produce a
  // broken tile instead of an honest placeholder.
  it("returns null for image formats a browser cannot decode", () => {
    expect(previewKindFor("image/heic")).toBeNull()
    expect(previewKindFor("image/heif")).toBeNull()
  })

  it("ignores parameters and case in the media type", () => {
    expect(previewKindFor("IMAGE/JPEG")).toBe("image")
    expect(previewKindFor("video/mp4; codecs=avc1")).toBe("video")
  })
})

describe("fitWithin", () => {
  it("scales the long edge down to the cap and keeps the aspect ratio", () => {
    expect(fitWithin(4000, 3000, 512)).toEqual({ width: 512, height: 384 })
    expect(fitWithin(3000, 4000, 512)).toEqual({ width: 384, height: 512 })
  })

  // Upscaling would spend bytes inventing detail that is not there.
  it("leaves an already-small image alone", () => {
    expect(fitWithin(120, 80, 512)).toEqual({ width: 120, height: 80 })
  })

  it("never rounds a dimension down to zero", () => {
    expect(fitWithin(10_000, 3, 512)).toEqual({ width: 512, height: 1 })
  })

  it("handles a square at the cap", () => {
    expect(fitWithin(PREVIEW_MAX_EDGE, PREVIEW_MAX_EDGE, PREVIEW_MAX_EDGE)).toEqual({
      width: PREVIEW_MAX_EDGE,
      height: PREVIEW_MAX_EDGE,
    })
  })
})
