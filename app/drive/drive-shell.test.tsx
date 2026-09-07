import { describe, expect, it, vi } from "vitest"
import { renderToStaticMarkup } from "react-dom/server"
import { App } from "antd"
import { UploadQueueProvider } from "@/app/_components/upload-queue-provider"
import type { DriveEntry } from "@/lib/drive/list"
import { DriveShell } from "./drive-shell"

// The provider calls `useRouter()` unconditionally (it debounces `router.refresh()`
// after a successful upload). Outside a mounted Next.js app router there is no
// AppRouterContext, and `useRouter()` throws rather than returning a stub — so a
// bare renderToStaticMarkup needs this mocked, the same way a real app supplies
// the context via next/navigation's provider tree.
vi.mock("next/navigation", () => ({
  useRouter: () => ({ refresh: vi.fn() }),
}))

const entry: DriveEntry = {
  id: "n1",
  kind: "file",
  name: "photo.jpg",
  mimeType: "image/jpeg",
  size: 105_715,
  sha256: "a".repeat(64),
  updatedAt: "2026-09-07T04:01:16.505Z",
  preview: { width: 512, height: 384 },
}

function render(entries: DriveEntry[] = [entry]) {
  return renderToStaticMarkup(
    <App>
      <UploadQueueProvider>
        <DriveShell userName="Ada" entries={entries} />
      </UploadQueueProvider>
    </App>,
  )
}

describe("DriveShell", () => {
  it("names whose drive this is", () => {
    expect(render()).toContain("Ada")
  })

  // The grid is the default view; the table is the detail view you switch to.
  it("shows the grid first", () => {
    const html = render()

    expect(html).toContain('src="/api/files/n1/preview"')
    // The table's SHA-256 column is the tell that the list view is rendering.
    expect(html).not.toContain("SHA-256")
  })

  it("offers a way to switch to the list view", () => {
    const html = render()

    expect(html).toContain("Grid")
    expect(html).toContain("List")
  })
})
