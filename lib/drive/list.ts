import { and, asc, eq, isNull, or, sql } from "drizzle-orm"
import { db } from "@/lib/db"
import { node } from "@/lib/db/schema"

export type DriveEntry = {
  id: string
  kind: "file" | "folder"
  name: string
  mimeType: string | null
  size: number
  sha256: string | null
  /** ISO string, so a server component can hand it to a client component. */
  updatedAt: string
}

/**
 * The only query the drive UI reads. `status = 'ready'` is the whole reason
 * `pending` exists: a half-uploaded file is filtered out here rather than
 * rendered as a broken row.
 */
export async function listChildren(ownerId: string, parentId: string | null): Promise<DriveEntry[]> {
  const rows = await db
    .select({
      id: node.id,
      kind: node.kind,
      name: node.name,
      mimeType: node.mimeType,
      size: node.size,
      sha256: node.sha256,
      updatedAt: node.updatedAt,
    })
    .from(node)
    .where(
      and(
        eq(node.ownerId, ownerId),
        parentId === null ? isNull(node.parentId) : eq(node.parentId, parentId),
        isNull(node.deletedAt),
        or(eq(node.kind, "folder"), eq(node.status, "ready")),
      ),
    )
    .orderBy(sql`case when ${node.kind} = 'folder' then 0 else 1 end`, asc(node.name))

  return rows.map((row) => ({ ...row, updatedAt: row.updatedAt.toISOString() }))
}
