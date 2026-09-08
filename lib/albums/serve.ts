import { createHash } from "node:crypto"
import {
  loadChunkPointer,
  persistChunkFileId,
} from "@/app/api/files/[id]/chunk/[index]/repository"
import {
  loadPreviewPointer,
  persistPreviewFileId,
} from "@/app/api/files/[id]/preview/repository"
import { TelegramError } from "@/lib/telegram/client"
import { fetchStoredBytes } from "@/lib/telegram/fetch-bytes"
import { expectedChunkLength } from "@/lib/upload/rules"
import { albumContains } from "./repository"

/**
 * Serving bytes out of an album, once, for all three ways in: the owner, a
 * Telegram recipient, and a public link.
 *
 * Authorisation deliberately stays *outside* this module. Each route decides
 * on its own grounds — a session, a grant, a capability — and only then asks
 * for bytes. What is shared here is everything after that decision: the
 * membership check, the pointer load, the Telegram round trip and the digest
 * verification, none of which differ by caller and all of which are easy to
 * get subtly wrong a second time.
 */

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

function storageFailure(scope: string, error: unknown): Response {
  if (error instanceof TelegramError && error.retryAfter !== undefined) {
    return Response.json(
      { error: "rate-limited", retryAfter: error.retryAfter },
      { status: 429, headers: { "retry-after": String(error.retryAfter) } },
    )
  }
  console.error(`[${scope}] could not read stored bytes`, error)
  return Response.json({ error: "storage-unavailable" }, { status: 502 })
}

/**
 * `private` even for a public link: the URL carries a capability, and a shared
 * cache holding the bytes would keep serving them after a revocation.
 */
const BYTE_CACHE = "private, max-age=3600"

export async function serveAlbumPreview(input: {
  albumId: string
  albumOwnerId: string
  nodeId: string
  scope: string
}): Promise<Response> {
  const [inAlbum, pointer] = await Promise.all([
    albumContains(input.albumId, input.nodeId),
    loadPreviewPointer(input.nodeId),
  ])

  // The membership check is what keeps one grant from becoming a reader for
  // the owner's whole drive: without it any node id would resolve.
  if (!inAlbum || !pointer || pointer.ownerId !== input.albumOwnerId) return notFound()

  let bytes: ArrayBuffer
  try {
    bytes = await fetchStoredBytes(pointer, {
      persistFileId: (fileId) => persistPreviewFileId(pointer.previewId, fileId),
    })
  } catch (error) {
    return storageFailure(input.scope, error)
  }

  return new Response(bytes, {
    headers: {
      "content-type": "image/jpeg",
      "content-length": String(bytes.byteLength),
      "cache-control": BYTE_CACHE,
    },
  })
}

export async function serveAlbumChunk(input: {
  albumId: string
  albumOwnerId: string
  nodeId: string
  index: number
  scope: string
}): Promise<Response> {
  const [inAlbum, pointer] = await Promise.all([
    albumContains(input.albumId, input.nodeId),
    loadChunkPointer(input.nodeId, input.index),
  ])

  if (
    !inAlbum ||
    !pointer ||
    pointer.ownerId !== input.albumOwnerId ||
    pointer.nodeStatus !== "ready"
  ) {
    return notFound()
  }

  try {
    expectedChunkLength(pointer.nodeSize, input.index)
  } catch {
    return Response.json({ error: "index-out-of-range" }, { status: 400 })
  }

  let bytes: ArrayBuffer
  try {
    bytes = await fetchStoredBytes(pointer, {
      persistFileId: (fileId) => persistChunkFileId(pointer.chunkId, fileId),
    })
  } catch (error) {
    return storageFailure(input.scope, error)
  }

  // Per-chunk verification, so corruption surfaces on the piece that is wrong
  // rather than as a whole-file hash mismatch after the last chunk.
  const digest = createHash("sha256").update(Buffer.from(bytes)).digest("hex")
  if (digest !== pointer.sha256) {
    console.error(`[${input.scope}] digest mismatch for chunk ${pointer.chunkId}`)
    return Response.json({ error: "chunk-corrupt" }, { status: 502 })
  }

  return new Response(bytes, {
    headers: {
      "content-type": "application/octet-stream",
      "content-length": String(bytes.byteLength),
      "cache-control": BYTE_CACHE,
    },
  })
}
