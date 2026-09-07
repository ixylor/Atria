"use client"

import { useState } from "react"
import { useRouter } from "next/navigation"
import { InboxOutlined } from "@ant-design/icons"
import { Alert, Typography, Upload, type UploadProps } from "antd"
import { formatBytes } from "@/lib/format"
import { UploadFailedError, uploadFile } from "@/lib/upload/browser-uploader"
import { MAX_FILE_SIZE } from "@/lib/upload/rules"

const MESSAGES: Record<string, string> = {
  "name-taken": "A file with that name is already here. Rename it and try again.",
  "storage-unavailable": "Telegram storage is not reachable. Check the storage channel setup.",
  "session-expired": "That upload timed out. Drop the file again to resume where it stopped.",
  "chunk-corrupt": "A chunk arrived corrupted. Try the upload again.",
}

/**
 * antd's Upload handles the picker, the drag target, and the per-file list;
 * `customRequest` replaces its single-POST transport with our chunked
 * protocol. Everything else here is error copy.
 */
export function UploadPanel({ parentId = null }: { parentId?: string | null }) {
  const router = useRouter()
  const [error, setError] = useState<string | null>(null)

  const customRequest: UploadProps["customRequest"] = ({ file, onProgress, onSuccess, onError }) => {
    setError(null)
    uploadFile(file as File, {
      parentId,
      onProgress: ({ uploadedBytes, totalBytes }) => {
        onProgress?.({ percent: totalBytes === 0 ? 100 : (uploadedBytes / totalBytes) * 100 })
      },
    })
      .then((result) => {
        onSuccess?.(result)
        // The listing is a server-component read, so only the server can
        // produce the new row.
        router.refresh()
      })
      .catch((cause: unknown) => {
        const code = cause instanceof UploadFailedError ? cause.code : "unknown"
        setError(MESSAGES[code] ?? `Upload failed (${code}).`)
        onError?.(cause instanceof Error ? cause : new Error(String(cause)))
      })
  }

  return (
    <>
      {error && (
        <Alert type="error" title={error} closable={{ onClose: () => setError(null) }} />
      )}
      <Upload.Dragger multiple customRequest={customRequest}>
        <p style={{ fontSize: 32, margin: 0 }}>
          <InboxOutlined />
        </p>
        <Typography.Paragraph style={{ marginBottom: 0 }}>
          Drop files here, or click to choose
        </Typography.Paragraph>
        <Typography.Text type="secondary">
          Up to {formatBytes(MAX_FILE_SIZE)} per file, stored as 4 MB chunks in Telegram
        </Typography.Text>
      </Upload.Dragger>
    </>
  )
}
