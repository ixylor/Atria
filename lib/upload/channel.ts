import { and, eq } from "drizzle-orm"
import { db, type Db } from "@/lib/db"
import { storageChannel } from "@/lib/db/schema"

/**
 * The chat this user's bytes go to, or null when they have not finished
 * onboarding. Null rather than a throw because "no channel yet" is a normal,
 * user-fixable state that callers answer with 409 `onboarding-required` — a
 * throw here would be indistinguishable from the database being down, which is
 * the 503 case.
 *
 * Filtering on `ownerId` is also what keeps a user off the ownerless rows left
 * from the single-channel era: those match no owner, so nobody can ever be
 * routed into the operator's channel.
 *
 * Stamping `lastUsedAt` in the same statement keeps the claim and its
 * bookkeeping from diverging; it matters again if a user is ever given more
 * than one destination.
 */
export async function pickStorageChannel(
  ownerId: string,
  database: Db = db,
): Promise<string | null> {
  const claimed = await database
    .update(storageChannel)
    .set({ lastUsedAt: new Date() })
    .where(
      and(
        eq(storageChannel.ownerId, ownerId),
        eq(storageChannel.isSelected, true),
        eq(storageChannel.isActive, true),
      ),
    )
    .returning({ chatId: storageChannel.chatId })

  return claimed[0]?.chatId ?? null
}
