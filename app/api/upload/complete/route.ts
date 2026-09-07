import { getApiSession } from "@/lib/auth/session"
import { uploadCompleteSchema } from "@/lib/upload/contracts"
import { finalise, loadSessionContext, summariseChunks } from "./repository"

export const runtime = "nodejs"

/**
 * The gate that makes a file visible. Nothing else flips `status` to `ready`,
 * so a half-uploaded file can never appear in a listing.
 */
export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  let raw: unknown
  try {
    raw = await request.json()
  } catch {
    return Response.json({ error: "invalid-json" }, { status: 400 })
  }

  const parsed = uploadCompleteSchema.safeParse(raw)
  if (!parsed.success) {
    return Response.json({ error: "invalid-request", issues: parsed.error.issues }, { status: 400 })
  }

  const context = await loadSessionContext(parsed.data.sessionId)
  if (!context || context.ownerId !== session.user.id) {
    return Response.json({ error: "session-not-found" }, { status: 404 })
  }

  // A client that retries `complete` after a dropped response must get the
  // same answer, not a conflict.
  if (context.status === "completed" && context.nodeStatus === "ready") {
    return Response.json({ nodeId: context.nodeId, status: "ready" })
  }
  if (context.status !== "active") {
    return Response.json({ error: "session-not-active" }, { status: 409 })
  }

  const { indices, totalBytes } = await summariseChunks(context.nodeId)
  const stored = new Set(indices)
  const missing = Array.from({ length: context.totalChunks }, (_, i) => i).filter(
    (i) => !stored.has(i),
  )
  if (missing.length > 0) {
    return Response.json({ error: "missing-chunks", missing }, { status: 409 })
  }

  // Every index present but the bytes not adding up means a chunk was stored
  // under the wrong index. Better to refuse than to publish a corrupt file.
  if (totalBytes !== context.size) {
    return Response.json(
      { error: "size-mismatch", expected: context.size, stored: totalBytes },
      { status: 409 },
    )
  }

  await finalise({
    nodeId: context.nodeId,
    sessionId: context.sessionId,
    sha256: parsed.data.sha256,
    size: context.size,
  })

  return Response.json({ nodeId: context.nodeId, status: "ready" })
}
