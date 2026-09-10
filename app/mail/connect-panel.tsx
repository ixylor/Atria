"use client"

import { useState } from "react"
import { DeleteOutlined, GoogleOutlined, WarningOutlined } from "@ant-design/icons"
import { Alert, App, Button, Flex, Popconfirm, Select, Tag, Typography } from "antd"
import type { MailAccount } from "./types"

const WINDOWS = [
  { value: "30", label: "Last 30 days" },
  { value: "90", label: "Last 90 days" },
  { value: "365", label: "Last year" },
  { value: "all", label: "All mail" },
]

/**
 * Connecting and disconnecting mailboxes.
 *
 * The sync window is chosen before leaving for Google rather than after
 * coming back, because it is carried through the consent screen in the signed
 * `state` — there is nowhere else to put it that survives the round trip.
 */
export function ConnectPanel({
  accounts,
  onChanged,
}: {
  accounts: MailAccount[]
  onChanged: () => void
}) {
  const { message } = App.useApp()
  const [syncWindow, setSyncWindow] = useState("90")
  const [busy, setBusy] = useState<string | null>(null)

  async function disconnect(id: string) {
    setBusy(id)
    try {
      const response = await fetch(`/api/mail/accounts/${id}`, { method: "DELETE" })
      if (!response.ok) throw new Error(String(response.status))

      // Messages are kept deliberately — see the DELETE handler.
      message.success("Mailbox disconnected. Its messages are still here.")
      onChanged()
    } catch {
      message.error("Could not disconnect that mailbox.")
    } finally {
      setBusy(null)
    }
  }

  return (
    <Flex vertical gap={12}>
      {accounts.map((account) => (
        <Flex key={account.id} align="center" justify="space-between" gap={12} wrap>
          <Flex align="center" gap={8} wrap>
            <GoogleOutlined />
            <Typography.Text strong>{account.email}</Typography.Text>
            {account.status === "reauth_required" && (
              <Tag icon={<WarningOutlined />} color="warning">
                Needs reconnecting
              </Tag>
            )}
            {!account.backfillDone && account.status === "active" && (
              <Tag color="processing">Initial sync in progress</Tag>
            )}
          </Flex>

          <Popconfirm
            title="Disconnect this mailbox?"
            description="Synced messages stay; new mail stops arriving."
            okText="Disconnect"
            onConfirm={() => disconnect(account.id)}
          >
            <Button danger size="small" icon={<DeleteOutlined />} loading={busy === account.id}>
              Disconnect
            </Button>
          </Popconfirm>
        </Flex>
      ))}

      {accounts.some((account) => account.status === "reauth_required") && (
        <Alert
          type="warning"
          showIcon
          title="A mailbox needs reconnecting"
          description="Google refused its saved token. Connect it again to resume syncing; nothing already synced is lost."
        />
      )}

      <Flex align="center" gap={8} wrap>
        <Select
          value={syncWindow}
          onChange={setSyncWindow}
          options={WINDOWS}
          style={{ width: 160 }}
          aria-label="How much history to sync"
        />
        {/* A plain link, not fetch: this leaves for Google's consent screen,
            and a redirect is what a browser should do with it. */}
        <Button
          type="primary"
          icon={<GoogleOutlined />}
          href={`/api/mail/connect/gmail?syncWindowDays=${syncWindow}`}
        >
          Connect Gmail
        </Button>
      </Flex>
    </Flex>
  )
}
