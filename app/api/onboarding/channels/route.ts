import { getApiSession } from "@/lib/auth/session"
import {
  findChannelOwner,
  listOwnedChannels,
  upsertOwnedChannel,
  type OwnedChannel,
} from "@/lib/onboarding/repository"
import { verifyChannel } from "@/lib/onboarding/verify-channel"

export const runtime = "nodejs"

export type ChannelListResponse = { channels: OwnedChannel[] }
export type ChannelClaimResponse = { channel: OwnedChannel }

export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const channels = await listOwnedChannels(session.user.id)

  return Response.json({ channels } satisfies ChannelListResponse)
}

/**
 * The manual half of channel discovery. It exists because the Bot API has no
 * method to list the chats a bot belongs to: the webhook only ever hears about
 * a channel at the moment the bot is added, so a user who added the bot before
 * signing up, or whose update was lost, needs a way to name the channel by
 * hand.
 */
export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  let chat: unknown
  try {
    chat = ((await request.json()) as { chat?: unknown }).chat
  } catch {
    chat = undefined
  }
  if (typeof chat !== "string" || chat.trim() === "") {
    return Response.json({ error: "chat-required" }, { status: 400 })
  }

  const verified = await verifyChannel(chat.trim())
  if (!verified.ok) {
    const status = verified.reason === "telegram-unreachable" ? 502 : 400
    return Response.json({ error: verified.reason }, { status })
  }

  // Checked after verification so a caller cannot use this endpoint to probe
  // which chat ids other users have claimed: an id they cannot reach through
  // the bot never gets as far as this answer.
  // A null owner — one of the operator's pre-onboarding rows — is refused too:
  // those channels must stay out of every user's hands, not become claimable.
  const owner = await findChannelOwner(verified.chatId)
  if (owner !== undefined && owner !== session.user.id) {
    return Response.json({ error: "already-claimed" }, { status: 409 })
  }

  const channel = await upsertOwnedChannel({
    ownerId: session.user.id,
    chatId: verified.chatId,
    title: verified.title,
  })

  return Response.json({ channel } satisfies ChannelClaimResponse)
}
