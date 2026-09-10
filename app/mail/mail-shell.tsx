"use client"

import { useCallback, useState } from "react"
import Link from "next/link"
import {
  CloudSyncOutlined,
  HomeOutlined,
  InboxOutlined,
  PaperClipOutlined,
  ReloadOutlined,
} from "@ant-design/icons"
import {
  App,
  Badge,
  Button,
  Card,
  Empty,
  Flex,
  Input,
  Listy,
  Segmented,
  Select,
  Skeleton,
  Space,
  Tag,
  Typography,
} from "antd"
import { MAIL_CATEGORIES } from "@/lib/db/schema"
import { ConnectPanel } from "./connect-panel"
import { CATEGORY_COLORS, CATEGORY_LABELS, formatSentAt } from "./labels"
import { MessageDrawer } from "./message-drawer"
import type { MailAccount, MailListItem } from "./types"

type View = "smart" | "all" | "unread"

/**
 * The inbox.
 *
 * "Smart" is the default and sends no `importance` parameter at all, which
 * the API reads as High and Medium plus anything not yet classified. "All"
 * is `importance=all`. That asymmetry lives in the API rather than here, so
 * the Android client gets the same defaults without reimplementing them.
 */
export function MailShell({
  accounts,
  initialMessages,
}: {
  accounts: MailAccount[]
  initialMessages: MailListItem[]
}) {
  const { message: toast } = App.useApp()

  const [messages, setMessages] = useState(initialMessages)
  const [view, setView] = useState<View>("smart")
  const [category, setCategory] = useState<string | undefined>()
  const [search, setSearch] = useState("")
  const [loading, setLoading] = useState(false)
  const [syncing, setSyncing] = useState(false)
  const [openId, setOpenId] = useState<string | null>(null)
  const [nextCursor, setNextCursor] = useState<string | null>(null)

  /**
   * Fetches a page.
   *
   * Filters arrive as arguments rather than being read from state, because a
   * handler that calls this immediately after `setView` would otherwise send
   * the previous view — a state update is not visible until the next render.
   *
   * There is deliberately no effect re-running this on mount: the first page
   * was rendered on the server, and fetching it again would discard that.
   */
  const load = useCallback(
    async (overrides: { view?: View; category?: string; search?: string; cursor?: string } = {}) => {
      const nextView = overrides.view ?? view
      const nextCategory = "category" in overrides ? overrides.category : category
      const nextSearch = overrides.search ?? search

      const params = new URLSearchParams()
      if (nextView === "all") params.set("importance", "all")
      if (nextView === "unread") params.set("unread", "true")
      if (nextCategory) params.set("category", nextCategory)
      if (nextSearch.trim()) params.set("q", nextSearch.trim())
      if (overrides.cursor) params.set("cursor", overrides.cursor)

      setLoading(true)
      try {
        const response = await fetch(`/api/mail/messages?${params}`)
        if (!response.ok) throw new Error(String(response.status))

        const body = (await response.json()) as {
          messages: MailListItem[]
          nextCursor: string | null
        }

        // Appending only when paging; a filter change replaces the list.
        setMessages((current) => (overrides.cursor ? [...current, ...body.messages] : body.messages))
        setNextCursor(body.nextCursor)
      } catch {
        toast.error("Could not load messages.")
      } finally {
        setLoading(false)
      }
    },
    [view, category, search, toast],
  )

  function changeView(next: View) {
    setView(next)
    void load({ view: next })
  }

  function changeCategory(next: string | undefined) {
    setCategory(next)
    void load({ category: next })
  }

  function runSearch(next: string) {
    setSearch(next)
    void load({ search: next })
  }

  /**
   * Drains both endpoints, exactly as the Android worker will: sync until
   * there is nothing left to fetch, then classify until nothing is left
   * unclassified. The iteration cap stops a first-connect backfill of years
   * of mail from running forever in a browser tab.
   */
  async function syncNow() {
    setSyncing(true)
    const MAX_ROUNDS = 20

    try {
      let ingested = 0
      for (let round = 0; round < MAX_ROUNDS; round += 1) {
        const response = await fetch("/api/mail/sync", { method: "POST" })
        if (!response.ok) throw new Error("sync failed")

        const body = (await response.json()) as { done: boolean; ingested: number }
        ingested += body.ingested
        if (body.done) break
      }

      for (let round = 0; round < MAX_ROUNDS; round += 1) {
        const response = await fetch("/api/mail/classify", { method: "POST" })
        // A classification failure is not a sync failure: the mail is already
        // stored, and the next drain will sort it.
        if (!response.ok) break

        const body = (await response.json()) as { done: boolean }
        if (body.done) break
      }

      toast.success(ingested > 0 ? `${ingested} new messages.` : "Already up to date.")
      await load()
    } catch {
      toast.error("Sync failed. Nothing was lost — try again.")
    } finally {
      setSyncing(false)
    }
  }

  const markRead = useCallback((id: string, isRead: boolean) => {
    setMessages((current) =>
      current.map((message) => (message.id === id ? { ...message, isRead } : message)),
    )
  }, [])

  if (accounts.length === 0) {
    return (
      <Flex vertical gap={24} flex={1} style={{ padding: 24 }}>
        <Header />
        <Card>
          <Empty
            image={<InboxOutlined style={{ fontSize: 48 }} />}
            description="No mailbox connected yet. Connect Gmail and Atria will start sorting it."
          >
            <ConnectPanel accounts={accounts} onChanged={() => location.reload()} />
          </Empty>
        </Card>
      </Flex>
    )
  }

  return (
    <Flex vertical gap={20} flex={1} style={{ padding: 24 }}>
      <Header
        extra={
          <Button
            type="primary"
            icon={<CloudSyncOutlined />}
            loading={syncing}
            onClick={syncNow}
          >
            Sync now
          </Button>
        }
      />

      <Card size="small">
        <ConnectPanel accounts={accounts} onChanged={() => location.reload()} />
      </Card>

      <Flex align="center" gap={12} wrap>
        <Segmented<View>
          value={view}
          onChange={changeView}
          options={[
            { label: "Smart", value: "smart" },
            { label: "Unread", value: "unread" },
            { label: "Everything", value: "all" },
          ]}
        />
        <Select
          allowClear
          placeholder="Any category"
          value={category}
          onChange={changeCategory}
          style={{ width: 180 }}
          options={MAIL_CATEGORIES.map((value) => ({ value, label: CATEGORY_LABELS[value] }))}
        />
        <Input.Search
          allowClear
          placeholder="Search subject, sender, body"
          // Searching on submit rather than per keystroke: each search is a
          // full-text query, and the button makes the cost visible.
          onSearch={runSearch}
          style={{ maxWidth: 320 }}
        />
        <Button icon={<ReloadOutlined />} onClick={() => load()} loading={loading}>
          Refresh
        </Button>
      </Flex>

      {messages.length === 0 ? (
        <Card>
          {loading ? (
            <Skeleton active paragraph={{ rows: 6 }} />
          ) : (
            <Empty
              description={
                view === "smart"
                  ? "Nothing important right now. Try Everything to see the rest."
                  : "No messages match."
              }
            />
          )}
        </Card>
      ) : (
        // `Listy`, not `List` — List is deprecated in antd 6 and slated for
        // removal. Virtualised, so a mailbox of thousands still scrolls.
        <Listy<MailListItem>
          items={messages}
          rowKey="id"
          virtual
          height={560}
          itemRender={(item) => (
            <Flex
              align="flex-start"
              gap={12}
              onClick={() => setOpenId(item.id)}
              style={{ cursor: "pointer", padding: "12px 8px", width: "100%" }}
            >
              <Badge dot={!item.isRead} offset={[-2, 6]} />

              <Flex vertical flex={1} style={{ minWidth: 0 }}>
                <Space size={8} wrap>
                  <Typography.Text strong={!item.isRead}>
                    {item.fromName ?? item.fromEmail}
                  </Typography.Text>
                  {item.category && (
                    <Tag color={CATEGORY_COLORS[item.category]}>
                      {CATEGORY_LABELS[item.category]}
                    </Tag>
                  )}
                  {item.importance === "high" && <Tag color="red">High</Tag>}
                  {/* Unclassified is worth showing rather than hiding: it
                      explains why a message is in the smart view. */}
                  {item.importance === null && <Tag>Sorting…</Tag>}
                  {item.hasAttachments && <PaperClipOutlined />}
                </Space>

                <Typography.Text strong={!item.isRead} ellipsis>
                  {item.subject ?? "(no subject)"}
                </Typography.Text>
                <Typography.Text type="secondary" ellipsis>
                  {item.snippet}
                </Typography.Text>
              </Flex>

              <Typography.Text type="secondary">{formatSentAt(item.sentAt)}</Typography.Text>
            </Flex>
          )}
        />
      )}

      {nextCursor && (
        <Flex justify="center">
          <Button loading={loading} onClick={() => load({ cursor: nextCursor })}>
            Load more
          </Button>
        </Flex>
      )}

      <MessageDrawer messageId={openId} onClose={() => setOpenId(null)} onRead={markRead} />
    </Flex>
  )
}

function Header({ extra }: { extra?: React.ReactNode }) {
  return (
    <Flex align="center" justify="space-between" gap={16} wrap>
      <Typography.Title level={3} style={{ margin: 0 }}>
        Mail
      </Typography.Title>
      <Flex align="center" gap={12}>
        <Link href="/drive">
          <Button icon={<HomeOutlined />}>Drive</Button>
        </Link>
        {extra}
      </Flex>
    </Flex>
  )
}
