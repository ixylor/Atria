"use client"

import { useCallback, useEffect, useRef, useState } from "react"
import { useRouter } from "next/navigation"
import { Alert, Button, Typography } from "antd"
import { authClient } from "@/lib/auth/client"
import { AtriaMark } from "@/app/_components/atria-logo"

const POLL_INTERVAL_MS = 2000

type Phase = "idle" | "waiting" | "expired" | "forbidden" | "error"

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
        const polled = await authClient.$fetch<{
          status: "pending" | "ok" | "expired" | "forbidden"
        }>(`/telegram/status?nonce=${encodeURIComponent(data.nonce)}`, { method: "GET" })
        const status = polled.data?.status
        if (status === "ok") {
          stopPolling()
          router.replace("/drive")
        } else if (status === "expired") {
          stopPolling()
          setPhase("expired")
        } else if (status === "forbidden") {
          // Atria serves one account. Anyone else reaching this is not a
          // failure to retry, so polling stops for good.
          stopPolling()
          setPhase("forbidden")
        }
      }, POLL_INTERVAL_MS)
    } catch {
      stopPolling()
      setPhase("error")
    }
  }, [router, stopPolling])

  return (
    // Not a card. A card would put a lid on the one screen whose whole subject
    // is a room that is open at the top.
    <div className="relative flex w-full max-w-[26rem] flex-col gap-8">
      <AtriaMark size={52} className="text-chalk" />

      <div className="flex flex-col gap-3">
        <h1 className="font-display text-5xl leading-[1.05] tracking-tight text-chalk">
          Everything you keep,
          <br />
          in one private room.
        </h1>
        <p className="max-w-[34ch] text-[0.95rem] leading-relaxed text-sage">
          Atria belongs to one person. Telegram says who you are — no password, no email — and
          your files stay in storage you own.
        </p>
      </div>

      {phase === "expired" && (
        <Alert type="warning" showIcon title="That link expired. Start again." />
      )}
      {phase === "forbidden" && (
        <Alert
          type="error"
          showIcon
          title="This Atria is private"
          description="It belongs to one Telegram account, and that is not the one you just used."
        />
      )}
      {phase === "error" && (
        <Alert type="error" showIcon title="Could not start sign-in. Try again." />
      )}

      <div className="flex flex-col gap-3">
        <Button
          type="primary"
          size="large"
          block
          loading={phase === "waiting"}
          disabled={phase === "forbidden"}
          onClick={begin}
          style={{ height: 52 }}
        >
          {phase === "waiting" ? "Waiting for Telegram…" : "Continue with Telegram"}
        </Button>

        {phase === "waiting" && deepLink && (
          <Typography.Text className="!text-sage">
            Telegram should have opened. If it did not,{" "}
            <Typography.Link href={deepLink} target="_blank" rel="noopener noreferrer">
              open the bot manually
            </Typography.Link>{" "}
            and tap Start.
          </Typography.Text>
        )}
      </div>
    </div>
  )
}
