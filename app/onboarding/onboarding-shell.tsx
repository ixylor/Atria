"use client"

import { useCallback, useState } from "react"
import { useRouter } from "next/navigation"
import { ReloadOutlined } from "@ant-design/icons"
import { App, Button, Card, Divider, Flex, Space, Typography } from "antd"
import { ChannelList, type OnboardingChannel } from "./channel-list"
import { ClaimChannelForm } from "./claim-channel-form"
import { errorSlugFrom, onboardingErrorMessage, UNREACHABLE_MESSAGE } from "./messages"

const JSON_HEADERS = { "content-type": "application/json" }

/** A failing response may carry no body at all, and that must not throw here. */
async function readJson(response: Response): Promise<unknown> {
  try {
    return await response.json()
  } catch {
    return null
  }
}

/**
 * First-run screen: every user stores their files in a channel they own, so
 * nobody reaches the drive until one is chosen.
 *
 * The shape of this page is dictated by a Telegram limitation — a bot cannot
 * list the channels it belongs to, it only learns of one when it is added to
 * it. Hence the order: instructions first, then whatever the bot has heard
 * about, then a manual field for the channel it has not heard about yet.
 */
export function OnboardingShell({
  botUsername,
  initialChannels,
}: {
  botUsername: string
  initialChannels: OnboardingChannel[]
}) {
  const router = useRouter()
  const { message } = App.useApp()
  const [channels, setChannels] = useState(initialChannels)
  const [refreshing, setRefreshing] = useState(false)
  const [selectingId, setSelectingId] = useState<string | null>(null)
  const [claiming, setClaiming] = useState(false)

  // The env var may or may not carry the leading @, and the instruction has to
  // read the same either way: the user copies it straight into Telegram.
  const handle = botUsername.startsWith("@") ? botUsername : `@${botUsername}`

  const refresh = useCallback(async () => {
    setRefreshing(true)
    try {
      const response = await fetch("/api/onboarding/channels", { cache: "no-store" })
      if (!response.ok) {
        message.error(onboardingErrorMessage(errorSlugFrom(await readJson(response))))
        return
      }
      const body = (await readJson(response)) as { channels?: OnboardingChannel[] } | null
      setChannels(body?.channels ?? [])
    } catch {
      message.error(UNREACHABLE_MESSAGE)
    } finally {
      setRefreshing(false)
    }
  }, [message])

  const select = useCallback(
    async (channel: OnboardingChannel) => {
      setSelectingId(channel.id)
      try {
        const response = await fetch("/api/onboarding/select", {
          method: "POST",
          headers: JSON_HEADERS,
          body: JSON.stringify({ channelId: channel.id }),
        })
        if (!response.ok) {
          message.error(onboardingErrorMessage(errorSlugFrom(await readJson(response))))
          return
        }
        router.replace("/drive")
      } catch {
        message.error(UNREACHABLE_MESSAGE)
      } finally {
        setSelectingId(null)
      }
    },
    [message, router],
  )

  const claim = useCallback(
    async (chat: string) => {
      setClaiming(true)
      try {
        const response = await fetch("/api/onboarding/channels", {
          method: "POST",
          headers: JSON_HEADERS,
          body: JSON.stringify({ chat }),
        })
        const body = await readJson(response)
        if (!response.ok) {
          message.error(onboardingErrorMessage(errorSlugFrom(body)))
          return false
        }

        const { channel } = (body ?? {}) as { channel?: OnboardingChannel }
        if (!channel) {
          message.error(onboardingErrorMessage(undefined))
          return false
        }

        setChannels((current) => [...current.filter((c) => c.id !== channel.id), channel])
        // Naming a channel by hand is already an unambiguous choice, so it is
        // taken as one rather than asking the user to pick it again below.
        await select(channel)
        return true
      } catch {
        message.error(UNREACHABLE_MESSAGE)
        return false
      } finally {
        setClaiming(false)
      }
    },
    [message, select],
  )

  return (
    <Card style={{ maxWidth: 560, width: "100%" }}>
      <Space orientation="vertical" size={16} style={{ display: "flex" }}>
        <Typography.Title level={3} style={{ marginBottom: 0 }}>
          Welcome to Atria
        </Typography.Title>
        <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
          Atria is your private space — one deployment, one account, yours. Files and photos you
          keep here, and in time the people and notes that go with them.
        </Typography.Paragraph>
        <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
          First, pick where the bytes live. Atria stores them in a Telegram channel you own, so the
          storage stays yours too. Set one up and the bot will find it.
        </Typography.Paragraph>

        <ol className="m-0 flex list-decimal flex-col gap-2 pl-5">
          <li>Create a Telegram channel, or open one you already have.</li>
          <li>
            Add{" "}
            <Typography.Text code copyable>
              {handle}
            </Typography.Text>{" "}
            to it as an administrator, and let it post messages.
          </li>
          <li>Come back here and refresh.</li>
        </ol>

        <Flex align="center" justify="space-between" gap={12} wrap>
          <Typography.Text strong>Channels the bot can see</Typography.Text>
          <Button icon={<ReloadOutlined />} loading={refreshing} onClick={refresh}>
            Refresh
          </Button>
        </Flex>

        <ChannelList channels={channels} selectingId={selectingId} onSelect={select} />

        <Divider style={{ margin: 0 }} />

        <ClaimChannelForm busy={claiming || selectingId !== null} onSubmit={claim} />
      </Space>
    </Card>
  )
}
