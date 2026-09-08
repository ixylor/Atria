/**
 * One-shot setup: point the Telegram bot's webhook at this deployment.
 *
 * Deliberately self-contained plain .mjs. It runs outside Next.js, so it gets
 * neither the "@/" path alias nor TypeScript stripping; duplicating a dozen
 * lines of fetch is cheaper than making an ops script depend on a resolver.
 *
 * Usage: pnpm telegram:setup https://v-drive-eight.vercel.app
 */
import { config } from "dotenv"
config({ path: ".env.local", quiet: true })

const { TELEGRAM_BOT_TOKEN, TELEGRAM_BOT_USERNAME, TELEGRAM_WEBHOOK_SECRET } = process.env

function required(name, value) {
  if (!value || value.startsWith("000000:") || value.startsWith("replace_with")) {
    throw new Error(`${name} is not set to a real value in .env.local`)
  }
  return value
}

async function callTelegram(method, payload) {
  const response = await fetch(`https://api.telegram.org/bot${TELEGRAM_BOT_TOKEN}/${method}`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload ?? {}),
  })
  const envelope = await response.json()
  if (!envelope.ok) {
    // Never interpolate the URL here — it contains the bot token.
    throw new Error(`Telegram ${method} failed: ${envelope.description ?? "unknown error"}`)
  }
  return envelope.result
}

/**
 * Reports what Telegram currently believes about the webhook. This is the
 * first thing to check when deliveries stop: the webhook is a single global
 * setting on the bot, so pointing it at one environment leaves every other
 * one silently receiving nothing.
 */
async function showInfo() {
  required("TELEGRAM_BOT_TOKEN", TELEGRAM_BOT_TOKEN)
  const info = await callTelegram("getWebhookInfo")
  console.log(`url:                  ${info.url || "(none registered)"}`)
  console.log(`pending updates:      ${info.pending_update_count ?? 0}`)
  console.log(`custom secret token:  ${info.has_custom_certificate ? "cert" : "yes (not readable)"}`)
  if (info.last_error_message) {
    const when = info.last_error_date ? new Date(info.last_error_date * 1000).toISOString() : "unknown"
    console.log(`last error:           ${info.last_error_message} (at ${when})`)
  } else {
    console.log("last error:           none")
  }
}

async function main() {
  const publicUrl = process.argv[2]

  if (publicUrl === "--info") {
    await showInfo()
    return
  }

  if (!publicUrl) {
    throw new Error(
      "Usage: pnpm telegram:setup https://your-tunnel-or-domain\n" +
        "       pnpm telegram:info    (show the currently registered webhook)",
    )
  }

  required("TELEGRAM_BOT_TOKEN", TELEGRAM_BOT_TOKEN)
  required("TELEGRAM_BOT_USERNAME", TELEGRAM_BOT_USERNAME)
  required("TELEGRAM_WEBHOOK_SECRET", TELEGRAM_WEBHOOK_SECRET)

  const me = await callTelegram("getMe")
  if (me.username !== TELEGRAM_BOT_USERNAME) {
    throw new Error(
      `TELEGRAM_BOT_USERNAME is "${TELEGRAM_BOT_USERNAME}" but the token belongs to "${me.username}"`,
    )
  }
  console.log(`Bot verified: @${me.username}`)

  const webhookUrl = new URL("/api/telegram/webhook", publicUrl).toString()
  await callTelegram("setWebhook", {
    url: webhookUrl,
    secret_token: TELEGRAM_WEBHOOK_SECRET,
    // `my_chat_member` is how a user's own storage channel is discovered — the
    // Bot API cannot list the chats a bot belongs to, so without it onboarding
    // has nothing but the manual claim endpoint to work from.
    allowed_updates: ["message", "my_chat_member"],
  })
  console.log(`Webhook registered: ${webhookUrl}`)

  const info = await callTelegram("getWebhookInfo")
  if (info.url !== webhookUrl) {
    throw new Error(`Webhook did not stick — Telegram reports "${info.url}"`)
  }
  console.log(`Webhook confirmed by getWebhookInfo${info.has_custom_certificate ? " (custom cert)" : ""}`)

  // No storage channel is seeded any more: every user picks their own during
  // onboarding, and a row with no owner is one nobody can ever be routed to.
}

main().catch((error) => {
  console.error(`\n${error.message}\n`)
  process.exit(1)
})
