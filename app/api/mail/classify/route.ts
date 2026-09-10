import { getApiSession } from "@/lib/auth/session"
import { CLASSIFY_BATCH_SIZE, classifyBatch } from "@/lib/mail/classify"
import { applyClassifications, countUnclassified, unclassifiedMessages } from "@/lib/mail/repository"

export const runtime = "nodejs"
export const maxDuration = 60

/**
 * Classifies one batch of unclassified messages.
 *
 * One batch per call, for the same reason sync does one page per call: a
 * serverless invocation has a time limit. The caller repeats while `done` is
 * false.
 *
 * A failure writes nothing and the rows stay unclassified, which is the
 * entire retry mechanism — no job table, no backoff column.
 */
export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const ownerId = session.user.id
  const candidates = await unclassifiedMessages(ownerId, CLASSIFY_BATCH_SIZE)

  if (candidates.length === 0) {
    return Response.json({ classified: 0, remaining: 0, done: true })
  }

  try {
    const classified = await applyClassifications(ownerId, await classifyBatch(candidates))
    const remaining = await countUnclassified(ownerId)

    return Response.json({ classified, remaining, done: remaining === 0 })
  } catch (cause) {
    // 503, not 500: nothing is wrong with the request, and the client should
    // come back rather than treat the batch as poisoned.
    return Response.json(
      {
        error: "classification-failed",
        detail: cause instanceof Error ? cause.message : String(cause),
        done: false,
      },
      { status: 503 },
    )
  }
}
