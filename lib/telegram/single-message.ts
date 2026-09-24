import { TelegramError, sendDocument } from "@/lib/telegram/client"
import { fetchStoredBytes, type StoredBytesPointer } from "@/lib/telegram/fetch-bytes"
import { pickStorageChannel } from "@/lib/upload/channel"

/**
 * Store one whole file as one message, and serve it back.
 *
 * Pulled out of the contact photo route when the vault needed the same thing,
 * so the status mapping lives in one place: onboarding unfinished (409),
 * database unreadable (503), Telegram saying wait (429 with its own
 * `retry-after`), Telegram failing (502).
 */

export type StoredMessage = {
  chatId: string
  messageId: number
  fileUniqueId: string
  fileId: string | null
}

export type StoreOutcome = { ok: true; message: StoredMessage } | { ok: false; response: Response }

export function rateLimited(retryAfter: number): Response {
  return Response.json(
    { error: "rate-limited", retryAfter },
    { status: 429, headers: { "retry-after": String(retryAfter) } },
  )
}

export async function storeSingleMessage(args: {
  ownerId: string
  filename: string
  bytes: ArrayBuffer
  logTag: string
}): Promise<StoreOutcome> {
  let chatId: string | null
  try {
    chatId = await pickStorageChannel(args.ownerId)
  } catch (error) {
    console.error(`[${args.logTag}] could not read the storage channel`, error)
    return { ok: false, response: Response.json({ error: "storage-unavailable" }, { status: 503 }) }
  }
  if (!chatId) {
    return { ok: false, response: Response.json({ error: "onboarding-required" }, { status: 409 }) }
  }

  try {
    const message = await sendDocument({ chatId, filename: args.filename, bytes: args.bytes })
    return {
      ok: true,
      message: {
        chatId,
        messageId: message.message_id,
        fileUniqueId: message.document.file_unique_id,
        fileId: message.document.file_id ?? null,
      },
    }
  } catch (error) {
    const telegramError = error as TelegramError
    if (telegramError.retryAfter !== undefined) {
      return { ok: false, response: rateLimited(telegramError.retryAfter) }
    }
    console.error(`[${args.logTag}] sendDocument failed`, telegramError.description ?? error)
    return { ok: false, response: Response.json({ error: "storage-unavailable" }, { status: 502 }) }
  }
}

export async function serveStoredMessage(args: {
  pointer: StoredBytesPointer
  mimeType: string
  cacheControl: string
  persistFileId: (fileId: string) => Promise<void>
  logTag: string
  /** Optional authenticated decode performed before any bytes reach the response. */
  transformBytes?: (bytes: ArrayBuffer) => ArrayBuffer | Promise<ArrayBuffer>
}): Promise<Response> {
  let bytes: ArrayBuffer
  try {
    bytes = await fetchStoredBytes(args.pointer, { persistFileId: args.persistFileId })
  } catch (error) {
    if (error instanceof TelegramError && error.retryAfter !== undefined) {
      return rateLimited(error.retryAfter)
    }
    console.error(`[${args.logTag}] could not read stored bytes`, error)
    return Response.json({ error: "storage-unavailable" }, { status: 502 })
  }

  if (args.transformBytes) {
    try {
      bytes = await args.transformBytes(bytes)
    } catch (error) {
      console.error(`[${args.logTag}] stored bytes failed verification`, error)
      return Response.json({ error: "storage-unavailable" }, { status: 502 })
    }
  }

  return new Response(bytes, {
    headers: {
      "content-type": args.mimeType,
      "content-length": String(bytes.byteLength),
      "cache-control": args.cacheControl,
    },
  })
}
