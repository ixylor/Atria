import { sha256 } from "@noble/hashes/sha2.js"
import { bytesToHex } from "@noble/hashes/utils.js"
import { totalChunksFor } from "@/lib/upload/rules"

export class DownloadFailedError extends Error {
  readonly code: string

  constructor(code: string, message?: string) {
    super(message ?? `download failed: ${code}`)
    this.name = "DownloadFailedError"
    this.code = code
  }
}

export type DownloadProgress = {
  index: number
  totalChunks: number
  downloadedBytes: number
  totalBytes: number
}

export type DownloadTarget = {
  id: string
  name: string
  size: number
  /** Null for a node stored before whole-file hashing existed. */
  sha256: string | null
}

/**
 * Assembling in memory means holding the whole file at once, so anything past
 * this deserves a confirmation from the user rather than a silent tab crash.
 * The streaming alternatives (File System Access, Service Worker) are
 * deliberately deferred.
 */
export const LARGE_DOWNLOAD_WARN_BYTES = 100 * 1024 * 1024

async function failure(response: Response): Promise<DownloadFailedError> {
  const body = (await response.json().catch(() => ({}))) as { error?: string }
  return new DownloadFailedError(body.error ?? `http-${response.status}`)
}

/**
 * Fetches every chunk of one file and reassembles it.
 *
 * Strictly serial, for the same reason the upload is: one storage channel and
 * Telegram's one-message-per-second guidance mean parallel requests would only
 * earn 429s.
 *
 * The chunk count is derived rather than fetched — `CHUNK_SIZE` is fixed, so a
 * manifest endpoint would be a second source of truth for one number.
 */
export async function downloadFile(
  target: DownloadTarget,
  options: {
    onProgress?: (progress: DownloadProgress) => void
    signal?: AbortSignal
    /**
     * Where one chunk lives. Defaults to the owner-scoped endpoint; the public
     * share page passes a token-scoped path so a viewer with no session
     * reassembles through exactly this loop rather than a second copy of it.
     */
    chunkUrl?: (nodeId: string, index: number) => string
  } = {},
): Promise<Blob> {
  options.signal?.throwIfAborted()

  const totalChunks = totalChunksFor(target.size)
  const parts: Uint8Array[] = []
  const hasher = sha256.create()
  let downloadedBytes = 0

  for (let index = 0; index < totalChunks; index++) {
    options.signal?.throwIfAborted()

    const url =
      options.chunkUrl?.(target.id, index) ?? `/api/files/${target.id}/chunk/${index}`
    const response = await fetch(url, { signal: options.signal })
    if (!response.ok) throw await failure(response)

    const bytes = new Uint8Array(await response.arrayBuffer())
    hasher.update(bytes)
    parts.push(bytes)

    downloadedBytes += bytes.byteLength
    options.onProgress?.({ index, totalChunks, downloadedBytes, totalBytes: target.size })
  }

  // Verifies the reassembly, not the transport: the server already checked
  // each chunk against its own digest, so a mismatch here means the pieces
  // were combined wrongly.
  if (target.sha256 && bytesToHex(hasher.digest()) !== target.sha256) {
    throw new DownloadFailedError("hash-mismatch")
  }

  return new Blob(parts as BlobPart[], { type: "application/octet-stream" })
}

/**
 * Hands a Blob to the browser as a download. Split from `downloadFile` so the
 * transport above stays testable outside a DOM.
 */
export function saveBlob(blob: Blob, name: string): void {
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement("a")
  anchor.href = url
  anchor.download = name
  anchor.click()
  // Revoking synchronously can cancel the download in some browsers; one turn
  // of the event loop is enough for the click to have been taken.
  setTimeout(() => URL.revokeObjectURL(url), 0)
}
