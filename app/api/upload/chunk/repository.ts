import { and, eq } from "drizzle-orm"
import { db } from "@/lib/db"
import { chunk, node, uploadSession } from "@/lib/db/schema"

export type SessionContext = {
  sessionId: string
  nodeId: string
  ownerId: string
  name: string
  size: number
  totalChunks: number
  status: "active" | "completed" | "aborted"
  expiresAt: Date
}

/**
 * One join, because this is the hot path: it runs once per 4 MiB, and every
 * extra round trip to Neon is paid on every chunk.
 */
export async function loadSessionContext(sessionId: string): Promise<SessionContext | null> {
  const rows = await db
    .select({
      sessionId: uploadSession.id,
      nodeId: uploadSession.nodeId,
      ownerId: uploadSession.ownerId,
      totalChunks: uploadSession.totalChunks,
      status: uploadSession.status,
      expiresAt: uploadSession.expiresAt,
      name: node.name,
      size: node.size,
    })
    .from(uploadSession)
    .innerJoin(node, eq(node.id, uploadSession.nodeId))
    .where(eq(uploadSession.id, sessionId))
    .limit(1)
  return rows[0] ?? null
}

export async function findChunk(
  nodeId: string,
  index: number,
): Promise<{ id: string; sizeBytes: number } | null> {
  const rows = await db
    .select({ id: chunk.id, sizeBytes: chunk.sizeBytes })
    .from(chunk)
    .where(and(eq(chunk.nodeId, nodeId), eq(chunk.index, index)))
    .limit(1)
  return rows[0] ?? null
}

export type InsertChunkInput = {
  nodeId: string
  index: number
  sizeBytes: number
  chatId: string
  messageId: number
  fileUniqueId: string
  fileId: string | null
  sha256: string
}

export async function insertChunk(input: InsertChunkInput): Promise<void> {
  // A concurrent duplicate has already sent its own copy to Telegram; losing
  // the race means an inert extra message in the channel, not a corrupt file.
  await db.insert(chunk).values(input).onConflictDoNothing()
}
