import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { MAX_SYNC_BATCH, upsertSyncedContacts, type SyncedContact } from "@/lib/contacts/sync"
import { contactBody, toContactInput } from "../route"

export const runtime = "nodejs"

export const syncBody = z.object({
  contacts: z
    .array(
      contactBody.extend({
        // See the matching bound in `sync/plan/route.ts` for why this is 600,
        // not a shorter, tidier-looking number: a real, heavily-merged phone
        // contact has been observed producing a source key past 300 chars.
        sourceKey: z.string().min(1).max(600),
        sourceHash: z.string().min(1).max(200),
      }),
    )
    .max(MAX_SYNC_BATCH),
})

/**
 * The second half of a sync: full bodies for the keys `plan` asked for.
 *
 * Upserts on `sourceKey`, so a batch the phone gave up on and sent again
 * updates rather than duplicating — which is what makes a failed batch safe to
 * simply retry.
 *
 * A contact with nothing to name it after is skipped rather than failing the
 * batch. Phones do accumulate genuinely empty rows, and refusing eight hundred
 * contacts because one of them is blank would leave the phone with no way
 * forward at all. The count comes back so the client can say so if it wants.
 *
 * Nothing here can touch a contact created in Atria: those have a null
 * `sourceKey` and are matched by nothing.
 */
export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const parsed = syncBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  const contacts: SyncedContact[] = []
  let skipped = 0

  for (const row of parsed.data.contacts) {
    const input = toContactInput(row)
    if (input === null) {
      skipped += 1
      continue
    }
    contacts.push({ ...input, sourceKey: row.sourceKey, sourceHash: row.sourceHash })
  }

  const { created, updated, alreadyBackedUp, deleted } = await upsertSyncedContacts(
    session.user.id,
    contacts,
  )

  // A contact deleted in Atria is skipped too, from the phone's point of view:
  // it was sent and deliberately not stored.
  return Response.json({ created, updated, alreadyBackedUp, skipped: skipped + deleted })
}
