import { auth } from "@/lib/auth"
import { sendMessage } from "@/lib/telegram/client"
import { extractFrom, isValidWebhookSecret, parseStartPayload } from "@/lib/telegram/webhook-auth"

/**
 * Telegram retries any non-2xx response, so every outcome we cannot fix by
 * retrying answers 200. Only an unauthenticated request answers 401 — that one
 * is not Telegram, and it must never reach the bind endpoint.
 */
export async function POST(request: Request): Promise<Response> {
  if (!isValidWebhookSecret(request.headers.get("x-telegram-bot-api-secret-token"))) {
    return Response.json({ ok: false }, { status: 401 })
  }

  let update: unknown
  try {
    update = await request.json()
  } catch {
    return Response.json({ ok: true })
  }

  const from = extractFrom(update)
  const message = (update as { message?: { text?: string; chat?: { id?: number } } }).message
  const nonce = parseStartPayload(message?.text)
  const chatId = message?.chat?.id

  if (!from || !nonce || chatId === undefined) {
    return Response.json({ ok: true })
  }

  const { bound } = await auth.api.telegramBind({
    body: {
      nonce,
      telegramId: String(from.id),
      username: from.username,
      firstName: from.first_name,
    },
  })

  // Best-effort. The bind above already settled the login, so a failed
  // confirmation (bot blocked, rate limited, Telegram down) must not turn into
  // a non-2xx that makes Telegram retry this update indefinitely.
  try {
    await sendMessage(
      chatId,
      bound
        ? "You are signed in to v-drive. Head back to your browser."
        : "That login link has expired. Start a new sign-in from v-drive and try again.",
    )
  } catch (error) {
    console.error("[telegram/webhook] could not send confirmation", error)
  }

  return Response.json({ ok: true })
}
