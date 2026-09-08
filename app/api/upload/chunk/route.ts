import { createHash } from "node:crypto"
import { getApiSession } from "@/lib/auth/session"
import { chunkCaption } from "@/lib/telegram/chunk-caption"
import { sendDocument, type TelegramError } from "@/lib/telegram/client"
import { pickStorageChannel } from "@/lib/upload/channel"
import type { UploadChunkResponse } from "@/lib/upload/contracts"
import { expectedChunkLength } from "@/lib/upload/rules"
import { findChunk, insertChunk, loadSessionContext } from "./repository"

// Node runtime: this handler hashes with node:crypto and forwards a multipart
// body to Telegram.
export const runtime = "nodejs"
export const dynamic = "force-dynamic"

export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const url = new URL(request.url)
  const sessionId = url.searchParams.get("session")
  const rawIndex = url.searchParams.get("index")
  if (!sessionId || rawIndex === null) {
    return Response.json({ error: "session-and-index-required" }, { status: 400 })
  }
  const index = Number(rawIndex)

  const context = await loadSessionContext(sessionId)
  // An unknown session and someone else's session get the same answer, so this
  // endpoint cannot be used to probe for session ids.
  if (!context || context.ownerId !== session.user.id) {
    return Response.json({ error: "session-not-found" }, { status: 404 })
  }
  if (context.status !== "active" || context.expiresAt.getTime() <= Date.now()) {
    return Response.json({ error: "session-expired" }, { status: 409 })
  }

  let expected: number
  try {
    expected = expectedChunkLength(context.size, index)
  } catch {
    return Response.json({ error: "index-out-of-range" }, { status: 400 })
  }

  const bytes = await request.arrayBuffer()
  if (bytes.byteLength !== expected) {
    return Response.json(
      { error: "chunk-size-mismatch", expected, received: bytes.byteLength },
      { status: 400 },
    )
  }

  const sha256 = createHash("sha256").update(Buffer.from(bytes)).digest("hex")
  const claimed = request.headers.get("x-chunk-sha256")
  // Catching corruption here is much cheaper than discovering it when the
  // whole-file hash fails at `complete`, after every chunk has been sent.
  if (claimed && claimed.toLowerCase() !== sha256) {
    return Response.json({ error: "chunk-corrupt" }, { status: 400 })
  }

  const existing = await findChunk(context.nodeId, index)
  if (existing) {
    return Response.json({
      index,
      sizeBytes: existing.sizeBytes,
      deduplicated: true,
    } satisfies UploadChunkResponse)
  }

  // Two different failures with two different fixes: a user who has not picked
  // a channel fixes it in onboarding (409), whereas a database that will not
  // answer is ours to fix (503). Both must be a status the client understands
  // rather than an unhandled 500.
  let chatId: string | null
  try {
    chatId = await pickStorageChannel(session.user.id)
  } catch (error) {
    console.error("[upload/chunk] could not read the storage channel", error)
    return Response.json({ error: "storage-unavailable" }, { status: 503 })
  }
  if (!chatId) return Response.json({ error: "onboarding-required" }, { status: 409 })

  let message
  try {
    message = await sendDocument({
      chatId,
      // Opaque filename: the channel is storage, and the real name lives in
      // Postgres and in the caption.
      filename: `${context.nodeId}.${index}.bin`,
      bytes,
      caption: chunkCaption({
        nodeId: context.nodeId,
        index,
        totalChunks: context.totalChunks,
        name: context.name,
        size: context.size,
      }),
    })
  } catch (error) {
    const telegramError = error as TelegramError
    if (telegramError.retryAfter !== undefined) {
      return Response.json(
        { error: "rate-limited", retryAfter: telegramError.retryAfter },
        { status: 429, headers: { "retry-after": String(telegramError.retryAfter) } },
      )
    }
    console.error("[upload/chunk] sendDocument failed", telegramError.description ?? error)
    return Response.json({ error: "storage-unavailable" }, { status: 502 })
  }

  await insertChunk({
    nodeId: context.nodeId,
    index,
    sizeBytes: bytes.byteLength,
    chatId,
    messageId: message.message_id,
    fileUniqueId: message.document.file_unique_id,
    fileId: message.document.file_id ?? null,
    sha256,
  })

  return Response.json({
    index,
    sizeBytes: bytes.byteLength,
    deduplicated: false,
  } satisfies UploadChunkResponse)
}
