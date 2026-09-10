"use client"

import { useEffect, useState } from "react"
import { PaperClipOutlined } from "@ant-design/icons"
import { Alert, Button, Drawer, Flex, Skeleton, Space, Tag, Typography } from "antd"
import { CATEGORY_COLORS, CATEGORY_LABELS, formatSize } from "./labels"
import type { MailDetail } from "./types"

/**
 * One message, opened over the list.
 *
 * The HTML body is rendered in a sandboxed iframe rather than with
 * `dangerouslySetInnerHTML`. A message body is arbitrary markup from anyone
 * who can email you; injected into this document it would run scripts on
 * Atria's own origin and could read the session. `srcDoc` with an empty
 * `sandbox` gives it a null origin and no script execution at all, which also
 * stops tracking pixels and remote images loading by default.
 */
export function MessageDrawer({
  messageId,
  onClose,
  onRead,
}: {
  messageId: string | null
  onClose: () => void
  onRead: (id: string, isRead: boolean) => void
}) {
  return (
    <Drawer open={messageId !== null} onClose={onClose} size={720} title="Message">
      {/* Keyed on the id so opening a different message mounts a fresh body
          rather than resetting state inside an effect. */}
      {messageId && (
        <MessageBody key={messageId} messageId={messageId} onClose={onClose} onRead={onRead} />
      )}
    </Drawer>
  )
}

function MessageBody({
  messageId,
  onClose,
  onRead,
}: {
  messageId: string
  onClose: () => void
  onRead: (id: string, isRead: boolean) => void
}) {
  const [detail, setDetail] = useState<MailDetail | null>(null)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    let cancelled = false

    fetch(`/api/mail/messages/${messageId}`)
      .then((response) => (response.ok ? response.json() : Promise.reject(new Error())))
      .then((body: { message: MailDetail }) => {
        if (cancelled) return
        setDetail(body.message)

        // Opening a message is what marks it read, as in every mail client.
        if (!body.message.isRead) {
          void fetch(`/api/mail/messages/${messageId}`, {
            method: "PATCH",
            headers: { "content-type": "application/json" },
            body: JSON.stringify({ isRead: true }),
          }).then(() => onRead(messageId, true))
        }
      })
      .catch(() => {
        if (!cancelled) setFailed(true)
      })

    return () => {
      cancelled = true
    }
  }, [messageId, onRead])

  if (failed) return <Alert type="error" showIcon title="That message could not be loaded." />
  if (!detail) return <Skeleton active paragraph={{ rows: 8 }} />

  return (
    <Flex vertical gap={16}>
      <Flex vertical gap={4}>
        <Typography.Title level={4} style={{ margin: 0 }}>
          {detail.subject ?? "(no subject)"}
        </Typography.Title>
        <Typography.Text strong>{detail.fromName ?? detail.fromEmail}</Typography.Text>
        <Typography.Text type="secondary">{detail.fromEmail}</Typography.Text>
        <Typography.Text type="secondary">
          To: {detail.recipients.to.join(", ") || "(undisclosed)"}
        </Typography.Text>
        <Typography.Text type="secondary">
          {new Date(detail.sentAt).toLocaleString()}
        </Typography.Text>
      </Flex>

      <Space wrap>
        {detail.category && (
          <Tag color={CATEGORY_COLORS[detail.category]}>{CATEGORY_LABELS[detail.category]}</Tag>
        )}
        {detail.importance && <Tag>{detail.importance}</Tag>}
        <Button
          size="small"
          onClick={() => {
            void fetch(`/api/mail/messages/${detail.id}`, {
              method: "PATCH",
              headers: { "content-type": "application/json" },
              body: JSON.stringify({ isRead: false }),
            }).then(() => {
              onRead(detail.id, false)
              onClose()
            })
          }}
        >
          Mark unread
        </Button>
      </Space>

      {detail.attachments.length > 0 && (
        <Flex vertical gap={8}>
          <Typography.Text strong>Attachments</Typography.Text>
          {detail.attachments.map((attachment) => (
            <Button
              key={attachment.id}
              icon={<PaperClipOutlined />}
              style={{ justifyContent: "flex-start" }}
              // Fetched from Gmail on demand; nothing is stored here.
              href={`/api/mail/messages/${detail.id}/attachments/${attachment.id}`}
            >
              {attachment.filename} · {formatSize(attachment.size)}
            </Button>
          ))}
        </Flex>
      )}

      {detail.bodyHtml ? (
        <iframe
          // An empty sandbox: no scripts, no forms, no same-origin access.
          sandbox=""
          srcDoc={detail.bodyHtml}
          title="Message body"
          style={{ width: "100%", minHeight: 480, border: 0, background: "#fff", borderRadius: 8 }}
        />
      ) : (
        <Typography.Paragraph style={{ whiteSpace: "pre-wrap" }}>
          {detail.bodyText ?? "(no body)"}
        </Typography.Paragraph>
      )}
    </Flex>
  )
}
