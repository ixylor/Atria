import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import {
  ALLOWED_PHOTO_TYPES,
  MAX_CONTACT_PHOTO_BYTES,
  clearPhoto,
  currentPhotoSource,
  loadPhotoPointer,
  ownsContact,
  persistPhotoFileId,
  upsertPhoto,
  type PhotoSource,
  type PhotoVariant,
} from "@/lib/contacts/photo"
import { TelegramError, sendDocument } from "@/lib/telegram/client"
import { fetchStoredBytes } from "@/lib/telegram/fetch-bytes"
import { pickStorageChannel } from "@/lib/upload/channel"
import { MAX_PREVIEW_BYTES } from "@/lib/upload/rules"

// Node runtime: forwards a body to Telegram.
export const runtime = "nodejs"
export const dynamic = "force-dynamic"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

/** A positive integer pixel dimension, or null if the caller sent nonsense. */
function pixelCount(raw: string | null): number | null {
  const value = Number(raw)
  return Number.isInteger(value) && value > 0 ? value : null
}

function variantFrom(raw: string | null): PhotoVariant | null {
  return raw === "original" || raw === "preview" ? raw : null
}

/**
 * Telegram shows the filename in the channel, so it is worth being honest about
 * the type. It has no other job — nothing ever reads it back.
 */
const EXTENSIONS: Record<string, string> = {
  "image/jpeg": "jpg",
  "image/png": "png",
  "image/webp": "webp",
}

/**
 * Uploads one variant of a contact's photo.
 *
 * A near-copy of `/api/upload/preview`: the server never decodes the image —
 * decoding untrusted image data is the risk that design avoids — so the client
 * reports the dimensions and the type, and the bytes are forwarded to Telegram
 * untouched.
 */
export async function POST(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const url = new URL(request.url)

  const variant = variantFrom(url.searchParams.get("variant"))
  if (variant === null) return Response.json({ error: "variant-required" }, { status: 400 })

  const width = pixelCount(url.searchParams.get("w"))
  const height = pixelCount(url.searchParams.get("h"))
  if (width === null || height === null) {
    return Response.json({ error: "dimensions-required" }, { status: 400 })
  }

  // Manual unless the caller says otherwise, because a person uploading through
  // the app is the common case and sync is the one that has to declare itself.
  const source: PhotoSource = url.searchParams.get("source") === "device" ? "device" : "manual"

  const mimeType = url.searchParams.get("type") ?? "image/jpeg"
  if (!(ALLOWED_PHOTO_TYPES as readonly string[]).includes(mimeType)) {
    return Response.json({ error: "unsupported-type" }, { status: 415 })
  }

  if (!(await ownsContact(session.user.id, id))) return notFound()

  // The owner's own choice outranks the phone's. Not an error the device should
  // retry, so it reports success without having changed anything.
  if (source === "device" && (await currentPhotoSource(id)) === "manual") {
    return Response.json({ stored: false, reason: "manual-photo-kept" })
  }

  const bytes = await request.arrayBuffer()
  if (bytes.byteLength === 0) return Response.json({ error: "empty-photo" }, { status: 400 })

  const limit = variant === "preview" ? MAX_PREVIEW_BYTES : MAX_CONTACT_PHOTO_BYTES
  if (bytes.byteLength > limit) {
    return Response.json({ error: "photo-too-large", limit }, { status: 413 })
  }

  // Same split as the chunk route: onboarding is the user's to finish (409), an
  // unreadable database is ours (503).
  let chatId: string | null
  try {
    chatId = await pickStorageChannel(session.user.id)
  } catch (error) {
    console.error("[contacts/photo] could not read the storage channel", error)
    return Response.json({ error: "storage-unavailable" }, { status: 503 })
  }
  if (!chatId) return Response.json({ error: "onboarding-required" }, { status: 409 })

  let message
  try {
    message = await sendDocument({
      chatId,
      filename: `${id}.${variant}.${EXTENSIONS[mimeType]}`,
      bytes,
    })
  } catch (error) {
    const telegramError = error as TelegramError
    if (telegramError.retryAfter !== undefined) {
      return Response.json(
        { error: "rate-limited", retryAfter: telegramError.retryAfter },
        { status: 429, headers: { "retry-after": String(telegramError.retryAfter) } },
      )
    }
    console.error("[contacts/photo] sendDocument failed", telegramError.description ?? error)
    return Response.json({ error: "storage-unavailable" }, { status: 502 })
  }

  await upsertPhoto({
    contactId: id,
    variant,
    source,
    mimeType,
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

/** Serves the bytes. Defaults to the preview, which is what a list wants. */
export async function GET(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const variant = variantFrom(new URL(request.url).searchParams.get("variant")) ?? "preview"

  const pointer = await loadPhotoPointer(session.user.id, id, variant)
  if (!pointer) return notFound()

  let bytes: ArrayBuffer
  try {
    bytes = await fetchStoredBytes(pointer, {
      persistFileId: (fileId) => persistPhotoFileId(pointer.photoId, fileId),
    })
  } catch (error) {
    if (error instanceof TelegramError && error.retryAfter !== undefined) {
      return Response.json(
        { error: "rate-limited", retryAfter: error.retryAfter },
        { status: 429, headers: { "retry-after": String(error.retryAfter) } },
      )
    }
    console.error("[contacts/photo] could not read photo bytes", error)
    return Response.json({ error: "storage-unavailable" }, { status: 502 })
  }

  return new Response(bytes, {
    headers: {
      "content-type": pointer.mimeType,
      "content-length": String(bytes.byteLength),
      // Private, because a contact photo belongs to one owner and must never
      // sit in a shared cache. An hour, because the bytes never change.
      "cache-control": "private, max-age=3600",
    },
  })
}

export async function DELETE(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  if (!(await clearPhoto(session.user.id, id))) return notFound()

  return Response.json({ deleted: true })
}
