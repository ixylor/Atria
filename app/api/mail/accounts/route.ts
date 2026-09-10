import { getApiSession } from "@/lib/auth/session"
import { listAccounts } from "@/lib/mail/repository"

export const runtime = "nodejs"

/**
 * The connected mailboxes. Tokens are never in the response — the client only
 * needs to know a mailbox exists and whether it still works.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  return Response.json({ accounts: await listAccounts(session.user.id) })
}
