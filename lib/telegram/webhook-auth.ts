import { env } from "@/lib/env"

// Nonces are base64url, so this is the only alphabet a legitimate /start
// payload can use. Anything else is discarded before it reaches the database.
const NONCE_PATTERN = /^[A-Za-z0-9_-]{16,128}$/

/**
 * Constant-time comparison. Returning early on a length mismatch would leak
 * the secret's length, so always iterate over the longer of the two.
 */
function timingSafeEqual(a: string, b: string): boolean {
  const length = Math.max(a.length, b.length)
  let mismatch = a.length === b.length ? 0 : 1
  for (let i = 0; i < length; i++) {
    mismatch |= a.charCodeAt(i) ^ b.charCodeAt(i)
  }
  return mismatch === 0
}

/**
 * The highest-severity control in the system. Without it, anyone who discovers
 * the webhook URL can forge a login as any Telegram user.
 */
export function isValidWebhookSecret(header: string | null): boolean {
  if (!header) return false
  return timingSafeEqual(header, env.TELEGRAM_WEBHOOK_SECRET)
}

export function parseStartPayload(text: string | undefined): string | null {
  if (!text) return null
  const match = text.trim().match(/^\/start(?:@\S+)?\s+(\S+)$/)
  if (!match) return null
  const payload = match[1]
  return NONCE_PATTERN.test(payload) ? payload : null
}

export type TelegramFrom = {
  id: number
  username?: string
  first_name?: string
}

export type ChannelPromotion = {
  chatId: string
  title: string | null
  /** The Telegram id of the person who added or promoted the bot. */
  actorId: number
}

/**
 * Pulls out the one `my_chat_member` shape that matters: the bot gaining
 * post-capable admin rights in a channel. Everything else — a group, a
 * demotion, a plain member — returns null, because only this case gives the bot
 * a chat it can store chunks in.
 *
 * This update is the *only* push notification the Bot API offers about the
 * chats a bot belongs to; there is no method to list them.
 */
export function extractChannelPromotion(update: unknown): ChannelPromotion | null {
  if (typeof update !== "object" || update === null) return null
  const event = (update as { my_chat_member?: unknown }).my_chat_member
  if (typeof event !== "object" || event === null) return null

  const { chat, from, new_chat_member } = event as Record<string, unknown>
  if (typeof chat !== "object" || chat === null) return null
  if (typeof from !== "object" || from === null) return null
  if (typeof new_chat_member !== "object" || new_chat_member === null) return null

  const { id, type, title } = chat as Record<string, unknown>
  if (typeof id !== "number" || type !== "channel") return null

  const actorId = (from as { id?: unknown }).id
  if (typeof actorId !== "number") return null

  const { status, can_post_messages } = new_chat_member as Record<string, unknown>
  if (status !== "administrator" || can_post_messages !== true) return null

  return { chatId: String(id), title: typeof title === "string" ? title : null, actorId }
}

export function extractFrom(update: unknown): TelegramFrom | null {
  if (typeof update !== "object" || update === null) return null
  const message = (update as { message?: unknown }).message
  if (typeof message !== "object" || message === null) return null
  const from = (message as { from?: unknown }).from
  if (typeof from !== "object" || from === null) return null
  const { id, username, first_name } = from as Record<string, unknown>
  if (typeof id !== "number") return null
  return {
    id,
    username: typeof username === "string" ? username : undefined,
    first_name: typeof first_name === "string" ? first_name : undefined,
  }
}
