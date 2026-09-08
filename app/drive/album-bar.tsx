"use client"

import { useState } from "react"
import { useRouter } from "next/navigation"
import { CheckSquareOutlined, CloseOutlined, FolderAddOutlined } from "@ant-design/icons"
import { App, Button, Flex, Input, Modal, Typography } from "antd"

/**
 * The bar that turns a selection into an album.
 *
 * Selection state lives in `DriveShell` rather than here, because the grid
 * needs it too and lifting it is the only way both can agree on what is
 * selected. This component owns the *naming* step alone.
 */
export function AlbumBar({
  selected,
  onEnterSelection,
  onClearSelection,
  selecting,
}: {
  selected: string[]
  selecting: boolean
  onEnterSelection: () => void
  onClearSelection: () => void
}) {
  const router = useRouter()
  const { message } = App.useApp()
  const [naming, setNaming] = useState(false)
  const [name, setName] = useState("")
  const [saving, setSaving] = useState(false)

  if (!selecting) {
    return (
      <Button icon={<CheckSquareOutlined />} onClick={onEnterSelection}>
        Select photos
      </Button>
    )
  }

  async function create() {
    const trimmed = name.trim()
    if (trimmed.length === 0) return

    setSaving(true)
    try {
      const response = await fetch("/api/albums", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ name: trimmed, nodeIds: selected }),
      })

      if (response.status === 409) {
        message.error("You already have an album with that name.")
        return
      }
      if (!response.ok) {
        message.error("Could not create the album. Try again.")
        return
      }

      const { album } = (await response.json()) as { album: { id: string } }
      setNaming(false)
      setName("")
      onClearSelection()
      router.push(`/albums/${album.id}`)
    } catch {
      message.error("Could not reach the server.")
    } finally {
      setSaving(false)
    }
  }

  return (
    <>
      <Flex align="center" gap={12} wrap>
        <Typography.Text strong>
          {selected.length === 0
            ? "Pick the photos for your album"
            : `${selected.length} selected`}
        </Typography.Text>
        <Button
          type="primary"
          icon={<FolderAddOutlined />}
          disabled={selected.length === 0}
          onClick={() => setNaming(true)}
        >
          Create album
        </Button>
        <Button icon={<CloseOutlined />} onClick={onClearSelection}>
          Cancel
        </Button>
      </Flex>

      <Modal
        open={naming}
        title="Name this album"
        okText="Create"
        confirmLoading={saving}
        onOk={create}
        onCancel={() => setNaming(false)}
        // So the field is ready to type into the moment the dialog appears —
        // naming is the only thing this step asks for.
        afterOpenChange={(open) => open && setName(name)}
      >
        <Input
          autoFocus
          value={name}
          maxLength={120}
          placeholder="Goa, 2026"
          onChange={(event) => setName(event.target.value)}
          onPressEnter={create}
        />
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          {selected.length} photo{selected.length === 1 ? "" : "s"} will go in.
        </Typography.Text>
      </Modal>
    </>
  )
}
