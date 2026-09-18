import { and, eq, isNull } from "drizzle-orm"
import { db } from "@/lib/db"
import { albumItem, node } from "@/lib/db/schema"

/**
 * Soft-deletes one of the owner's files, and drops it from any album it was
 * in. Never touches the Telegram bytes — nothing in Atria ever deletes a
 * Telegram message, the same as removing a photo from an album leaves the
 * node itself alone.
 *
 * `db.batch`, not `db.transaction`: the Neon HTTP driver has no transactions.
 * Both statements are safe without one — the album-item delete only ever
 * narrows rows keyed to this node, so a partial batch leaves nothing for a
 * caller to observe as inconsistent.
 */
export async function deleteNode(ownerId: string, nodeId: string): Promise<boolean> {
  const softDelete = db
    .update(node)
    .set({ deletedAt: new Date() })
    .where(and(eq(node.id, nodeId), eq(node.ownerId, ownerId), isNull(node.deletedAt)))
    .returning({ id: node.id })

  const removeFromAlbums = db.delete(albumItem).where(eq(albumItem.nodeId, nodeId))

  const [deleted] = await db.batch([softDelete, removeFromAlbums])
  return deleted.length > 0
}
