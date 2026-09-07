"use client"

import { useSyncExternalStore } from "react"
import { Table, Typography, type TableProps } from "antd"
import type { DriveEntry } from "@/lib/drive/list"
import { formatBytes, formatUtcStamp } from "@/lib/format"
import { DownloadButton } from "./download-button"

// Nothing to subscribe to — the two snapshots are the whole point, so the
// store never changes and the unsubscribe is a no-op.
const neverChanges = () => () => {}

/**
 * True once hydration has happened, false during SSR and the first client
 * render. `useSyncExternalStore` rather than an effect: React reads the
 * server snapshot for both of those renders, so there is no cascading
 * setState for the lint rule to object to.
 */
function useHydrated(): boolean {
  return useSyncExternalStore(
    neverChanges,
    () => true,
    () => false,
  )
}

/**
 * Shows a fixed UTC stamp until hydrated, then the viewer's own locale.
 *
 * Calling `toLocaleString()` unconditionally during render is a hydration
 * mismatch: the server formats in its locale and time zone, the browser in the
 * viewer's, and React sees two different strings for the same node.
 */
function Timestamp({ iso }: { iso: string }) {
  const hydrated = useHydrated()

  return (
    <time dateTime={iso}>{hydrated ? new Date(iso).toLocaleString() : formatUtcStamp(iso)}</time>
  )
}

const columns: TableProps<DriveEntry>["columns"] = [
  {
    title: "Name",
    dataIndex: "name",
    key: "name",
    render: (name: string, entry) => (
      <Typography.Text strong={entry.kind === "folder"}>{name}</Typography.Text>
    ),
  },
  {
    title: "Size",
    dataIndex: "size",
    key: "size",
    align: "right",
    render: (size: number, entry) => (entry.kind === "folder" ? "—" : formatBytes(size)),
  },
  {
    title: "Type",
    dataIndex: "mimeType",
    key: "mimeType",
    render: (mimeType: string | null) => mimeType ?? "—",
  },
  {
    title: "Modified",
    dataIndex: "updatedAt",
    key: "updatedAt",
    render: (updatedAt: string) => <Timestamp iso={updatedAt} />,
  },
  {
    title: "SHA-256",
    dataIndex: "sha256",
    key: "sha256",
    // The full digest is what is worth copying; the prefix is what fits.
    render: (sha256: string | null) =>
      sha256 ? (
        <Typography.Text code copyable={{ text: sha256 }}>
          {sha256.slice(0, 12)}
        </Typography.Text>
      ) : (
        "—"
      ),
  },
  {
    title: "",
    key: "actions",
    align: "right",
    // A folder has no bytes of its own, so it gets no action rather than a
    // button that cannot work.
    render: (_: unknown, entry) => (entry.kind === "file" ? <DownloadButton entry={entry} /> : null),
  },
]

export function FileTable({ entries }: { entries: DriveEntry[] }) {
  return (
    <Table<DriveEntry>
      rowKey="id"
      columns={columns}
      dataSource={entries}
      pagination={false}
      locale={{ emptyText: "No files yet — upload one above." }}
    />
  )
}
