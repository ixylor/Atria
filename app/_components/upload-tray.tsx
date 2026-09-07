"use client"

import { useState } from "react"
import { CloseOutlined, DownOutlined, UpOutlined } from "@ant-design/icons"
import { Button, Card, Flex, Progress, Tooltip, Typography } from "antd"
import { formatBytes } from "@/lib/format"
import { uploadErrorMessage } from "@/lib/upload/messages"
import { useUploadQueue } from "./upload-queue-provider"
import { queueSummary, type UploadItem } from "./upload-queue-reducer"

function percentFor(item: UploadItem): number {
  if (item.status === "done" || item.status === "previewing") return 100
  if (item.size === 0) return 0
  return Math.round((item.uploadedBytes / item.size) * 100)
}

function Row({ item }: { item: UploadItem }) {
  const { cancel, retry } = useUploadQueue()
  const failed = item.status === "error"

  return (
    <Flex vertical gap={4}>
      <Flex align="center" justify="space-between" gap={8}>
        <Typography.Text ellipsis style={{ maxWidth: 180 }} title={item.name}>
          {item.name}
        </Typography.Text>
        {item.status === "uploading" || item.status === "queued" ? (
          <Button
            type="text"
            size="small"
            icon={<CloseOutlined />}
            onClick={() => cancel(item.id)}
            aria-label={`Cancel ${item.name}`}
          />
        ) : null}
        {failed ? (
          <Button type="link" size="small" onClick={() => retry(item.id)}>
            Retry
          </Button>
        ) : null}
      </Flex>

      {failed ? (
        <Typography.Text type="danger" style={{ fontSize: 12 }}>
          {uploadErrorMessage(item.errorCode ?? "unknown")}
        </Typography.Text>
      ) : (
        <Tooltip title={item.status === "previewing" ? "Storing preview" : undefined}>
          <Progress
            percent={percentFor(item)}
            size="small"
            status={item.status === "canceled" ? "exception" : undefined}
            format={() => (item.status === "queued" ? formatBytes(item.size) : `${percentFor(item)}%`)}
          />
        </Tooltip>
      )}
    </Flex>
  )
}

/**
 * The queue's only visible surface. Presentation only — it reads context and
 * calls context, so the transport can change without touching this file.
 *
 * Fixed to the viewport rather than placed in the page, because it outlives
 * any one page.
 */
export function UploadTray() {
  const { items, clearFinished } = useUploadQueue()
  const [collapsed, setCollapsed] = useState(false)

  if (items.length === 0) return null

  const { active, total, failed } = queueSummary({ items })
  const title = active > 0 ? `Uploading ${total - active + 1} of ${total}` : `${total} uploaded`

  return (
    <Card
      size="small"
      style={{ position: "fixed", right: 24, bottom: 24, width: 320, zIndex: 1000 }}
      title={
        <Flex align="center" justify="space-between">
          <Typography.Text strong>{title}</Typography.Text>
          <Flex gap={4}>
            <Button
              type="text"
              size="small"
              icon={collapsed ? <UpOutlined /> : <DownOutlined />}
              onClick={() => setCollapsed((value) => !value)}
              aria-label={collapsed ? "Expand uploads" : "Collapse uploads"}
            />
            {active === 0 ? (
              <Button
                type="text"
                size="small"
                icon={<CloseOutlined />}
                onClick={clearFinished}
                aria-label="Dismiss uploads"
              />
            ) : null}
          </Flex>
        </Flex>
      }
    >
      {collapsed ? (
        failed > 0 ? (
          <Typography.Text type="danger">{failed} failed</Typography.Text>
        ) : null
      ) : (
        <Flex vertical gap={12}>
          {items.map((item) => (
            <Row key={item.id} item={item} />
          ))}
        </Flex>
      )}
    </Card>
  )
}
