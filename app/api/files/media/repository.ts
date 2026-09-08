import { and, desc, eq, isNull, lt, or } from "drizzle-orm"
import { db } from "@/lib/db"
import { node, preview } from "@/lib/db/schema"

/**
 * One screenful and change on a phone. Smaller than the manifest's page size
 * on purpose: that one is read whole to build a dedup index, while this one is
 * scrolled, and the first page should paint immediately.
 */
export const MEDIA_PAGE_SIZE = 60

export type MediaRow = {
  id: string
  name: string
  size: number
  mimeType: string | null
  createdAt: Date
  width: number | null
  height: number | null
}

/**
 * The owner's files newest first, for browsing.
 *
 * A sibling of `listManifestPage` rather than an extension of it. The manifest
 * is ordered by id because it is read whole and only needs a stable cursor;
 * this is ordered by time because a person scrolling wants their most recent
 * photos first, and the two orders cannot be served by one query.
 *
 * The cursor is `(createdAt, id)`, not `createdAt` alone: a burst of photos
 * uploaded in one batch can share a timestamp to the microsecond, and a
 * single-column cursor would either skip them or loop on them forever.
 */
export async function listMediaPage(
  ownerId: string,
  cursor: { createdAt: Date; id: string } | null,
): Promise<MediaRow[]> {
  return db
    .select({
      id: node.id,
      name: node.name,
      size: node.size,
      mimeType: node.mimeType,
      createdAt: node.createdAt,
      width: preview.width,
      height: preview.height,
    })
    .from(node)
    .leftJoin(preview, eq(preview.nodeId, node.id))
    .where(
      and(
        eq(node.ownerId, ownerId),
        eq(node.kind, "file"),
        eq(node.status, "ready"),
        isNull(node.deletedAt),
        ...(cursor === null
          ? []
          : [
              or(
                lt(node.createdAt, cursor.createdAt),
                and(eq(node.createdAt, cursor.createdAt), lt(node.id, cursor.id)),
              )!,
            ]),
      ),
    )
    .orderBy(desc(node.createdAt), desc(node.id))
    .limit(MEDIA_PAGE_SIZE)
}
