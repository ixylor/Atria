import { eq, sql } from "drizzle-orm"
import { db, type Db } from "@/lib/db"
import { storageChannel } from "@/lib/db/schema"

export class NoStorageChannelError extends Error {
  constructor() {
    super(
      "No active storage channel. Add a private channel with the bot as admin and run `pnpm telegram:setup <url>`.",
    )
    this.name = "NoStorageChannelError"
  }
}

/**
 * Claims the least-recently-used active channel and stamps it in the same
 * statement, so the claim *is* the bookkeeping — two concurrent uploads cannot
 * both read "channel A is oldest" and then both write to it. Neon's HTTP
 * driver runs each statement in its own transaction, which is exactly the
 * scope this needs.
 *
 * Today there is one row and this is effectively a no-op. It exists now
 * because Telegram's per-chat rate limit is the upload bottleneck, so raising
 * throughput has to be an insert rather than a migration.
 */
export async function pickStorageChannel(database: Db = db): Promise<string> {
  const oldestActive = database
    .select({ id: storageChannel.id })
    .from(storageChannel)
    .where(eq(storageChannel.isActive, true))
    // Postgres sorts NULLs last on ASC, which would send a never-used channel
    // to the back of the queue — the opposite of what round-robin wants.
    .orderBy(sql`${storageChannel.lastUsedAt} asc nulls first`)
    .limit(1)

  const claimed = await database
    .update(storageChannel)
    .set({ lastUsedAt: new Date() })
    .where(eq(storageChannel.id, sql`(${oldestActive})`))
    .returning({ chatId: storageChannel.chatId })

  const chatId = claimed[0]?.chatId
  if (!chatId) throw new NoStorageChannelError()
  return chatId
}
