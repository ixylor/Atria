import { auth } from "@/lib/auth"
import {
  findChannelOwner,
  findUserIdByTelegramId,
  upsertOwnedChannel,
} from "@/lib/onboarding/repository"
import { sendMessage } from "@/lib/telegram/client"
import {
  extractChannelPromotion,
  extractFrom,
  isValidWebhookSecret,
  parseStartPayload,
} from "@/lib/telegram/webhook-auth"

/**
 * Notes the channel against the v-drive user who added the bot, so it is
 * offered to them during onboarding without their having to type an id.
 *
 * Two reasons to walk away quietly: the acting Telegram account may belong to
 * nobody here (anyone may add a public bot to their channel), and the chat may
 * already be someone else's — re-pointing it would silently move that user's
 * uploads into a stranger's channel.
 */
async function recordChannel(promotion: {
  chatId: string
  title: string | null
  actorId: number
}): Promise<void> {
  const ownerId = await findUserIdByTelegramId(String(promotion.actorId))
  if (!ownerId) return

  const existingOwner = await findChannelOwner(promotion.chatId)
  if (existingOwner !== undefined && existingOwner !== ownerId) return

  await upsertOwnedChannel({ ownerId, chatId: promotion.chatId, title: promotion.title })
}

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

  const promotion = extractChannelPromotion(update)
  if (promotion) {
    try {
      await recordChannel(promotion)
    } catch (error) {
      // The user can always claim the channel by hand from onboarding, so a
      // failure here is recoverable without Telegram redelivering this update
      // for the next 24 hours.
      console.error("[telegram/webhook] could not record the channel", error)
    }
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
