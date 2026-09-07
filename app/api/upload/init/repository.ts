import { and, asc, eq, isNull } from "drizzle-orm"
import { db } from "@/lib/db"
import { chunk, node, uploadSession } from "@/lib/db/schema"
import { UPLOAD_SESSION_TTL_MS } from "@/lib/upload/rules"

export type LiveSibling = { id: string; status: "pending" | "ready"; size: number }

function parentMatches(parentId: string | null) {
  return parentId === null ? isNull(node.parentId) : eq(node.parentId, parentId)
}

export async function findLiveSibling(
  ownerId: string,
  parentId: string | null,
  name: string,
): Promise<LiveSibling | null> {
  const rows = await db
    .select({ id: node.id, status: node.status, size: node.size })
    .from(node)
    .where(
      and(
        eq(node.ownerId, ownerId),
        parentMatches(parentId),
        eq(node.name, name),
        isNull(node.deletedAt),
      ),
    )
    .limit(1)
  return rows[0] ?? null
}

export async function findParent(ownerId: string, parentId: string): Promise<{ id: string } | null> {
  const rows = await db
    .select({ id: node.id })
    .from(node)
    .where(
      and(
        eq(node.id, parentId),
        eq(node.ownerId, ownerId),
        eq(node.kind, "folder"),
        isNull(node.deletedAt),
      ),
    )
    .limit(1)
  return rows[0] ?? null
}

export async function findActiveSession(
  nodeId: string,
): Promise<{ id: string; totalChunks: number } | null> {
  const rows = await db
    .select({
      id: uploadSession.id,
      totalChunks: uploadSession.totalChunks,
      expiresAt: uploadSession.expiresAt,
    })
    .from(uploadSession)
    .where(and(eq(uploadSession.nodeId, nodeId), eq(uploadSession.status, "active")))
    .limit(1)
  const row = rows[0]
  if (!row || row.expiresAt.getTime() <= Date.now()) return null
  return { id: row.id, totalChunks: row.totalChunks }
}

export async function listChunkIndices(nodeId: string): Promise<number[]> {
  const rows = await db
    .select({ index: chunk.index })
    .from(chunk)
    .where(eq(chunk.nodeId, nodeId))
    .orderBy(asc(chunk.index))
  return rows.map((r) => r.index)
}

export type CreateInput = {
  nodeId: string
  sessionId: string
  ownerId: string
  parentId: string | null
  name: string
  size: number
  mimeType: string | null
  chunkSize: number
  totalChunks: number
}

export async function createNodeAndSession(
  input: CreateInput,
): Promise<{ nodeId: string; sessionId: string }> {
  // Ids are generated up front so both inserts can go in one `batch`, which
  // Neon's HTTP driver runs as a single transaction. An interactive
  // transaction is not available over HTTP.
  await db.batch([
    db.insert(node).values({
      id: input.nodeId,
      ownerId: input.ownerId,
      parentId: input.parentId,
      kind: "file",
      name: input.name,
      mimeType: input.mimeType,
      size: input.size,
      status: "pending",
    }),
    db.insert(uploadSession).values({
      id: input.sessionId,
      nodeId: input.nodeId,
      ownerId: input.ownerId,
      chunkSize: input.chunkSize,
      totalChunks: input.totalChunks,
      expiresAt: new Date(Date.now() + UPLOAD_SESSION_TTL_MS),
    }),
  ])
  return { nodeId: input.nodeId, sessionId: input.sessionId }
}

export type ReplaceInput = {
  nodeId: string
  sessionId: string
  ownerId: string
  size: number
  mimeType: string | null
  chunkSize: number
  totalChunks: number
  /** True when the pending node described a different file and its chunks are junk. */
  discardChunks: boolean
}

export async function replaceSession(input: ReplaceInput): Promise<{ sessionId: string }> {
  const abortOld = db
    .update(uploadSession)
    .set({ status: "aborted" as const })
    .where(and(eq(uploadSession.nodeId, input.nodeId), eq(uploadSession.status, "active")))

  const resizeNode = db
    .update(node)
    .set({ size: input.size, mimeType: input.mimeType, updatedAt: new Date() })
    .where(eq(node.id, input.nodeId))

  const insertSession = db.insert(uploadSession).values({
    id: input.sessionId,
    nodeId: input.nodeId,
    ownerId: input.ownerId,
    chunkSize: input.chunkSize,
    totalChunks: input.totalChunks,
    expiresAt: new Date(Date.now() + UPLOAD_SESSION_TTL_MS),
  })

  if (input.discardChunks) {
    await db.batch([
      db.delete(chunk).where(eq(chunk.nodeId, input.nodeId)),
      abortOld,
      resizeNode,
      insertSession,
    ])
  } else {
    await db.batch([abortOld, resizeNode, insertSession])
  }

  return { sessionId: input.sessionId }
}
