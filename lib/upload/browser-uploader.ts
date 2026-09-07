import { sha256 } from "@noble/hashes/sha2.js"
import { bytesToHex } from "@noble/hashes/utils.js"
import type { UploadInitResponse } from "./contracts"
import { CHUNK_SIZE } from "./rules"

export type UploadProgress = {
  index: number
  totalChunks: number
  uploadedBytes: number
  totalBytes: number
}

export class UploadFailedError extends Error {
  readonly code: string
  readonly status: number

  constructor(code: string, status: number, message?: string) {
    super(message ?? `upload failed: ${code}`)
    this.name = "UploadFailedError"
    this.code = code
    this.status = status
  }
}

/** Enough attempts to ride out a rate-limit window, few enough to fail visibly. */
const MAX_ATTEMPTS = 5

async function failure(response: Response): Promise<UploadFailedError> {
  const body = (await response.json().catch(() => ({}))) as { error?: string }
  return new UploadFailedError(body.error ?? `http-${response.status}`, response.status)
}

function sleep(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(resolve, ms)
    signal?.addEventListener(
      "abort",
      () => {
        clearTimeout(timer)
        reject(signal.reason ?? new Error("aborted"))
      },
      { once: true },
    )
  })
}

async function postChunk(
  sessionId: string,
  index: number,
  buffer: ArrayBuffer,
  digest: string,
  signal?: AbortSignal,
): Promise<void> {
  for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
    const response = await fetch(
      `/api/upload/chunk?session=${encodeURIComponent(sessionId)}&index=${index}`,
      {
        method: "POST",
        headers: { "content-type": "application/octet-stream", "x-chunk-sha256": digest },
        body: buffer,
        signal,
      },
    )
    if (response.ok) return

    const retryable = response.status === 429 || response.status >= 500
    if (!retryable || attempt === MAX_ATTEMPTS) throw await failure(response)

    // Telegram tells us exactly how long to wait; guessing is how a client
    // turns one 429 into a cascade of them.
    const retryAfter = Number(response.headers.get("retry-after"))
    const delay =
      Number.isFinite(retryAfter) && retryAfter > 0 ? retryAfter * 1000 : 2 ** attempt * 250
    await sleep(delay, signal)
  }
}

/**
 * Slices, hashes, and uploads one file.
 *
 * Strictly serial: Telegram's guidance is one message per second per chat, and
 * with a single storage channel parallel chunks would only earn 429s. The
 * whole-file hash is computed from the same slices that are uploaded, so a
 * multi-gigabyte file never has to be held in memory at once — and skipped
 * (already-received) chunks are still read and hashed, because the hash covers
 * the file rather than the transfer.
 */
export async function uploadFile(
  file: File,
  options: {
    parentId?: string | null
    onProgress?: (progress: UploadProgress) => void
    signal?: AbortSignal
  } = {},
): Promise<{ nodeId: string }> {
  const initResponse = await fetch("/api/upload/init", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      name: file.name,
      size: file.size,
      mimeType: file.type || null,
      parentId: options.parentId ?? null,
    }),
    signal: options.signal,
  })
  if (!initResponse.ok) throw await failure(initResponse)

  const session = (await initResponse.json()) as UploadInitResponse
  const already = new Set(session.receivedIndices)
  const hasher = sha256.create()
  let uploadedBytes = 0

  for (let index = 0; index < session.totalChunks; index++) {
    options.signal?.throwIfAborted()

    const start = index * CHUNK_SIZE
    const slice = file.slice(start, Math.min(start + CHUNK_SIZE, file.size))
    const buffer = await slice.arrayBuffer()
    const bytes = new Uint8Array(buffer)
    hasher.update(bytes)

    if (!already.has(index)) {
      await postChunk(session.sessionId, index, buffer, bytesToHex(sha256(bytes)), options.signal)
    }

    uploadedBytes += buffer.byteLength
    options.onProgress?.({
      index,
      totalChunks: session.totalChunks,
      uploadedBytes,
      totalBytes: file.size,
    })
  }

  // A zero-chunk (empty) file never enters the loop, so report progress once
  // here rather than leaving the caller stuck at 0%.
  if (session.totalChunks === 0) {
    options.onProgress?.({ index: 0, totalChunks: 0, uploadedBytes: 0, totalBytes: 0 })
  }

  const completeResponse = await fetch("/api/upload/complete", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ sessionId: session.sessionId, sha256: bytesToHex(hasher.digest()) }),
    signal: options.signal,
  })
  if (!completeResponse.ok) throw await failure(completeResponse)

  return { nodeId: session.nodeId }
}
