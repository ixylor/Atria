"use client"

import { CheckOutlined } from "@ant-design/icons"
import { Button, Empty, Flex, Listy, Tag, Typography } from "antd"

export type OnboardingChannel = {
  id: string
  chatId: string
  title: string | null
  selected: boolean
}

/**
 * A bot cannot enumerate the channels it belongs to; it only ever learns of one
 * by being added to it. So an empty list is the normal first state of this
 * screen, not a failure — it reads as the next instruction rather than as an
 * error, which is why this is `Empty` copy and not an `Alert`.
 */
export function ChannelList({
  channels,
  selectingId,
  onSelect,
}: {
  channels: OnboardingChannel[]
  selectingId: string | null
  onSelect: (channel: OnboardingChannel) => void
}) {
  if (channels.length === 0) {
    return <Empty description="No channels yet. Add the bot to your channel, then refresh." />
  }

  return (
    <Listy<OnboardingChannel>
      items={channels}
      rowKey="id"
      itemRender={(channel) => (
        <Flex align="center" justify="space-between" gap={12} wrap>
          <Flex vertical style={{ minWidth: 0 }}>
            <Typography.Text strong ellipsis>
              {/* Without a title the id is the only handle the user has to
                  recognise the channel by, so it becomes the name itself. */}
              {channel.title ?? channel.chatId}
            </Typography.Text>
            {channel.title && <Typography.Text type="secondary">{channel.chatId}</Typography.Text>}
          </Flex>
          <Flex align="center" gap={8}>
            {channel.selected && (
              <Tag color="success" icon={<CheckOutlined />}>
                In use
              </Tag>
            )}
            <Button
              type="primary"
              loading={selectingId === channel.id}
              // A second select in flight would race the first one to /drive.
              disabled={selectingId !== null && selectingId !== channel.id}
              onClick={() => onSelect(channel)}
            >
              Use this channel
            </Button>
          </Flex>
        </Flex>
      )}
    />
  )
}
