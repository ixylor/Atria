import { getApiSession } from "@/lib/auth/session"
import { sendDocument, type TelegramError } from "@/lib/telegram/client"
import { pickStorageChannel } from "@/lib/upload/channel"
import { MAX_PREVIEW_BYTES } from "@/lib/upload/rules"
import { loadPreviewTarget, upsertPreview } from "./repository"

// Node runtime: forwards a multipart body to Telegram.
export const runtime = "nodejs"
export const dynamic = "force-dynamic"

/** A positive integer pixel dimension, or null if the caller sent nonsense. */
function pixelCount(raw: string | null): number | null {
  const value = Number(raw)
  return Number.isInteger(value) && value > 0 ? value : null
}

export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const url = new URL(request.url)
  const nodeId = url.searchParams.get("node")
  if (!nodeId) return Response.json({ error: "node-required" }, { status: 400 })

  // The server never decodes the body — decoding untrusted image data is the
  // risk this whole design avoids — so the browser reports the dimensions it
  // rendered at.
  const width = pixelCount(url.searchParams.get("w"))
  const height = pixelCount(url.searchParams.get("h"))
  if (width === null || height === null) {
    return Response.json({ error: "dimensions-required" }, { status: 400 })
  }

  const target = await loadPreviewTarget(nodeId)
  // A missing node and someone else's node answer identically, so this cannot
  // be used to probe for node ids.
  if (!target || target.ownerId !== session.user.id) {
    return Response.json({ error: "not-found" }, { status: 404 })
  }
  // A preview decorates a finished file: a folder has nothing to preview, and
  // a pending node may still fail to complete.
  if (target.kind !== "file" || target.status !== "ready") {
    return Response.json({ error: "node-not-previewable" }, { status: 409 })
  }

  const bytes = await request.arrayBuffer()
  if (bytes.byteLength === 0) return Response.json({ error: "empty-preview" }, { status: 400 })
  if (bytes.byteLength > MAX_PREVIEW_BYTES) {
    return Response.json({ error: "preview-too-large" }, { status: 413 })
  }

  // Same split as the chunk route: onboarding is the user's to finish (409),
  // an unreadable database is ours (503).
  let chatId: string | null
  try {
    chatId = await pickStorageChannel(session.user.id)
  } catch (error) {
    console.error("[upload/preview] could not read the storage channel", error)
    return Response.json({ error: "storage-unavailable" }, { status: 503 })
  }
  if (!chatId) return Response.json({ error: "onboarding-required" }, { status: 409 })

  let message
  try {
    message = await sendDocument({
      chatId,
      filename: `${nodeId}.preview.jpg`,
      bytes,
      // No caption: unlike a chunk, a preview carries no information needed to
      // rebuild the tree offline.
    })
  } catch (error) {
    const telegramError = error as TelegramError
    if (telegramError.retryAfter !== undefined) {
      return Response.json(
        { error: "rate-limited", retryAfter: telegramError.retryAfter },
        { status: 429, headers: { "retry-after": String(telegramError.retryAfter) } },
      )
    }
    console.error("[upload/preview] sendDocument failed", telegramError.description ?? error)
    return Response.json({ error: "storage-unavailable" }, { status: 502 })
  }

  await upsertPreview({
    nodeId,
    chatId,
    messageId: message.message_id,
    fileUniqueId: message.document.file_unique_id,
    fileId: message.document.file_id ?? null,
    sizeBytes: bytes.byteLength,
    width,
    height,
  })

  return Response.json({ stored: true })
}
