"use client"

import {
  FileOutlined,
  FilePdfOutlined,
  FileTextOutlined,
  FileZipOutlined,
  FolderFilled,
  PictureOutlined,
  PlayCircleFilled,
  SoundOutlined,
  VideoCameraOutlined,
} from "@ant-design/icons"
import { Empty, Typography } from "antd"
import type { DriveEntry } from "@/lib/drive/list"
import { formatBytes } from "@/lib/format"
import { DownloadButton } from "./download-button"
import { fileFamilyFor, tileKindFor, type FileFamily } from "./tile-kind"

const FAMILY_ICONS: Record<FileFamily, React.ReactNode> = {
  image: <PictureOutlined />,
  video: <VideoCameraOutlined />,
  audio: <SoundOutlined />,
  pdf: <FilePdfOutlined />,
  archive: <FileZipOutlined />,
  text: <FileTextOutlined />,
  other: <FileOutlined />,
}

function MediaTile({ entry }: { entry: DriveEntry }) {
  const isVideo = fileFamilyFor(entry.mimeType) === "video"

  return (
    <figure className="group relative m-0 aspect-square overflow-hidden rounded-lg bg-black/5">
      {/* eslint-disable-next-line @next/next/no-img-element -- a private, session-authorized proxy response, not an optimisable public asset */}
      <img
        src={`/api/files/${entry.id}/preview`}
        // The intrinsic size of the stored preview, so the browser reserves the
        // right box and the grid does not reflow as tiles arrive.
        width={entry.preview?.width}
        height={entry.preview?.height}
        // Load-bearing: a folder of 200 photos would otherwise issue 200
        // Telegram round-trips the moment this mounts.
        loading="lazy"
        decoding="async"
        alt={entry.name}
        className="h-full w-full object-cover"
      />
      {isVideo && (
        <span
          aria-label={`Play ${entry.name}`}
          className="absolute inset-0 flex items-center justify-center text-3xl text-white drop-shadow"
        >
          <PlayCircleFilled />
        </span>
      )}
      <figcaption className="absolute inset-x-0 bottom-0 truncate bg-gradient-to-t from-black/70 to-transparent px-2 py-1 text-xs text-white opacity-0 transition-opacity group-hover:opacity-100">
        {entry.name}
      </figcaption>
    </figure>
  )
}

/**
 * A file with no preview: shown rather than filtered out, and always
 * actionable. Filtering would mean a file you just uploaded is simply missing.
 */
function PlaceholderTile({ entry }: { entry: DriveEntry }) {
  return (
    <div className="flex aspect-square flex-col items-center justify-center gap-2 rounded-lg border border-black/10 p-3 text-center">
      <span className="text-3xl opacity-60">{FAMILY_ICONS[fileFamilyFor(entry.mimeType)]}</span>
      <Typography.Text ellipsis title={entry.name} style={{ maxWidth: "100%", fontSize: 12 }}>
        {entry.name}
      </Typography.Text>
      <Typography.Text type="secondary" style={{ fontSize: 11 }}>
        {formatBytes(entry.size)}
      </Typography.Text>
      <DownloadButton entry={entry} />
    </div>
  )
}

function FolderTile({ entry }: { entry: DriveEntry }) {
  return (
    <div className="flex aspect-square flex-col items-center justify-center gap-2 rounded-lg bg-black/5 p-3 text-center">
      <span className="text-4xl opacity-70">
        <FolderFilled />
      </span>
      <Typography.Text strong ellipsis title={entry.name} style={{ maxWidth: "100%", fontSize: 12 }}>
        {entry.name}
      </Typography.Text>
    </div>
  )
}

function Tile({ entry }: { entry: DriveEntry }) {
  switch (tileKindFor(entry)) {
    case "folder":
      return <FolderTile entry={entry} />
    case "media":
      return <MediaTile entry={entry} />
    case "placeholder":
      return <PlaceholderTile entry={entry} />
  }
}

export function MediaGrid({ entries }: { entries: DriveEntry[] }) {
  if (entries.length === 0) {
    return <Empty description="Nothing here yet — drop a file above." />
  }

  return (
    <div className="grid grid-cols-[repeat(auto-fill,minmax(140px,1fr))] gap-3">
      {entries.map((entry) => (
        <Tile key={entry.id} entry={entry} />
      ))}
    </div>
  )
}
