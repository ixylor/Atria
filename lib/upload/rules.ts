import { z } from "zod"

/**
 * 4 MiB. This single number has to satisfy three ceilings at once: Vercel's
 * ~4.5 MB request body cap on the way in, Telegram's 20 MB `getFile` limit on
 * the way out, and Telegram's 50 MB `sendDocument` limit. Changing it changes
 * the meaning of every existing `chunk` row, so it is not configurable.
 */
export const CHUNK_SIZE = 4 * 1024 * 1024

/**
 * A ceiling on chunk count, not on ambition. One message per second per
 * destination chat is Telegram's guidance, so 1024 chunks is already a
 * ~17-minute upload; beyond that the honest answer is more storage channels,
 * not a bigger session. Raising it is a one-line change once `storage_channel`
 * has more rows.
 */
export const MAX_TOTAL_CHUNKS = 1024
export const MAX_FILE_SIZE = CHUNK_SIZE * MAX_TOTAL_CHUNKS

/** Long enough to survive an overnight pause; short enough to be swept. */
export const UPLOAD_SESSION_TTL_MS = 24 * 60 * 60 * 1000

export function totalChunksFor(size: number): number {
  if (!Number.isInteger(size) || size < 0) {
    throw new RangeError(`size must be a non-negative integer, got ${size}`)
  }
  if (size > MAX_FILE_SIZE) {
    throw new RangeError(`file is too large: ${size} bytes exceeds ${MAX_FILE_SIZE}`)
  }
  // An empty file needs zero chunks, not one empty chunk — Telegram rejects a
  // zero-byte document, so `complete` finalises it with no chunks at all.
  return Math.ceil(size / CHUNK_SIZE)
}

export function expectedChunkLength(size: number, index: number): number {
  const total = totalChunksFor(size)
  if (!Number.isInteger(index) || index < 0 || index >= total) {
    throw new RangeError(`chunk index ${index} out of range for ${total} chunks`)
  }
  return Math.min(CHUNK_SIZE, size - index * CHUNK_SIZE)
}

// Path separators would let a name imply a hierarchy the node tree does not
// have; control characters and the dot names break the unique-sibling index in
// ways that are hard to see in a UI.
const FORBIDDEN_IN_NAME = /[/\\\x00-\x1f\x7f]/

export const nodeNameSchema = z
  .string()
  .trim()
  .min(1, "name is required")
  .max(255, "name may be at most 255 characters")
  .refine((name) => !FORBIDDEN_IN_NAME.test(name), {
    message: "name may not contain slashes or control characters",
  })
  .refine((name) => name !== "." && name !== "..", {
    message: "name may not be . or ..",
  })

/**
 * A preview exists to make a grid tile cheap, so its size is a product
 * decision rather than a platform limit: 100 KB keeps a screenful of tiles to
 * a couple of megabytes, and one Telegram message per tile instead of a
 * multi-megabyte original.
 */
export const MAX_PREVIEW_BYTES = 100 * 1024

/** Long-edge cap. Large enough for a retina grid tile, small enough to stay under the byte cap. */
export const PREVIEW_MAX_EDGE = 512
