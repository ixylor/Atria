"use client"

import Link from "next/link"
import { ArrowLeftOutlined, PictureOutlined } from "@ant-design/icons"
import { Button, Empty, Flex, Typography } from "antd"

export type AlbumCard = {
  id: string
  name: string
  itemCount: number
  coverNodeId: string | null
  updatedAt: string
}

/**
 * The cover comes from the album-scoped preview route rather than the
 * owner-scoped one, because this same card renders albums shared *with* the
 * viewer — who owns none of the nodes inside them.
 */
function Cover({ album }: { album: AlbumCard }) {
  if (album.coverNodeId === null) {
    return (
      <div className="flex aspect-square items-center justify-center rounded-lg bg-black/5 text-3xl opacity-40">
        <PictureOutlined />
      </div>
    )
  }

  return (
    // eslint-disable-next-line @next/next/no-img-element -- an authorized proxy response, not an optimisable public asset
    <img
      src={`/api/albums/${album.id}/photos/${album.coverNodeId}/preview`}
      alt=""
      loading="lazy"
      decoding="async"
      className="aspect-square w-full rounded-lg object-cover"
    />
  )
}

function AlbumGrid({ albums, emptyText }: { albums: AlbumCard[]; emptyText: string }) {
  if (albums.length === 0) return <Empty description={emptyText} />

  return (
    <div className="grid grid-cols-[repeat(auto-fill,minmax(160px,1fr))] gap-4">
      {albums.map((album) => (
        <Link key={album.id} href={`/albums/${album.id}`} className="group">
          <Cover album={album} />
          <Typography.Paragraph
            strong
            ellipsis
            style={{ marginTop: 8, marginBottom: 0 }}
            title={album.name}
          >
            {album.name}
          </Typography.Paragraph>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {album.itemCount} photo{album.itemCount === 1 ? "" : "s"}
          </Typography.Text>
        </Link>
      ))}
    </div>
  )
}

export function AlbumsShell({ mine, shared }: { mine: AlbumCard[]; shared: AlbumCard[] }) {
  return (
    <Flex vertical gap={24} flex={1} style={{ padding: 24 }}>
      <Flex align="center" justify="space-between" gap={16} wrap>
        <Typography.Title level={3} style={{ margin: 0 }}>
          Albums
        </Typography.Title>
        <Link href="/drive">
          <Button icon={<ArrowLeftOutlined />}>Back to drive</Button>
        </Link>
      </Flex>

      <AlbumGrid
        albums={mine}
        emptyText="No albums yet — select some photos in your drive to make one."
      />

      {/* Rendered only when there is something in it. An empty "Shared with
          you" heading would suggest a feature the viewer has not used rather
          than a section with no contents. */}
      {shared.length > 0 && (
        <>
          <Typography.Title level={4} style={{ marginBottom: 0 }}>
            Shared with you
          </Typography.Title>
          <AlbumGrid albums={shared} emptyText="" />
        </>
      )}
    </Flex>
  )
}
