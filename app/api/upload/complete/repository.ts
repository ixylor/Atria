import { asc, eq } from "drizzle-orm"
import { db } from "@/lib/db"
import { chunk, node, uploadSession } from "@/lib/db/schema"

export type CompleteContext = {
  sessionId: string
  nodeId: string
  ownerId: string
  size: number
  totalChunks: number
  status: "active" | "completed" | "aborted"
  nodeStatus: "pending" | "ready"
}

/**
 * Declared here rather than shared with the chunk endpoint's near-identical
 * query: the two need different columns, and sharing one would couple the hot
 * path to this one.
 */
export async function loadSessionContext(sessionId: string): Promise<CompleteContext | null> {
  const rows = await db
    .select({
      sessionId: uploadSession.id,
      nodeId: uploadSession.nodeId,
      ownerId: uploadSession.ownerId,
      totalChunks: uploadSession.totalChunks,
      status: uploadSession.status,
      size: node.size,
      nodeStatus: node.status,
    })
    .from(uploadSession)
    .innerJoin(node, eq(node.id, uploadSession.nodeId))
    .where(eq(uploadSession.id, sessionId))
    .limit(1)
  return rows[0] ?? null
}

export async function summariseChunks(
  nodeId: string,
): Promise<{ indices: number[]; totalBytes: number }> {
  const rows = await db
    .select({ index: chunk.index, sizeBytes: chunk.sizeBytes })
    .from(chunk)
    .where(eq(chunk.nodeId, nodeId))
    .orderBy(asc(chunk.index))
  return {
    indices: rows.map((r) => r.index),
    totalBytes: rows.reduce((sum, r) => sum + r.sizeBytes, 0),
  }
}

export async function finalise(input: {
  nodeId: string
  sessionId: string
  sha256: string
  size: number
}): Promise<void> {
  await db.batch([
    db
      .update(node)
      .set({ status: "ready", sha256: input.sha256, size: input.size, updatedAt: new Date() })
      .where(eq(node.id, input.nodeId)),
    db
      .update(uploadSession)
      .set({ status: "completed" })
      .where(eq(uploadSession.id, input.sessionId)),
  ])
}
