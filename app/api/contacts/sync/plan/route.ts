import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { MAX_PLAN_ENTRIES, planSync } from "@/lib/contacts/sync"

export const runtime = "nodejs"

/**
 * `"${deviceId}:${lookupKey}"`. A contact aggregated from several accounts
 * (Google, a SIM, WhatsApp, …) produces an Android lookup key that is a
 * concatenation of one segment per merged raw contact — 300 was measured
 * against short examples, not real phones, and a heavily-merged contact on a
 * real device has been observed producing a lookup key alone past 300 chars
 * (well past it once the 36-char device UUID and colon are added). 600 is
 * bounded, so one request still cannot ask Postgres to match megabytes of
 * text, but with real headroom above what a real address book produces.
 */
const sourceKey = z.string().min(1).max(600)

export const planBody = z.object({
  entries: z
    .array(z.object({ sourceKey, sourceHash: z.string().min(1).max(200) }))
    .max(MAX_PLAN_ENTRIES),
})

/**
 * The first half of a sync: the phone says what it has and what each contact
 * hashes to, and the server answers with only the keys it needs in full.
 *
 * This is what keeps a routine sync nearly free — an unchanged address book is
 * one small request and zero writes. It is the same shape as `BackupIndex` on
 * the phone: ask what is already there, then send the difference.
 *
 * Not quite read-only: a contact the server holds under an old key but the
 * same hash is re-linked to the new key here (`adopted`), which is what stops
 * a reinstall from re-uploading — and duplicating — the whole address book.
 *
 * There is no `deviceId` field, despite the phone having one: it is already
 * embedded in every `sourceKey`, and a second copy would be a value the server
 * could disagree with.
 */
export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const parsed = planBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  const { stale, adopted } = await planSync(session.user.id, parsed.data.entries)
  return Response.json({ stale, adopted })
}
