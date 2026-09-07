import { and, eq, isNull } from "drizzle-orm"
import { db } from "@/lib/db"
import { chunk, node } from "@/lib/db/schema"

export type ChunkPointer = {
  ownerId: string
  nodeSize: number
  nodeStatus: "pending" | "ready"
  chunkId: string
  chatId: string
  messageId: number
  fileId: string | null
  sha256: string
}

/**
 * One join: authorisation and the byte pointer are both needed on every
 * request, and a download issues one request per 4 MiB.
 */
export async function loadChunkPointer(
  nodeId: string,
  index: number,
): Promise<ChunkPointer | null> {
  const rows = await db
    .select({
      ownerId: node.ownerId,
      nodeSize: node.size,
      nodeStatus: node.status,
      chunkId: chunk.id,
      chatId: chunk.chatId,
      messageId: chunk.messageId,
      fileId: chunk.fileId,
      sha256: chunk.sha256,
    })
    .from(chunk)
    .innerJoin(node, eq(node.id, chunk.nodeId))
    .where(and(eq(chunk.nodeId, nodeId), eq(chunk.index, index), isNull(node.deletedAt)))
    .limit(1)
  return rows[0] ?? null
}

/** Refreshes the `file_id` cache after a rebuild. Never touches the pointer. */
export async function persistChunkFileId(chunkId: string, fileId: string): Promise<void> {
  await db.update(chunk).set({ fileId }).where(eq(chunk.id, chunkId))
}
