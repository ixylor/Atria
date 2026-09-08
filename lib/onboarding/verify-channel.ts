import { getChat, getChatMember, getMe, TelegramError } from "@/lib/telegram/client"

export type ChannelVerification =
  | { ok: true; chatId: string; title: string | null }
  | { ok: false; reason: "not-a-channel" | "bot-not-admin" | "telegram-unreachable" }

/**
 * Only an administrator that may post can be used for storage, and a creator is
 * not a status a bot can ever hold — so `administrator` plus the post right is
 * the whole rule. Telegram omits `can_post_messages` on non-channel chats,
 * which is fine: those never reach here.
 */
function canStoreChunks(member: { status: string; can_post_messages?: boolean }): boolean {
  return member.status === "administrator" && member.can_post_messages === true
}

/**
 * Maps a Telegram failure onto the contract's two client-fixable answers.
 * 403 means the bot is not in the chat at all, which the user fixes by adding
 * it; 400 means the chat itself is wrong. Anything else — 5xx, a network
 * fault — is ours, not theirs.
 */
function classify(error: unknown): Extract<ChannelVerification, { ok: false }> {
  if (error instanceof TelegramError) {
    if (error.errorCode === 403) return { ok: false, reason: "bot-not-admin" }
    if (error.errorCode === 400) return { ok: false, reason: "not-a-channel" }
  }
  return { ok: false, reason: "telegram-unreachable" }
}

/**
 * Confirms a user-supplied chat is a channel the bot can post into. There is no
 * Bot API call that lists a bot's chats, so this — plus the `my_chat_member`
 * webhook — is the only way a channel ever becomes known.
 */
export async function verifyChannel(chat: string): Promise<ChannelVerification> {
  let target
  try {
    target = await getChat(chat)
  } catch (error) {
    return classify(error)
  }

  if (target.type !== "channel") return { ok: false, reason: "not-a-channel" }

  const chatId = String(target.id)

  let member
  try {
    const bot = await getMe()
    member = await getChatMember(chatId, bot.id)
  } catch (error) {
    return classify(error)
  }

  if (!canStoreChunks(member)) return { ok: false, reason: "bot-not-admin" }

  return { ok: true, chatId, title: target.title ?? null }
}
