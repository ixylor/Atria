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

/**
 * The single choke point for every Telegram call, so rate-limit handling and
 * token hygiene live in exactly one place.
 */
export async function callTelegram<T>(method: string, payload?: unknown): Promise<T> {
  const response = await fetch(`${API_ROOT}/bot${env.TELEGRAM_BOT_TOKEN}/${method}`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload ?? {}),
    cache: "no-store",
  })

  const envelope = (await response.json()) as TelegramEnvelope<T>

  if (!envelope.ok || envelope.result === undefined) {
    throw new TelegramError(method, envelope)
  }

  return envelope.result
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
