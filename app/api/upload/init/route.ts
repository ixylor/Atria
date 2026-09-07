import { getApiSession } from "@/lib/auth/session"
import { uploadInitSchema, type UploadInitResponse } from "@/lib/upload/contracts"
import { CHUNK_SIZE, totalChunksFor } from "@/lib/upload/rules"
import {
  createNodeAndSession,
  findActiveSession,
  findLiveSibling,
  findParent,
  listChunkIndices,
  replaceSession,
} from "./repository"

export const runtime = "nodejs"

/**
 * Creates — or resumes — an upload. Resume is not a nicety here: the unique
 * index on (ownerId, parentId, name) where deletedAt is null means a leftover
 * `pending` node would otherwise block the same filename forever, so a retry
 * has to adopt it.
 */
export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })
  const ownerId = session.user.id

  let raw: unknown
  try {
    raw = await request.json()
  } catch {
    return Response.json({ error: "invalid-json" }, { status: 400 })
  }

  const parsed = uploadInitSchema.safeParse(raw)
  if (!parsed.success) {
    return Response.json({ error: "invalid-request", issues: parsed.error.issues }, { status: 400 })
  }

  const { name, size } = parsed.data
  const mimeType = parsed.data.mimeType ?? null
  const parentId = parsed.data.parentId ?? null
  const totalChunks = totalChunksFor(size)

  if (parentId !== null && !(await findParent(ownerId, parentId))) {
    return Response.json({ error: "parent-not-found" }, { status: 404 })
  }

  const sibling = await findLiveSibling(ownerId, parentId, name)

  if (sibling?.status === "ready") {
    return Response.json({ error: "name-taken" }, { status: 409 })
  }

  if (sibling) {
    // Same name, still pending: adopt it. Chunks already stored stay valid
    // only if the retry describes the same file.
    const sameFile = sibling.size === size
    const active = sameFile ? await findActiveSession(sibling.id) : null

    if (active) {
      return Response.json({
        sessionId: active.id,
        nodeId: sibling.id,
        chunkSize: CHUNK_SIZE,
        totalChunks: active.totalChunks,
        receivedIndices: await listChunkIndices(sibling.id),
      } satisfies UploadInitResponse)
    }

    const { sessionId } = await replaceSession({
      nodeId: sibling.id,
      sessionId: crypto.randomUUID(),
      ownerId,
      size,
      mimeType,
      chunkSize: CHUNK_SIZE,
      totalChunks,
      discardChunks: !sameFile,
    })

    return Response.json({
      sessionId,
      nodeId: sibling.id,
      chunkSize: CHUNK_SIZE,
      totalChunks,
      receivedIndices: sameFile ? await listChunkIndices(sibling.id) : [],
    } satisfies UploadInitResponse)
  }

  const created = await createNodeAndSession({
    nodeId: crypto.randomUUID(),
    sessionId: crypto.randomUUID(),
    ownerId,
    parentId,
    name,
    size,
    mimeType,
    chunkSize: CHUNK_SIZE,
    totalChunks,
  })

  return Response.json({
    sessionId: created.sessionId,
    nodeId: created.nodeId,
    chunkSize: CHUNK_SIZE,
    totalChunks,
    receivedIndices: [],
  } satisfies UploadInitResponse)
}
