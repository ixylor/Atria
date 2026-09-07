"use client"

import { InboxOutlined } from "@ant-design/icons"
import { Typography, Upload, type UploadProps } from "antd"
import { useUploadQueue } from "@/app/_components/upload-queue-provider"
import { formatBytes } from "@/lib/format"
import { MAX_FILE_SIZE } from "@/lib/upload/rules"

/**
 * antd calls `beforeUpload` once per file with the whole batch as the second
 * argument. Enqueuing on every call would turn a ten-file drop into
 * fifty-five items, so the batch is claimed exactly once — on the call for
 * its first file.
 *
 * Exported so tests can drive this exact decision rather than a hand-copied
 * stand-in that could drift from what the component actually does.
 */
export function isFirstOfBatch(file: File, fileList: readonly File[]): boolean {
  return file === fileList[0]
}

/**
 * A dropzone and nothing else.
 *
 * Transport, progress, and error state live in the upload queue, which is
 * mounted above the page: a panel that owned them would go silent the moment
 * the user navigated away mid-upload.
 *
 * `beforeUpload` returning false is what stops antd from transporting the file
 * itself, and `fileList={[]}` suppresses its own list — the tray is the list.
 */
export function UploadPanel({ parentId = null }: { parentId?: string | null }) {
  const { enqueue } = useUploadQueue()

  const beforeUpload: UploadProps["beforeUpload"] = (_file, fileList) => {
    if (isFirstOfBatch(_file, fileList)) enqueue(fileList, parentId)
    return false
  }

  return (
    <Upload.Dragger
      multiple
      beforeUpload={beforeUpload}
      fileList={[]}
      // The tray is the upload list, so antd's own list stays empty and there
      // is no list state to keep in sync. Present only to satisfy the
      // controlled-fileList contract; it is a deliberate no-op.
      onChange={() => {}}
    >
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
  )
}
