"use client"

import { Flex, Typography } from "antd"
import type { DriveEntry } from "@/lib/drive/list"
import { FileTable } from "./file-table"
import { SignOutButton } from "./sign-out-button"
import { UploadPanel } from "./upload-panel"

/**
 * antd ships no "use client" directives, so its components cannot be rendered
 * from a Server Component — React sees undefined element types. All antd usage
 * therefore lives in client components like this one, and the server component
 * only resolves the session and passes plain data down.
 */
export function DriveShell({ userName, entries }: { userName: string; entries: DriveEntry[] }) {
  return (
    <Flex vertical gap={24} flex={1} style={{ padding: 24 }}>
      <Flex align="center" justify="space-between">
        <Typography.Title level={3} style={{ margin: 0 }}>
          {userName}&rsquo;s drive
        </Typography.Title>
        <SignOutButton />
      </Flex>

      <UploadPanel />
      <FileTable entries={entries} />
    </Flex>
  )
}
