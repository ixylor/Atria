import { env } from "@/lib/env"

const API_ROOT = "https://api.telegram.org"

type TelegramEnvelope<T> = {
  ok: boolean
  result?: T
  description?: string
  error_code?: number
  parameters?: { retry_after?: number; migrate_to_chat_id?: number }
}

export class TelegramError extends Error {
  readonly description: string
  readonly errorCode: number
  /** Seconds Telegram wants us to wait, present on HTTP 429. */
  readonly retryAfter?: number

  constructor(method: string, envelope: TelegramEnvelope<unknown>) {
    // The method name is safe to include. The request URL is not — it embeds
    // the bot token, and errors end up in logs.
    super(`Telegram ${method} failed: ${envelope.description ?? "unknown error"}`)
    this.name = "TelegramError"
    this.description = envelope.description ?? "unknown error"
    this.errorCode = envelope.error_code ?? 0
    this.retryAfter = envelope.parameters?.retry_after
  }
}

function telegramUrl(method: string): string {
  return `${API_ROOT}/bot${env.TELEGRAM_BOT_TOKEN}/${method}`
}

function unwrapEnvelope<T>(method: string, envelope: TelegramEnvelope<T>): T {
  if (!envelope.ok || envelope.result === undefined) {
    throw new TelegramError(method, envelope)
  }
  return envelope.result
}

/**
 * The single choke point for every JSON Telegram call, so rate-limit handling
 * and token hygiene live in exactly one place.
 */
export async function callTelegram<T>(method: string, payload?: unknown): Promise<T> {
  const response = await fetch(telegramUrl(method), {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload ?? {}),
    cache: "no-store",
  })

  return unwrapEnvelope(method, (await response.json()) as TelegramEnvelope<T>)
}

export type TelegramDocumentMessage = {
  message_id: number
  document: { file_id: string; file_unique_id: string; file_size?: number }
}

/**
 * Uploads one chunk as an opaque document. Multipart rather than JSON, which
 * is why this cannot go through `callTelegram`: `fetch` must be left to
 * generate the multipart boundary itself, so no content-type header is set
 * here.
 */
export async function sendDocument(args: {
  chatId: string
  filename: string
  bytes: ArrayBuffer
  caption?: string
}): Promise<TelegramDocumentMessage> {
  const form = new FormData()
  form.set("chat_id", args.chatId)
  // The storage channel is a database, not a feed — never ping the operator.
  form.set("disable_notification", "true")
  // Chunks are slices of arbitrary bytes. Letting Telegram detect a type
  // invites it to transcode them, which would corrupt the file.
  form.set("disable_content_type_detection", "true")
  if (args.caption) form.set("caption", args.caption)
  form.set("document", new Blob([args.bytes], { type: "application/octet-stream" }), args.filename)

  const response = await fetch(telegramUrl("sendDocument"), {
    method: "POST",
    body: form,
    cache: "no-store",
  })

  return unwrapEnvelope(
    "sendDocument",
    (await response.json()) as TelegramEnvelope<TelegramDocumentMessage>,
  )
}

export type TelegramFile = {
  file_id: string
  file_unique_id: string
  file_size?: number
  /**
   * Only present when `getFile` prepared the file. Never persisted: the link
   * built from it is guaranteed valid for only about an hour, and the
   * documented recovery is another `getFile` — so a stored path is a stale
   * path waiting to be debugged.
   */
  file_path?: string
}

export function getFile(fileId: string) {
  return callTelegram<TelegramFile>("getFile", { file_id: fileId })
}

/**
 * Reads the bytes behind a `file_path`. Separate from `callTelegram` because
 * this endpoint answers with raw bytes rather than a JSON envelope.
 */
export async function downloadFileBytes(filePath: string): Promise<ArrayBuffer> {
  const response = await fetch(`${API_ROOT}/file/bot${env.TELEGRAM_BOT_TOKEN}/${filePath}`, {
    cache: "no-store",
  })
  if (!response.ok) {
    // Neither the URL nor the path may appear here: the URL embeds the bot
    // token, and errors end up in logs.
    throw new Error(`Telegram file download failed: HTTP ${response.status}`)
  }
  return response.arrayBuffer()
}

/**
 * Re-sends a stored message to obtain a fresh `file_id`.
 *
 * `copyMessage` is the wrong call despite being the intuitive one: it returns
 * a bare `MessageId`, so it never reveals a `file_id`. `forwardMessage`
 * returns the full `Message`, which is the only reason this exists.
 */
export function forwardMessage(args: {
  chatId: string
  fromChatId: string
  messageId: number
}) {
  return callTelegram<TelegramDocumentMessage>("forwardMessage", {
    chat_id: args.chatId,
    from_chat_id: args.fromChatId,
    message_id: args.messageId,
    disable_notification: true,
  })
}

export function deleteMessage(chatId: string, messageId: number) {
  return callTelegram<boolean>("deleteMessage", { chat_id: chatId, message_id: messageId })
}

export function sendMessage(chatId: string | number, text: string) {
  return callTelegram<{ message_id: number }>("sendMessage", { chat_id: chatId, text })
}

export type TelegramChat = {
  id: number
  type: "private" | "group" | "supergroup" | "channel"
  title?: string
  username?: string
}

/** Accepts either `@name` or a numeric id, exactly as Telegram does. */
export function getChat(chat: string) {
  return callTelegram<TelegramChat>("getChat", { chat_id: chat })
}

export type TelegramChatMember = {
  status: "creator" | "administrator" | "member" | "restricted" | "left" | "kicked"
  /** Channels only, and only meaningful for an administrator. */
  can_post_messages?: boolean
}

export function getChatMember(chat: string, userId: number) {
  return callTelegram<TelegramChatMember>("getChatMember", { chat_id: chat, user_id: userId })
}

/**
 * The bot's own identity. Needed because `getChatMember` asks about a specific
 * user id, and there is no "am I an admin here" call.
 */
export function getMe() {
  return callTelegram<{ id: number; username?: string }>("getMe")
}

export function setWebhook(url: string, secretToken: string) {
  return callTelegram<boolean>("setWebhook", {
    url,
    secret_token: secretToken,
    // `my_chat_member` is the *only* way the bot ever learns it was added to a
    // channel — the Bot API cannot list the chats a bot belongs to — so losing
    // it would leave manual claiming as the sole route into onboarding.
    allowed_updates: ["message", "my_chat_member"],
  })
}
