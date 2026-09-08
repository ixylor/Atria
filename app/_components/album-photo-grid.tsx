"use client"

import { useState } from "react"
import { DownloadOutlined } from "@ant-design/icons"
import { App, Button, Empty, Image, Typography } from "antd"
import { downloadFile, saveBlob } from "@/lib/download/browser-downloader"
import { formatBytes } from "@/lib/format"

export type AlbumPhoto = {
  id: string
  name: string
  size: number
  mimeType: string | null
  width: number | null
  height: number | null
}

/**
 * The photos of one album, with a lightbox and optional downloads.
 *
 * Shared by the owner's album page and the public share page, which differ
 * only in *where* the bytes come from — so the URLs arrive as functions rather
 * than being built from an id this component would have to know the meaning
 * of. That is also what keeps the two authorisation models from leaking in
 * here: this component has no idea whether the viewer is signed in.
 *
 * [chunkUrl] absent means downloads are not permitted, and the button is not
 * rendered at all. The server enforces the same rule; hiding it here is so the
 * viewer is not offered something that would 404.
 */
export function AlbumPhotoGrid({
  photos,
  previewUrl,
  chunkUrl,
}: {
  photos: AlbumPhoto[]
  previewUrl: (nodeId: string) => string
  chunkUrl?: (nodeId: string, index: number) => string
}) {
  const { message } = App.useApp()
  const [downloading, setDownloading] = useState<string | null>(null)

  if (photos.length === 0) {
    return <Empty description="This album is empty." />
  }

  async function download(photo: AlbumPhoto) {
    if (!chunkUrl) return

    setDownloading(photo.id)
    try {
      const blob = await downloadFile(
        { id: photo.id, name: photo.name, size: photo.size, sha256: null },
        { chunkUrl },
      )
      saveBlob(blob, photo.name)
    } catch {
      message.error(`Could not download ${photo.name}.`)
    } finally {
      setDownloading(null)
    }
  }

  return (
    <Image.PreviewGroup>
      <div className="grid grid-cols-[repeat(auto-fill,minmax(150px,1fr))] gap-3">
        {photos.map((photo) => (
          <figure key={photo.id} className="group relative m-0">
            <Image
              src={previewUrl(photo.id)}
              alt={photo.name}
              // The stored preview's intrinsic size, so the browser reserves
              // the right box and the grid does not reflow as tiles arrive.
              width={photo.width ?? undefined}
              height={photo.height ?? undefined}
              // Load-bearing: an album of 200 photos would otherwise issue 200
              // Telegram round-trips the moment this mounts.
              loading="lazy"
              rootClassName="aspect-square w-full overflow-hidden rounded-lg bg-black/5"
              className="h-full w-full object-cover"
            />

            <figcaption className="mt-1 flex items-center justify-between gap-2">
              <Typography.Text ellipsis title={photo.name} style={{ fontSize: 12 }}>
                {photo.name}
              </Typography.Text>
              {chunkUrl && (
                <Button
                  size="small"
                  type="text"
                  icon={<DownloadOutlined />}
                  loading={downloading === photo.id}
                  aria-label={`Download ${photo.name}`}
                  onClick={() => download(photo)}
                />
              )}
            </figcaption>
            <Typography.Text type="secondary" style={{ fontSize: 11 }}>
              {formatBytes(photo.size)}
            </Typography.Text>
          </figure>
        ))}
      </div>
    </Image.PreviewGroup>
  )
}
