"use client"

import { useState } from "react"
import { Button, Flex, Input, Typography } from "antd"

/**
 * The manual escape hatch. A user whose channel the bot has not announced yet —
 * or who added the bot before ever opening this page — can name it directly,
 * which is the only way out of that state given a bot cannot list its channels.
 *
 * `onSubmit` answers whether the channel was accepted, so the field clears on
 * success and keeps what the user typed on failure, ready to be corrected.
 */
export function ClaimChannelForm({
  busy,
  onSubmit,
}: {
  busy: boolean
  onSubmit: (chat: string) => Promise<boolean>
}) {
  const [chat, setChat] = useState("")
  const trimmed = chat.trim()

  async function submit() {
    if (!trimmed || busy) return
    if (await onSubmit(trimmed)) setChat("")
  }

  return (
    <Flex vertical gap={8}>
      <Typography.Text strong>Or name the channel yourself</Typography.Text>
      <Flex gap={8} wrap>
        <Input
          value={chat}
          onChange={(event) => setChat(event.target.value)}
          onPressEnter={submit}
          disabled={busy}
          placeholder="@my_channel or -1001234567890"
          aria-label="Channel username or id"
          style={{ flex: "1 1 220px" }}
        />
        <Button type="primary" loading={busy} disabled={!trimmed} onClick={submit}>
          Add channel
        </Button>
      </Flex>
      <Typography.Text type="secondary">
        Use the channel&rsquo;s @username, or its numeric id if it is private.
      </Typography.Text>
    </Flex>
  )
}
