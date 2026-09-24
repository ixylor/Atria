import { getApiSession } from "@/lib/auth/session"
import { findDuplicates, removeDuplicates, type DuplicateCandidate } from "@/lib/contacts/duplicates"

export const runtime = "nodejs"

/** What a row on the phone needs, and nothing it would have to be trusted with. */
function summary(row: DuplicateCandidate) {
  return { id: row.id, displayName: row.displayName, phone: row.phones[0] ?? null }
}

/**
 * The same person stored more than once: one copy that would be kept, and the
 * copies that would go. A preview, so the phone can say what "Remove
 * duplicates" is about to do before the owner agrees to it.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const groups = await findDuplicates(session.user.id)

  return Response.json({
    groups: groups.map((group) => ({
      keep: summary(group.keep),
      remove: group.remove.map(summary),
    })),
    removable: groups.reduce((sum, group) => sum + group.remove.length, 0),
  })
}

/**
 * Removes every duplicate found at the moment of the call.
 *
 * Recomputed here rather than taking ids from the client, so a preview gone
 * stale — a contact edited since, or another device's sync — can never delete
 * a contact that is no longer a duplicate.
 */
export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  return Response.json(await removeDuplicates(session.user.id))
}
