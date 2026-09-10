"use client"

import { useCallback, useState } from "react"
import Link from "next/link"
import { AppstoreOutlined, BarsOutlined, MailOutlined, PictureOutlined } from "@ant-design/icons"
import { Button, Flex, Segmented, Typography } from "antd"
import type { DriveEntry } from "@/lib/drive/list"
import { AlbumBar } from "./album-bar"
import { FileTable } from "./file-table"
import { MediaGrid } from "./media-grid"
import { SignOutButton } from "./sign-out-button"
import { UploadPanel } from "./upload-panel"

type View = "grid" | "list"

/**
 * antd ships no "use client" directives, so its components cannot be rendered
 * from a Server Component — React sees undefined element types. All antd usage
 * therefore lives in client components like this one, and the server component
 * only resolves the session and passes plain data down.
 *
 * The table survives as the list view rather than being replaced: it is the
 * only place SHA-256, exact MIME types, and sortable columns are visible.
 * The choice is local state — persisting it is a preferences feature.
 */
export function DriveShell({ userName, entries }: { userName: string; entries: DriveEntry[] }) {
  const [view, setView] = useState<View>("grid")
  // Null is "not selecting". A separate boolean plus a set would let the two
  // disagree, and every reader here wants them as one answer.
  const [selected, setSelected] = useState<Set<string> | null>(null)

  const toggle = useCallback((id: string) => {
    setSelected((current) => {
      const next = new Set(current ?? [])
      if (!next.delete(id)) next.add(id)
      return next
    })
  }, [])

  // Selecting only makes sense over tiles. Switching to the list view leaves
  // selection mode rather than stranding a selection the user cannot see.
  function changeView(next: View) {
    setView(next)
    if (next === "list") setSelected(null)
  }

  return (
    <Flex vertical gap={24} flex={1} style={{ padding: 24 }}>
      <Flex align="center" justify="space-between" gap={16} wrap>
        <Typography.Title level={3} style={{ margin: 0 }}>
          {userName}&rsquo;s drive
        </Typography.Title>
        <Flex align="center" gap={12}>
          <Segmented<View>
            value={view}
            onChange={changeView}
            options={[
              { label: "Grid", value: "grid", icon: <AppstoreOutlined /> },
              { label: "List", value: "list", icon: <BarsOutlined /> },
            ]}
          />
          <Link href="/albums">
            <Button icon={<PictureOutlined />}>Albums</Button>
          </Link>
          <Link href="/mail">
            <Button icon={<MailOutlined />}>Mail</Button>
          </Link>
          <SignOutButton />
        </Flex>
      </Flex>

      <UploadPanel />

      {view === "grid" && (
        <AlbumBar
          selecting={selected !== null}
          selected={[...(selected ?? [])]}
          onEnterSelection={() => setSelected(new Set())}
          onClearSelection={() => setSelected(null)}
        />
      )}

      {view === "grid" ? (
        <MediaGrid
          entries={entries}
          selection={selected === null ? undefined : { selected, onToggle: toggle }}
        />
      ) : (
        <FileTable entries={entries} />
      )}
    </Flex>
  )
}
