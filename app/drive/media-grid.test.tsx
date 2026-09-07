import { describe, expect, it } from "vitest"
import { renderToStaticMarkup } from "react-dom/server"
import { App } from "antd"
import type { DriveEntry } from "@/lib/drive/list"
import { MediaGrid } from "./media-grid"

function entry(overrides: Partial<DriveEntry> = {}): DriveEntry {
  return {
    id: "n1",
    kind: "file",
    name: "photo.jpg",
    mimeType: "image/jpeg",
    size: 105_715,
    sha256: "a".repeat(64),
    updatedAt: "2026-09-07T04:01:16.505Z",
    preview: { width: 512, height: 384 },
    ...overrides,
  }
}

function render(entries: DriveEntry[]) {
  return renderToStaticMarkup(
    <App>
      <MediaGrid entries={entries} />
    </App>,
  )
}

describe("MediaGrid", () => {
  it("points a media tile at the preview endpoint", () => {
    const html = render([entry()])

    expect(html).toContain('src="/api/files/n1/preview"')
  })

  /**
   * Load-bearing, not cosmetic: a folder of 200 photos would otherwise issue
   * 200 Telegram round-trips the moment the grid mounts.
   */
  it("loads preview images lazily", () => {
    expect(render([entry()])).toContain('loading="lazy"')
  })

  it("reserves the preview's own box so the grid does not reflow as tiles load", () => {
    const html = render([entry()])

    expect(html).toContain('width="512"')
    expect(html).toContain('height="384"')
  })

  // Shown, never hidden, always actionable — the spec's answer for files that
  // cannot be previewed.
  it("gives a non-previewable file a named tile with a download action", () => {
    const html = render([entry({ id: "n2", name: "report.pdf", mimeType: "application/pdf", preview: null })])

    expect(html).toContain("report.pdf")
    expect(html).toContain("103.2 KB")
    expect(html).toContain("Download")
    expect(html).not.toContain("/api/files/n2/preview")
  })

  it("never offers a download action on a folder", () => {
    const html = render([entry({ id: "n3", kind: "folder", name: "trips", size: 0, mimeType: null, sha256: null, preview: null })])

    expect(html).toContain("trips")
    expect(html).not.toContain("Download")
  })

  it("marks a video tile as a video", () => {
    const html = render([entry({ id: "n4", name: "clip.mp4", mimeType: "video/mp4" })])

    expect(html).toContain("aria-label=\"Play clip.mp4\"")
  })

  it("tells the user what to do when a folder is empty", () => {
    expect(render([])).toContain("Nothing here yet")
  })
})
