import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { providerFor } from "@/lib/mail/gmail"
import { getMessage, setRead, syncableAccounts } from "@/lib/mail/repository"

export const runtime = "nodejs"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

export async function GET(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const message = await getMessage(session.user.id, id)
  if (!message) return notFound()

  return Response.json({ message })
}

const patchBody = z.object({ isRead: z.boolean() })

/**
 * Marks a message read or unread, here and at the provider.
 *
 * The local write is what the client is waiting on, so it happens first and
 * decides the response. Pushing the same change to Gmail is best-effort: if
 * it fails, Atria and Gmail disagree about one message until the next
 * incremental sync notices, which is a far better outcome than refusing to
 * mark it read at all.
 */
export async function PATCH(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const parsed = patchBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "bad-request" }, { status: 400 })

  const message = await getMessage(session.user.id, id)
  if (!message) return notFound()

  const updated = await setRead(session.user.id, id, parsed.data.isRead)
  if (!updated) return notFound()

  let syncedToProvider = false
  try {
    const [account] = await syncableAccounts(session.user.id, message.accountId)
    if (account) {
      await providerFor(account.provider).markRead(
        account,
        message.providerMessageId,
        parsed.data.isRead,
      )
      syncedToProvider = true
    }
  } catch {
    // Deliberately swallowed — see the note above.
  }

  return Response.json({ isRead: parsed.data.isRead, syncedToProvider })
}
