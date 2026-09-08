import { and, eq } from "drizzle-orm"
import { db } from "@/lib/db"
import { storageChannel, user } from "@/lib/db/schema"

export type OwnedChannel = {
  id: string
  chatId: string
  title: string | null
  selected: boolean
}

const OWNED_COLUMNS = {
  id: storageChannel.id,
  chatId: storageChannel.chatId,
  title: storageChannel.title,
  selected: storageChannel.isSelected,
}

export async function hasSelectedChannel(ownerId: string): Promise<boolean> {
  const rows = await db
    .select({ id: storageChannel.id })
    .from(storageChannel)
    .where(and(eq(storageChannel.ownerId, ownerId), eq(storageChannel.isSelected, true)))
    .limit(1)
  return rows.length > 0
}

/**
 * Always filtered by owner, which is what keeps the ownerless rows seeded from
 * `TELEGRAM_STORAGE_CHAT_ID` out of every user's list.
 */
export async function listOwnedChannels(ownerId: string): Promise<OwnedChannel[]> {
  return db
    .select(OWNED_COLUMNS)
    .from(storageChannel)
    .where(eq(storageChannel.ownerId, ownerId))
    .orderBy(storageChannel.createdAt)
}

export async function findChannelOwner(chatId: string): Promise<string | null | undefined> {
  const rows = await db
    .select({ ownerId: storageChannel.ownerId })
    .from(storageChannel)
    .where(eq(storageChannel.chatId, chatId))
    .limit(1)
  // `undefined` means no row; `null` means a row nobody owns. The caller has to
  // tell those apart to decide between claiming and rejecting.
  return rows.length === 0 ? undefined : rows[0].ownerId
}

/**
 * Records a channel for an owner, refreshing the title if the row already
 * exists. Callers must have established that the chat is unclaimed or already
 * this owner's — the upsert deliberately does not re-check, so the ownership
 * rule lives in one place rather than being half-enforced here.
 */
export async function upsertOwnedChannel(input: {
  ownerId: string
  chatId: string
  title: string | null
}): Promise<OwnedChannel> {
  const rows = await db
    .insert(storageChannel)
    .values({ chatId: input.chatId, ownerId: input.ownerId, title: input.title })
    .onConflictDoUpdate({
      target: storageChannel.chatId,
      set: { ownerId: input.ownerId, title: input.title, isActive: true },
    })
    .returning(OWNED_COLUMNS)
  return rows[0]
}

/**
 * Two statements rather than one `set is_selected = (id = $1)`: the partial
 * unique index is checked per row, so a single statement that flips one row on
 * while another is still on can trip it. Clearing first cannot.
 */
export async function selectChannel(ownerId: string, channelId: string): Promise<boolean> {
  const owned = await db
    .select({ id: storageChannel.id })
    .from(storageChannel)
    .where(and(eq(storageChannel.id, channelId), eq(storageChannel.ownerId, ownerId)))
    .limit(1)
  if (owned.length === 0) return false

  await db
    .update(storageChannel)
    .set({ isSelected: false })
    .where(and(eq(storageChannel.ownerId, ownerId), eq(storageChannel.isSelected, true)))

  await db
    .update(storageChannel)
    .set({ isSelected: true })
    .where(eq(storageChannel.id, channelId))

  return true
}

export async function findUserIdByTelegramId(telegramId: string): Promise<string | null> {
  const rows = await db
    .select({ id: user.id })
    .from(user)
    .where(eq(user.telegramId, telegramId))
    .limit(1)
  return rows[0]?.id ?? null
}
