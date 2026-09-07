import { and, asc, eq, gt, isNull } from "drizzle-orm"
import { db } from "@/lib/db"
import { node } from "@/lib/db/schema"

/**
 * Big enough that a typical drive is one round trip, small enough that a
 * response stays a few hundred kilobytes. Changing it changes nothing but the
 * request count — a keyset cursor makes the page size a free parameter.
 */
export const MANIFEST_PAGE_SIZE = 1000

export type ManifestRow = {
  id: string
  name: string
  size: number
  sha256: string | null
}

/**
 * One keyset page of the owner's files, flat across the whole tree.
 *
 * Keyset rather than offset: a concurrent upload inserting a row before the
 * cursor shifts every later offset by one, which silently drops a row from a
 * paged read. `id > cursor` cannot skip.
 *
 * Folders are excluded because nothing is ever matched against a folder, and
 * pending nodes because a half-uploaded file is not a backup — which is the
 * whole reason `status` exists.
 */
export async function listManifestPage(
  ownerId: string,
  cursor: string | null,
): Promise<ManifestRow[]> {
  return db
    .select({
      id: node.id,
      name: node.name,
      size: node.size,
      sha256: node.sha256,
    })
    .from(node)
    .where(
      and(
        eq(node.ownerId, ownerId),
        eq(node.kind, "file"),
        eq(node.status, "ready"),
        isNull(node.deletedAt),
        ...(cursor === null ? [] : [gt(node.id, cursor)]),
      ),
    )
    .orderBy(asc(node.id))
    .limit(MANIFEST_PAGE_SIZE)
}
