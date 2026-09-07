import { describe, expect, it } from "vitest"
import { renderToStaticMarkup } from "react-dom/server"
import { FileTable } from "./file-table"

const entry = {
  id: "3841665a-88b8-4e6c-8ab7-4276cbd7a9c3",
  kind: "file" as const,
  name: "photo.jpg",
  mimeType: "image/jpeg",
  size: 105_715,
  sha256: "6c3bf1c53d35357e99ff1f0869edfd5a494c937e471708a979678ff2d50523c2",
  updatedAt: "2026-09-07T04:01:16.505Z",
  preview: null,
}

describe("FileTable server rendering", () => {
  /**
   * Regression test for a hydration mismatch: the Modified column used
   * `toLocaleString()`, so the server rendered its own locale ("9/7/2026,
   * 9:31:11 AM") and the browser the viewer's ("7/9/2026, 9:31:11 am").
   */
  it("renders the timestamp as a fixed UTC stamp, never a locale string", () => {
    const html = renderToStaticMarkup(<FileTable entries={[entry]} />)

    expect(html).toContain("2026-09-07 04:01 UTC")
    // Machine-readable instant is preserved on the element itself.
    expect(html.toLowerCase()).toContain('datetime="2026-09-07t04:01:16.505z"')
    // The server's own locale rendering of that instant must not appear.
    expect(html).not.toContain(new Date(entry.updatedAt).toLocaleString())
  })

  it("renders the metadata the drive listing supplies", () => {
    const html = renderToStaticMarkup(<FileTable entries={[entry]} />)

    expect(html).toContain("photo.jpg")
    expect(html).toContain("103.2 KB")
    expect(html).toContain("image/jpeg")
    expect(html).toContain("6c3bf1c53d35")
  })

  it("tells the user what to do when there is nothing stored yet", () => {
    const html = renderToStaticMarkup(<FileTable entries={[]} />)

    expect(html).toContain("No files yet")
  })
})

describe("FileTable download affordance", () => {
  it("offers a download action for a file", () => {
    const html = renderToStaticMarkup(<FileTable entries={[entry]} />)

    expect(html).toContain("Download")
  })

  // A folder has no bytes; offering the action would be a dead button.
  it("offers no download action for a folder", () => {
    const folder = { ...entry, id: "f1", kind: "folder" as const, name: "photos", size: 0, sha256: null, mimeType: null, preview: null }

    const html = renderToStaticMarkup(<FileTable entries={[folder]} />)

    expect(html).not.toContain("Download")
  })
})
