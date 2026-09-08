"use client"

import { Flex, Typography } from "antd"
import { AlbumPhotoGrid, type AlbumPhoto } from "@/app/_components/album-photo-grid"

/**
 * The public face of a shared album.
 *
 * Deliberately spare: no navigation into the rest of the app, no owner name,
 * no sign-in prompt. Someone following this link was sent some photos, and
 * anything else on the page is an invitation to wander somewhere they have no
 * access to anyway.
 */
export function SharedAlbum({
  token,
  name,
  canDownload,
  photos,
}: {
  token: string
  name: string
  canDownload: boolean
  photos: AlbumPhoto[]
}) {
  return (
    <Flex vertical gap={20} flex={1} style={{ padding: 24, maxWidth: 1200, margin: "0 auto", width: "100%" }}>
      <Flex vertical gap={4}>
        <Typography.Title level={3} style={{ margin: 0 }}>
          {name}
        </Typography.Title>
        <Typography.Text type="secondary">
          {photos.length} photo{photos.length === 1 ? "" : "s"}
          {canDownload ? " · shared with you" : " · view only"}
        </Typography.Text>
      </Flex>

      <AlbumPhotoGrid
        photos={photos}
        previewUrl={(nodeId) => `/api/shared/${token}/photos/${nodeId}/preview`}
        chunkUrl={
          canDownload
            ? (nodeId, index) => `/api/shared/${token}/photos/${nodeId}/chunk/${index}`
            : undefined
        }
      />
    </Flex>
  )
}
