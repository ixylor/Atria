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

export function sendMessage(chatId: string | number, text: string) {
  return callTelegram<{ message_id: number }>("sendMessage", { chat_id: chatId, text })
}

export function setWebhook(url: string, secretToken: string) {
  return callTelegram<boolean>("setWebhook", {
    url,
    secret_token: secretToken,
    // Only messages matter for login; anything else is wasted delivery.
    allowed_updates: ["message"],
  })
}
