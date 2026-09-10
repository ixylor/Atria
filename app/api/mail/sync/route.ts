import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { providerFor } from "@/lib/mail/gmail"
import { syncAll } from "@/lib/mail/sync"

export const runtime = "nodejs"
// A page is fifty-one Gmail requests; the default fifteen seconds is not
// enough, and being cut off mid-page costs the page.
export const maxDuration = 60

const body = z.object({ accountId: z.uuid().optional() }).default({})

/**
 * One page of ingest per account. No classification happens here — that is
 * `/api/mail/classify`, so that an Azure outage cannot fail an ingest that
 * already worked.
 *
 * The caller repeats the request while `done` is false.
 */
export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const raw = await request.json().catch(() => ({}))
  const parsed = body.safeParse(raw)
  if (!parsed.success) return Response.json({ error: "bad-request" }, { status: 400 })

  const result = await syncAll(session.user.id, providerFor, parsed.data.accountId)

  // 200 even when an account failed. The sweep itself succeeded, and the
  // per-account outcomes say what happened; a 500 here would tell a client
  // with three healthy mailboxes and one dead one that nothing worked.
  const retryAfter = result.accounts
    .map((account) => account.retryAfterSeconds)
    .filter((seconds): seconds is number => typeof seconds === "number")
    .sort((a, b) => b - a)[0]

  return Response.json(result, {
    headers: retryAfter ? { "retry-after": String(retryAfter) } : undefined,
  })
}
