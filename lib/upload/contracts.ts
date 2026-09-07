import { z } from "zod"
import { MAX_FILE_SIZE, nodeNameSchema } from "./rules"

export const uploadInitSchema = z.object({
  name: nodeNameSchema,
  size: z.number().int().min(0).max(MAX_FILE_SIZE),
  mimeType: z.string().max(255).nullish(),
  parentId: z.uuid().nullish(),
})
export type UploadInitRequest = z.infer<typeof uploadInitSchema>

export type UploadInitResponse = {
  sessionId: string
  nodeId: string
  chunkSize: number
  totalChunks: number
  /** Indices already stored, so an interrupted upload skips them. */
  receivedIndices: number[]
}

export const uploadCompleteSchema = z.object({
  sessionId: z.uuid(),
  // Lowercase hex, 32 bytes. The client computes it while slicing.
  sha256: z.string().regex(/^[0-9a-f]{64}$/, "sha256 must be 64 lowercase hex characters"),
})
export type UploadCompleteRequest = z.infer<typeof uploadCompleteSchema>

export type UploadChunkResponse = {
  index: number
  sizeBytes: number
  /** True when the index was already present and no Telegram call was made. */
  deduplicated: boolean
}
