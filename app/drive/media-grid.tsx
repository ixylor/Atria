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
import { Checkbox, Empty, Typography } from "antd"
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
      <figcaption className="absolute inset-x-0 bottom-0 truncate bg-linear-to-t from-black/70 to-transparent px-2 py-1 text-xs text-white opacity-0 transition-opacity group-hover:opacity-100">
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

/**
 * Selection is a wrapper rather than a prop threaded through all three tile
 * kinds. The tiles keep knowing nothing about albums, and the overlay lands in
 * the same place whatever is underneath it.
 *
 * Folders are not selectable: an album holds photos, and a folder is a place
 * rather than a thing to put in one.
 */
function SelectableTile({
  entry,
  selected,
  onToggle,
}: {
  entry: DriveEntry
  selected: boolean
  onToggle: (id: string) => void
}) {
  if (entry.kind === "folder") return <Tile entry={entry} />

  return (
    <div
      role="checkbox"
      aria-checked={selected}
      aria-label={entry.name}
      tabIndex={0}
      onClick={() => onToggle(entry.id)}
      onKeyDown={(event) => {
        if (event.key === " " || event.key === "Enter") {
          event.preventDefault()
          onToggle(entry.id)
        }
      }}
      className={`relative cursor-pointer rounded-lg transition-shadow ${
        selected ? "shadow-[0_0_0_3px_var(--color-blue-500)]" : "hover:shadow-[0_0_0_2px_rgba(0,0,0,0.15)]"
      }`}
    >
      <div className="pointer-events-none">
        <Tile entry={entry} />
      </div>
      <span className="absolute left-2 top-2 rounded bg-white/90 p-0.5 leading-none shadow-sm">
        <Checkbox checked={selected} tabIndex={-1} />
      </span>
    </div>
  )
}

/**
 * [selection] absent means the grid is in its ordinary browsing mode, where a
 * tile is a thing to look at and download. Passing it turns every file tile
 * into a checkbox. One component rather than two so the layout, the lazy
 * loading and the placeholder rules cannot drift between the two modes.
 */
export function MediaGrid({
  entries,
  selection,
}: {
  entries: DriveEntry[]
  selection?: { selected: Set<string>; onToggle: (id: string) => void }
}) {
  if (entries.length === 0) {
    return <Empty description="Nothing here yet — drop a file above." />
  }

  return (
    <div className="grid grid-cols-[repeat(auto-fill,minmax(140px,1fr))] gap-3">
      {entries.map((entry) =>
        selection ? (
          <SelectableTile
            key={entry.id}
            entry={entry}
            selected={selection.selected.has(entry.id)}
            onToggle={selection.onToggle}
          />
        ) : (
          <Tile key={entry.id} entry={entry} />
        ),
      )}
    </div>
  )
}
