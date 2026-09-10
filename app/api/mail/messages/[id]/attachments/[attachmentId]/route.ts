import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { providerFor } from "@/lib/mail/gmail"
import { ProviderError } from "@/lib/mail/provider"
import { getMessage, getProviderAttachmentId, syncableAccounts } from "@/lib/mail/repository"

export const runtime = "nodejs"
export const maxDuration = 60

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

/**
 * Streams one attachment, fetched from the provider on demand.
 *
 * Nothing is stored: copying every newsletter image into the Telegram channel
 * would make syncs slow and the channel useless. Pinning an attachment into
 * Atria's own storage is a later, deliberate action.
 */
export async function GET(
  request: Request,
  context: { params: Promise<{ id: string; attachmentId: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id, attachmentId } = await context.params
  if (!z.uuid().safeParse(id).success || !z.uuid().safeParse(attachmentId).success) return notFound()

  const message = await getMessage(session.user.id, id)
  if (!message) return notFound()

  // The row is what authorises the fetch: an attachment id from another
  // message, or from another owner's, is simply not in this list.
  const attachment = message.attachments.find((candidate) => candidate.id === attachmentId)
  if (!attachment) return notFound()

  const [account] = await syncableAccounts(session.user.id, message.accountId)
  if (!account) {
    // The mailbox is disconnected or needs reauth, so there is no live
    // credential to fetch bytes with. The metadata still lists it.
    return Response.json({ error: "account-unavailable" }, { status: 409 })
  }

  // The provider's own id, which the detail response deliberately does not
  // expose — clients address attachments by Atria's uuid.
  const providerAttachmentId = await getProviderAttachmentId(message.id, attachmentId)
  if (!providerAttachmentId) return notFound()

  try {
    const { body } = await providerFor(account.provider).fetchAttachment(
      account,
      message.providerMessageId,
      providerAttachmentId,
    )

    return new Response(body as BodyInit, {
      headers: {
        "content-type": attachment.mimeType ?? "application/octet-stream",
        // `attachment` rather than inline: this is someone's mail, and
        // rendering an arbitrary sender's HTML or SVG on Atria's own origin
        // would hand them the session cookie.
        "content-disposition": `attachment; filename="${encodeURIComponent(attachment.filename)}"`,
        "cache-control": "private, no-store",
      },
    })
  } catch (cause) {
    if (cause instanceof ProviderError) {
      return Response.json({ error: "fetch-failed", detail: cause.message }, { status: 502 })
    }
    throw cause
  }
}
