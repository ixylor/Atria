"use client"

import { useState } from "react"
import Link from "next/link"
import { useRouter } from "next/navigation"
import {
  ArrowLeftOutlined,
  CopyOutlined,
  DeleteOutlined,
  LinkOutlined,
  SendOutlined,
} from "@ant-design/icons"
import { App, Button, Empty, Flex, Input, Popconfirm, Switch, Tag, Typography } from "antd"
import { AlbumPhotoGrid, type AlbumPhoto } from "@/app/_components/album-photo-grid"

export type ShareCard = {
  id: string
  kind: "public" | "telegram"
  token: string | null
  telegramUserId: string | null
  allowDownload: boolean
  revokedAt: string | null
  lastViewedAt: string | null
  createdAt: string
}

/** Built in the browser so the link always matches the host the owner is on. */
function shareUrl(token: string): string {
  return `${window.location.origin}/s/${token}`
}

export function AlbumDetail({
  albumId,
  name,
  isOwner,
  canDownload,
  photos,
  shares,
}: {
  albumId: string
  name: string
  isOwner: boolean
  canDownload: boolean
  photos: AlbumPhoto[]
  shares: ShareCard[]
}) {
  const router = useRouter()
  const { message } = App.useApp()
  const [telegramId, setTelegramId] = useState("")
  const [allowDownload, setAllowDownload] = useState(true)
  const [busy, setBusy] = useState(false)

  async function createShare(body: Record<string, unknown>) {
    setBusy(true)
    try {
      const response = await fetch(`/api/albums/${albumId}/shares`, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify(body),
      })
      if (!response.ok) {
        message.error("Could not create the share.")
        return
      }
      // The server owns the share list, so the page re-reads rather than
      // guessing what the new row looks like.
      router.refresh()
      message.success("Shared.")
    } catch {
      message.error("Could not reach the server.")
    } finally {
      setBusy(false)
    }
  }

  async function revoke(shareId: string) {
    setBusy(true)
    try {
      await fetch(`/api/shares/${shareId}`, { method: "DELETE" })
      router.refresh()
      message.success("Revoked.")
    } catch {
      message.error("Could not reach the server.")
    } finally {
      setBusy(false)
    }
  }

  async function copy(token: string) {
    try {
      await navigator.clipboard.writeText(shareUrl(token))
      message.success("Link copied.")
    } catch {
      // Clipboard access is refused in some contexts; showing the URL is
      // better than an error the user can do nothing about.
      message.info(shareUrl(token))
    }
  }

  return (
    <Flex vertical gap={24} flex={1} style={{ padding: 24 }}>
      <Flex align="center" justify="space-between" gap={16} wrap>
        <Typography.Title level={3} style={{ margin: 0 }}>
          {name}
        </Typography.Title>
        <Link href="/albums">
          <Button icon={<ArrowLeftOutlined />}>All albums</Button>
        </Link>
      </Flex>

      <AlbumPhotoGrid
        photos={photos}
        previewUrl={(nodeId) => `/api/albums/${albumId}/photos/${nodeId}/preview`}
        chunkUrl={
          canDownload
            ? (nodeId, index) => `/api/albums/${albumId}/photos/${nodeId}/chunk/${index}`
            : undefined
        }
      />

      {isOwner && (
        <Flex vertical gap={16}>
          <Typography.Title level={4} style={{ marginBottom: 0 }}>
            Sharing
          </Typography.Title>

          <Flex align="center" gap={12} wrap>
            <Typography.Text>Let viewers download originals</Typography.Text>
            <Switch checked={allowDownload} onChange={setAllowDownload} />
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              Applies to the next link or person you add.
            </Typography.Text>
          </Flex>

          <Flex gap={12} wrap>
            <Button
              icon={<LinkOutlined />}
              loading={busy}
              onClick={() => createShare({ kind: "public", allowDownload })}
            >
              Create public link
            </Button>

            <Input
              value={telegramId}
              onChange={(event) => setTelegramId(event.target.value)}
              placeholder="Telegram user id"
              inputMode="numeric"
              style={{ maxWidth: 220 }}
              onPressEnter={() => {
                if (/^\d+$/.test(telegramId)) {
                  void createShare({ kind: "telegram", telegramUserId: telegramId, allowDownload })
                  setTelegramId("")
                }
              }}
            />
            <Button
              icon={<SendOutlined />}
              loading={busy}
              disabled={!/^\d+$/.test(telegramId)}
              onClick={() => {
                void createShare({ kind: "telegram", telegramUserId: telegramId, allowDownload })
                setTelegramId("")
              }}
            >
              Share with this person
            </Button>
          </Flex>

          {shares.length === 0 ? (
            <Empty description="Not shared with anyone yet." />
          ) : (
            // Plain rows rather than antd's List, which is deprecated in v6.
            // Its replacement, Listy, is a virtualising list built for long
            // data sets; a handful of shares does not need one.
            <ul className="m-0 list-none rounded-lg border border-black/10 p-0">
              {shares.map((share) => (
                <li
                  key={share.id}
                  className="flex flex-wrap items-center justify-between gap-3 border-b border-black/10 px-4 py-3 last:border-b-0"
                >
                  <Flex align="center" gap={8} wrap>
                    <Tag color={share.kind === "public" ? "blue" : "green"}>
                      {share.kind === "public" ? "Public link" : `Telegram ${share.telegramUserId}`}
                    </Tag>
                    {share.revokedAt && <Tag>Revoked</Tag>}
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      {share.allowDownload ? "View and download" : "View only"}
                      {share.lastViewedAt && " · opened at least once"}
                    </Typography.Text>
                  </Flex>

                  {/* A revoked share keeps its row as a record, but offers
                      nothing to act on — its link is already dead. */}
                  {!share.revokedAt && (
                    <Flex align="center" gap={8}>
                      {share.token !== null && (
                        <Button
                          size="small"
                          icon={<CopyOutlined />}
                          onClick={() => copy(share.token as string)}
                        >
                          Copy link
                        </Button>
                      )}
                      <Popconfirm
                        title="Revoke this share?"
                        description="Anyone using it loses access immediately."
                        okText="Revoke"
                        onConfirm={() => revoke(share.id)}
                      >
                        <Button size="small" danger icon={<DeleteOutlined />}>
                          Revoke
                        </Button>
                      </Popconfirm>
                    </Flex>
                  )}
                </li>
              ))}
            </ul>
          )}
        </Flex>
      )}
    </Flex>
  )
}
