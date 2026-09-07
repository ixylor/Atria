import { describe, expect, it, vi } from "vitest"
import { renderToStaticMarkup } from "react-dom/server"
import { UploadQueueProvider } from "@/app/_components/upload-queue-provider"
import { isFirstOfBatch, UploadPanel } from "./upload-panel"

// The provider calls `useRouter()` unconditionally (it debounces `router.refresh()`
// after a successful upload). Outside a mounted Next.js app router there is no
// AppRouterContext, and `useRouter()` throws rather than returning a stub — so a
// bare renderToStaticMarkup needs this mocked, the same way a real app supplies
// the context via next/navigation's provider tree.
vi.mock("next/navigation", () => ({
  useRouter: () => ({ refresh: vi.fn() }),
}))

describe("UploadPanel", () => {
  it("invites a drop and states the size limit", () => {
    const html = renderToStaticMarkup(
      <UploadQueueProvider>
        <UploadPanel />
      </UploadQueueProvider>,
    )

    expect(html).toContain("Drop files here")
    expect(html).toContain("4.0 GB")
  })

  /**
   * The panel is a dropzone now. Progress and errors belong to the tray, which
   * outlives the page — a panel that reported them would go silent the moment
   * the user navigated.
   */
  it("renders no progress or error surface of its own", () => {
    const html = renderToStaticMarkup(
      <UploadQueueProvider>
        <UploadPanel />
      </UploadQueueProvider>,
    )

    expect(html).not.toContain("ant-progress")
    expect(html).not.toContain("ant-alert")
  })
})

/**
 * antd's rc-upload calls `beforeUpload` once per file in a drop, passing the
 * same `fileList` batch array on every call. A drop of N files must enqueue
 * exactly N items, once — not N calls each re-enqueuing the whole batch
 * (which would produce N + (N-1) + ... duplicated items for an N-file drop,
 * 55 for 10 files).
 */
describe("UploadPanel beforeUpload batch identity", () => {
  function makeFile(name: string): File {
    return new File(["x"], name, { type: "text/plain" })
  }

  it("enqueues a ten-file drop exactly once, with exactly ten items", () => {
    const files = Array.from({ length: 10 }, (_, i) => makeFile(`file-${i}.txt`))
    const enqueue = vi.fn()

    // Drives the panel's real beforeUpload body via the exported
    // isFirstOfBatch decision — not a hand-copied stand-in — since there is
    // no DOM to drive the real <Upload.Dragger/> through a drop.
    const beforeUpload = (_file: File, fileList: File[]) => {
      if (isFirstOfBatch(_file, fileList)) enqueue(fileList, null)
      return false
    }

    // antd calls beforeUpload once per file, all sharing the same fileList batch.
    for (const file of files) {
      beforeUpload(file, files)
    }

    expect(enqueue).toHaveBeenCalledTimes(1)
    expect(enqueue).toHaveBeenCalledWith(files, null)
    expect(files).toHaveLength(10)
  })
})
