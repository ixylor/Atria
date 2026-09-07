"use client"

import { useState } from "react"
import { DownloadOutlined } from "@ant-design/icons"
import { App, Button } from "antd"
import type { DriveEntry } from "@/lib/drive/list"
import {
  DownloadFailedError,
  downloadFile,
  LARGE_DOWNLOAD_WARN_BYTES,
  saveBlob,
} from "@/lib/download/browser-downloader"
import { formatBytes } from "@/lib/format"

const MESSAGES: Record<string, string> = {
  "hash-mismatch": "The reassembled file did not match its checksum. Nothing was saved.",
  "chunk-corrupt": "A stored chunk failed verification. Nothing was saved.",
  "storage-unavailable": "Telegram storage is not reachable right now.",
  "rate-limited": "Telegram is rate-limiting us. Try again in a moment.",
  "not-found": "That file is no longer available.",
}

/**
 * Downloading assembles the whole file in memory, so progress is reported as a
 * percentage of a known total rather than left as an indefinite spinner.
 */
export function DownloadButton({ entry }: { entry: DriveEntry }) {
  const { message, modal } = App.useApp()
  const [percent, setPercent] = useState<number | null>(null)
  const busy = percent !== null

  async function run() {
    setPercent(0)
    try {
      const blob = await downloadFile(entry, {
        onProgress: ({ downloadedBytes, totalBytes }) => {
          setPercent(totalBytes === 0 ? 100 : Math.round((downloadedBytes / totalBytes) * 100))
        },
      })
      saveBlob(blob, entry.name)
    } catch (cause) {
      const code = cause instanceof DownloadFailedError ? cause.code : "unknown"
      message.error(MESSAGES[code] ?? `Download failed (${code}).`)
    } finally {
      setPercent(null)
    }
  }

  function start() {
    // In-memory assembly means a large file is a real memory commitment, so it
    // is the user's call rather than a silent gamble on their tab surviving.
    if (entry.size > LARGE_DOWNLOAD_WARN_BYTES) {
      modal.confirm({
        title: `Download ${formatBytes(entry.size)}?`,
        content:
          "This file is assembled in memory before saving, so a download this large may be slow or fail on a low-memory device.",
        okText: "Download anyway",
        onOk: run,
      })
      return
    }
    void run()
  }

  return (
    <Button
      size="small"
      icon={<DownloadOutlined />}
      loading={busy}
      onClick={start}
      aria-label={`Download ${entry.name}`}
    >
      {busy ? `${percent}%` : "Download"}
    </Button>
  )
}
