import {
  deleteMessage,
  downloadFileBytes,
  forwardMessage,
  getFile,
  TelegramError,
} from "./client"

/**
 * Everything needed to get bytes back, in priority order: `fileId` is the fast
 * path, `(chatId, messageId)` is the durable one that can always rebuild it.
 */
export type StoredBytesPointer = {
  chatId: string
  messageId: number
  fileId: string | null
}

export type FetchStoredBytesOptions = {
  /**
   * Persists a rebuilt `file_id`. A callback rather than a table name: `chunk`
   * and `preview` both store one, and this module has no business knowing
   * which it is looking at.
   */
  persistFileId: (fileId: string) => Promise<void>
}

export class StoredBytesUnavailableError extends Error {
  constructor(cause?: unknown) {
    super("stored bytes could not be read from Telegram")
    this.name = "StoredBytesUnavailableError"
    this.cause = cause
  }
}

/**
 * A rejected `file_id` is worth rebuilding. A rate limit is not: the file is
 * fine and the answer is to wait, so the error propagates and the caller
 * turns it into a 429.
 */
function isLostFileId(error: unknown): boolean {
  return error instanceof TelegramError && error.retryAfter === undefined
}

/**
 * Rebuilds a `file_id` from the durable pointer by forwarding the stored
 * message back into its own chat and reading the fresh document off the reply.
 * The forwarded copy is deleted immediately — it exists for one field.
 */
async function rebuildFileId(pointer: StoredBytesPointer): Promise<string> {
  const forwarded = await forwardMessage({
    chatId: pointer.chatId,
    fromChatId: pointer.chatId,
    messageId: pointer.messageId,
  })

  // A leftover duplicate is untidy, not incorrect, so a failed cleanup must
  // never cost the caller their bytes.
  await deleteMessage(pointer.chatId, forwarded.message_id).catch((error) => {
    console.error("[fetch-bytes] could not delete forwarded copy", error)
  })

  return forwarded.document.file_id
}

async function download(fileId: string): Promise<ArrayBuffer> {
  const file = await getFile(fileId)
  if (!file.file_path) throw new StoredBytesUnavailableError("getFile returned no file_path")
  // The path is used immediately and never stored: the link it builds is
  // guaranteed valid for only about an hour.
  return downloadFileBytes(file.file_path)
}

/**
 * The single place bytes come out of Telegram.
 *
 * One rebuild attempt, never a loop: if a freshly forwarded `file_id` is also
 * rejected, the problem is the stored message, and retrying only multiplies
 * Telegram calls against a rate limit.
 */
export async function fetchStoredBytes(
  pointer: StoredBytesPointer,
  options: FetchStoredBytesOptions,
): Promise<ArrayBuffer> {
  if (pointer.fileId) {
    try {
      return await download(pointer.fileId)
    } catch (error) {
      if (!isLostFileId(error)) throw error
    }
  }

  const fileId = await rebuildFileId(pointer)
  await options.persistFileId(fileId)

  try {
    return await download(fileId)
  } catch (error) {
    if (!isLostFileId(error)) throw error
    throw new StoredBytesUnavailableError(error)
  }
}
