import { createHash } from "node:crypto"
import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { TelegramError } from "@/lib/telegram/client"
import { fetchStoredBytes } from "@/lib/telegram/fetch-bytes"
import { expectedChunkLength } from "@/lib/upload/rules"
import { loadChunkPointer, persistChunkFileId } from "./repository"

// Node runtime: hashes with node:crypto and holds a 4 MiB buffer.
export const runtime = "nodejs"
export const dynamic = "force-dynamic"

// A fresh Response per call, never a module-level constant: a Response body
// is a single-use stream, so a shared instance serves the first 404 and then
// throws "Body is unusable" on every one after it.
const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

export async function GET(
  request: Request,
  context: { params: Promise<{ id: string; index: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id, index: rawIndex } = await context.params
  // A malformed id cannot name a node, so it gets the same answer a missing
  // one does — both to keep this endpoint from leaking existence and to keep
  // a typed URL out of the logs as a Postgres 22P02.
  if (!z.uuid().safeParse(id).success) return notFound()

  const index = Number(rawIndex)
  if (!Number.isInteger(index) || index < 0) {
    return Response.json({ error: "index-out-of-range" }, { status: 400 })
  }

  const pointer = await loadChunkPointer(id, index)
  // A missing node, someone else's node, and a half-uploaded node all answer
  // the same way, so this endpoint cannot be used to probe for node ids.
  if (!pointer || pointer.ownerId !== session.user.id || pointer.nodeStatus !== "ready") {
    return notFound()
  }

  try {
    expectedChunkLength(pointer.nodeSize, index)
  } catch {
    return Response.json({ error: "index-out-of-range" }, { status: 400 })
  }

  let bytes: ArrayBuffer
  try {
    bytes = await fetchStoredBytes(pointer, {
      persistFileId: (fileId) => persistChunkFileId(pointer.chunkId, fileId),
    })
  } catch (error) {
    if (error instanceof TelegramError && error.retryAfter !== undefined) {
      return Response.json(
        { error: "rate-limited", retryAfter: error.retryAfter },
        { status: 429, headers: { "retry-after": String(error.retryAfter) } },
      )
    }
    console.error("[files/chunk] could not read stored bytes", error)
    return Response.json({ error: "storage-unavailable" }, { status: 502 })
  }

  const digest = createHash("sha256").update(Buffer.from(bytes)).digest("hex")
  // Per-chunk verification is why `chunk.sha256` is stored per chunk rather
  // than only per file: corruption surfaces on the piece that is wrong.
  if (digest !== pointer.sha256) {
    console.error(`[files/chunk] digest mismatch for chunk ${pointer.chunkId}`)
    return Response.json({ error: "chunk-corrupt" }, { status: 502 })
  }

  return new Response(bytes, {
    headers: {
      "content-type": "application/octet-stream",
      "content-length": String(bytes.byteLength),
      // Chunk bytes for a given node index never change, but they are private
      // to one owner, so no shared cache may hold them.
      "cache-control": "private, max-age=3600",
    },
  })
}
