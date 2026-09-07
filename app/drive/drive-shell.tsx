"use client"

import { useState } from "react"
import { AppstoreOutlined, BarsOutlined } from "@ant-design/icons"
import { Flex, Segmented, Typography } from "antd"
import type { DriveEntry } from "@/lib/drive/list"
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

  return (
    <Flex vertical gap={24} flex={1} style={{ padding: 24 }}>
      <Flex align="center" justify="space-between" gap={16} wrap>
        <Typography.Title level={3} style={{ margin: 0 }}>
          {userName}&rsquo;s drive
        </Typography.Title>
        <Flex align="center" gap={12}>
          <Segmented<View>
            value={view}
            onChange={setView}
            options={[
              { label: "Grid", value: "grid", icon: <AppstoreOutlined /> },
              { label: "List", value: "list", icon: <BarsOutlined /> },
            ]}
          />
          <SignOutButton />
        </Flex>
      </Flex>

      <UploadPanel />
      {view === "grid" ? <MediaGrid entries={entries} /> : <FileTable entries={entries} />}
    </Flex>
  )
}
