"use client"

import { Table, Typography, type TableProps } from "antd"
import type { DriveEntry } from "@/lib/drive/list"
import { formatBytes } from "@/lib/format"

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
    render: (updatedAt: string) => new Date(updatedAt).toLocaleString(),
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
