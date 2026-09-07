"use client"

import { useCallback, useEffect, useRef, useState } from "react"
import { useRouter } from "next/navigation"
import { Alert, Button, Card, Space, Typography } from "antd"
import { authClient } from "@/lib/auth/client"

const POLL_INTERVAL_MS = 2000

type Phase = "idle" | "waiting" | "expired" | "error"

export function TelegramLogin() {
  const router = useRouter()
  const [phase, setPhase] = useState<Phase>("idle")
  const [deepLink, setDeepLink] = useState<string | null>(null)
  const timer = useRef<ReturnType<typeof setInterval> | null>(null)

  const stopPolling = useCallback(() => {
    if (timer.current) {
      clearInterval(timer.current)
      timer.current = null
    }
  }, [])

  // Unmounting mid-login must not leave an interval polling forever.
  useEffect(() => stopPolling, [stopPolling])

  const begin = useCallback(async () => {
    setPhase("waiting")
    try {
      // The empty body matters: it makes the client send
      // `content-type: application/json`, which Better Auth requires on every
      // POST. Omitting it sends no content-type and the request 415s.
      const started = await authClient.$fetch<{ nonce: string; url: string }>("/telegram/start", {
        method: "POST",
        body: {},
      })
      const data = started.data
      if (!data) throw new Error("telegram/start returned no data")

      setDeepLink(data.url)
      window.open(data.url, "_blank", "noopener,noreferrer")

      timer.current = setInterval(async () => {
        const polled = await authClient.$fetch<{ status: "pending" | "ok" | "expired" }>(
          `/telegram/status?nonce=${encodeURIComponent(data.nonce)}`,
          { method: "GET" },
        )
        const status = polled.data?.status
        if (status === "ok") {
          stopPolling()
          router.replace("/drive")
        } else if (status === "expired") {
          stopPolling()
          setPhase("expired")
        }
      }, POLL_INTERVAL_MS)
    } catch {
      stopPolling()
      setPhase("error")
    }
  }, [router, stopPolling])

  return (
    <Card style={{ maxWidth: 420, width: "100%" }}>
      <Space orientation="vertical" size={16} style={{ display: "flex" }}>
        <Typography.Title level={3} style={{ marginBottom: 0 }}>
          Sign in to v-drive
        </Typography.Title>
        <Typography.Text type="secondary">
          We use Telegram to identify you. No password, no email.
        </Typography.Text>

        {phase === "expired" && <Alert type="warning" showIcon title="That link expired. Start again." />}
        {phase === "error" && <Alert type="error" showIcon title="Could not start sign-in. Try again." />}

        <Button type="primary" size="large" block loading={phase === "waiting"} onClick={begin}>
          {phase === "waiting" ? "Waiting for Telegram…" : "Continue with Telegram"}
        </Button>

        {phase === "waiting" && deepLink && (
          <Typography.Text type="secondary">
            Telegram should have opened. If it did not,{" "}
            <Typography.Link href={deepLink} target="_blank" rel="noopener noreferrer">
              open the bot manually
            </Typography.Link>{" "}
            and tap Start.
          </Typography.Text>
        )}
      </Space>
    </Card>
  )
}
