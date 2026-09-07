import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { TelegramError } from "@/lib/telegram/client"
import { fetchStoredBytes } from "@/lib/telegram/fetch-bytes"
import { loadPreviewPointer, persistPreviewFileId } from "./repository"

export const runtime = "nodejs"
export const dynamic = "force-dynamic"

export async function GET(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  // A malformed id cannot name a node, so it gets the same answer a missing
  // one does — both to keep this endpoint from leaking existence and to keep
  // a typed URL out of the logs as a Postgres 22P02.
  if (!z.uuid().safeParse(id).success) {
    return Response.json({ error: "not-found" }, { status: 404 })
  }

  const pointer = await loadPreviewPointer(id)
  if (!pointer || pointer.ownerId !== session.user.id) {
    return Response.json({ error: "not-found" }, { status: 404 })
  }

  let bytes: ArrayBuffer
  try {
    bytes = await fetchStoredBytes(pointer, {
      persistFileId: (fileId) => persistPreviewFileId(pointer.previewId, fileId),
    })
  } catch (error) {
    if (error instanceof TelegramError && error.retryAfter !== undefined) {
      return Response.json(
        { error: "rate-limited", retryAfter: error.retryAfter },
        { status: 429, headers: { "retry-after": String(error.retryAfter) } },
      )
    }
    console.error("[files/preview] could not read preview bytes", error)
    return Response.json({ error: "storage-unavailable" }, { status: 502 })
  }

  return new Response(bytes, {
    headers: {
      "content-type": "image/jpeg",
      "content-length": String(bytes.byteLength),
      // Private, because a preview belongs to one owner and must never sit in
      // a shared cache. An hour, because the bytes never change and a grid
      // should not re-fetch every tile while scrolling.
      "cache-control": "private, max-age=3600",
    },
  })
}
