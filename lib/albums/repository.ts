import { randomUUID } from "node:crypto"
import { and, asc, count, desc, eq, inArray, isNull, sql } from "drizzle-orm"
import { db } from "@/lib/db"
import { album, albumItem, albumShare, node, preview } from "@/lib/db/schema"
import type { AlbumRow, ShareRow } from "./access"
import { mintShareToken } from "./token"

export type AlbumSummary = {
  id: string
  name: string
  itemCount: number
  coverNodeId: string | null
  updatedAt: Date
}

export type AlbumPhoto = {
  id: string
  name: string
  size: number
  mimeType: string | null
  /** Null when the upload predates previews, or the preview upload failed. */
  width: number | null
  height: number | null
}

export type ShareSummary = {
  id: string
  kind: "public" | "telegram"
  token: string | null
  telegramUserId: string | null
  allowDownload: boolean
  revokedAt: Date | null
  lastViewedAt: Date | null
  createdAt: Date
}

const live = isNull(album.deletedAt)

/**
 * Narrows a caller-supplied list of node ids to the ones this owner actually
 * has.
 *
 * Every write that puts a node into an album goes through here first. Without
 * it, `POST /albums/:id/items` with a guessed uuid would let an owner publish
 * someone else's photo through their own share link — the album is theirs, so
 * no later check would catch it.
 */
export async function ownedFileIds(ownerId: string, nodeIds: string[]): Promise<string[]> {
  if (nodeIds.length === 0) return []

  const rows = await db
    .select({ id: node.id })
    .from(node)
    .where(
      and(
        eq(node.ownerId, ownerId),
        inArray(node.id, nodeIds),
        eq(node.kind, "file"),
        eq(node.status, "ready"),
        isNull(node.deletedAt),
      ),
    )

  const owned = new Set(rows.map((row) => row.id))
  // Caller order is preserved so the position assigned below matches the order
  // the user picked things in.
  return nodeIds.filter((id) => owned.has(id))
}

/**
 * Creates the album and fills it as one unit.
 *
 * `db.batch`, not `db.transaction`: the Neon HTTP driver has no transactions
 * and throws outright if asked for one. Batch does map to a real transaction
 * server-side, so a failure to insert the items cannot leave a stranded empty
 * album holding the name — which would then collide with the retry.
 *
 * The price of batch is that statements cannot read each other's results, so
 * the id is generated here instead of coming back from the insert. A v4 uuid
 * from `randomUUID` is the same thing `gen_random_uuid()` would have produced.
 */
export async function createAlbum(
  ownerId: string,
  name: string,
  nodeIds: string[],
): Promise<AlbumSummary> {
  const permitted = await ownedFileIds(ownerId, nodeIds)
  const id = randomUUID()
  const coverNodeId = permitted[0] ?? null

  const insertAlbum = db
    .insert(album)
    .values({ id, ownerId, name, coverNodeId })
    .returning({ updatedAt: album.updatedAt })

  const rows =
    permitted.length === 0
      ? await db.batch([insertAlbum])
      : await db.batch([
          insertAlbum,
          db
            .insert(albumItem)
            .values(permitted.map((nodeId, position) => ({ albumId: id, nodeId, position }))),
        ])

  return {
    id,
    name,
    itemCount: permitted.length,
    coverNodeId,
    updatedAt: rows[0][0].updatedAt,
  }
}

export async function listAlbums(ownerId: string): Promise<AlbumSummary[]> {
  return db
    .select({
      id: album.id,
      name: album.name,
      coverNodeId: album.coverNodeId,
      updatedAt: album.updatedAt,
      itemCount: count(albumItem.id),
    })
    .from(album)
    .leftJoin(albumItem, eq(albumItem.albumId, album.id))
    .where(and(eq(album.ownerId, ownerId), live))
    .groupBy(album.id)
    .orderBy(desc(album.updatedAt))
}

export async function loadAlbum(albumId: string): Promise<(AlbumRow & { name: string }) | null> {
  const rows = await db
    .select({
      id: album.id,
      ownerId: album.ownerId,
      name: album.name,
      deletedAt: album.deletedAt,
    })
    .from(album)
    .where(eq(album.id, albumId))
    .limit(1)
  return rows[0] ?? null
}

/**
 * The album's photos in the owner's chosen order.
 *
 * Left join on `preview` because a node without one is still a member — it
 * simply has no dimensions for the grid to reserve space with, and the client
 * falls back to a square.
 */
export async function listAlbumPhotos(albumId: string): Promise<AlbumPhoto[]> {
  return db
    .select({
      id: node.id,
      name: node.name,
      size: node.size,
      mimeType: node.mimeType,
      width: preview.width,
      height: preview.height,
    })
    .from(albumItem)
    .innerJoin(node, eq(node.id, albumItem.nodeId))
    .leftJoin(preview, eq(preview.nodeId, node.id))
    .where(and(eq(albumItem.albumId, albumId), isNull(node.deletedAt)))
    .orderBy(asc(albumItem.position), asc(albumItem.addedAt))
}

/** Whether a node is in an album. The membership test the media routes need. */
export async function albumContains(albumId: string, nodeId: string): Promise<boolean> {
  const rows = await db
    .select({ id: albumItem.id })
    .from(albumItem)
    .where(and(eq(albumItem.albumId, albumId), eq(albumItem.nodeId, nodeId)))
    .limit(1)
  return rows.length > 0
}

/**
 * Appends photos to an album.
 *
 * The next position is read before the writes rather than inside them,
 * because `db.batch` cannot feed one statement's result into the next and the
 * driver has no transactions. Two concurrent adds can therefore compute the
 * same starting position — which is harmless here: position only orders the
 * grid, and `listAlbumPhotos` already breaks ties on `addedAt`. Paying for
 * strict ordering would mean a lock, for a tie nobody can see.
 */
export async function addAlbumItems(
  albumId: string,
  ownerId: string,
  nodeIds: string[],
): Promise<number> {
  const permitted = await ownedFileIds(ownerId, nodeIds)
  if (permitted.length === 0) return 0

  const [{ next }] = await db
    .select({ next: sql<number>`coalesce(max(${albumItem.position}), -1) + 1` })
    .from(albumItem)
    .where(eq(albumItem.albumId, albumId))

  const [inserted] = await db.batch([
    db
      .insert(albumItem)
      .values(
        permitted.map((nodeId, offset) => ({
          albumId,
          nodeId,
          position: Number(next) + offset,
        })),
      )
      // Re-adding a photo already in the album is the user asking for a state
      // that already holds, not an error.
      .onConflictDoNothing({ target: [albumItem.albumId, albumItem.nodeId] })
      .returning({ id: albumItem.id }),
    db
      .update(album)
      .set({
        updatedAt: new Date(),
        // An album created empty gets its cover from the first thing added.
        coverNodeId: sql`coalesce(${album.coverNodeId}, ${permitted[0]}::uuid)`,
      })
      .where(eq(album.id, albumId)),
  ])

  return inserted.length
}
export async function removeAlbumItems(albumId: string, nodeIds: string[]): Promise<number> {
  if (nodeIds.length === 0) return 0

  const removed = await db
    .delete(albumItem)
    .where(and(eq(albumItem.albumId, albumId), inArray(albumItem.nodeId, nodeIds)))
    .returning({ id: albumItem.id })

  await db.update(album).set({ updatedAt: new Date() }).where(eq(album.id, albumId))
  return removed.length
}

export async function renameAlbum(albumId: string, name: string): Promise<void> {
  await db.update(album).set({ name, updatedAt: new Date() }).where(eq(album.id, albumId))
}

/**
 * Soft delete, matching `node`. Every share into this album stops resolving as
 * a consequence rather than needing its own update — see `decideAccess`, which
 * checks `deletedAt` before anything else.
 */
export async function deleteAlbum(albumId: string): Promise<void> {
  await db.update(album).set({ deletedAt: new Date() }).where(eq(album.id, albumId))
}

// --- Shares ---------------------------------------------------------------

export async function createPublicShare(
  albumId: string,
  ownerId: string,
  allowDownload: boolean,
): Promise<ShareSummary> {
  const [created] = await db
    .insert(albumShare)
    .values({ albumId, ownerId, kind: "public", token: mintShareToken(), allowDownload })
    .returning()
  return created
}

/**
 * Grants one Telegram account access, or updates the grant it already has. The
 * partial unique index makes "already shared with this person" a conflict
 * rather than a second row the owner would have to revoke twice.
 */
export async function createTelegramShare(
  albumId: string,
  ownerId: string,
  telegramUserId: string,
  allowDownload: boolean,
): Promise<ShareSummary> {
  const existing = await db
    .select({ id: albumShare.id })
    .from(albumShare)
    .where(
      and(
        eq(albumShare.albumId, albumId),
        eq(albumShare.kind, "telegram"),
        eq(albumShare.telegramUserId, telegramUserId),
        isNull(albumShare.revokedAt),
      ),
    )
    .limit(1)

  if (existing[0]) {
    const [updated] = await db
      .update(albumShare)
      .set({ allowDownload })
      .where(eq(albumShare.id, existing[0].id))
      .returning()
    return updated
  }

  const [created] = await db
    .insert(albumShare)
    .values({ albumId, ownerId, kind: "telegram", telegramUserId, allowDownload })
    .returning()
  return created
}

export async function listShares(albumId: string): Promise<ShareSummary[]> {
  return db
    .select()
    .from(albumShare)
    .where(eq(albumShare.albumId, albumId))
    .orderBy(desc(albumShare.createdAt))
}

/**
 * Revokes one grant, scoped to the owner so a guessed share id cannot be used
 * to revoke someone else's link. Reports whether anything actually changed.
 */
export async function revokeShare(shareId: string, ownerId: string): Promise<boolean> {
  const revoked = await db
    .update(albumShare)
    .set({ revokedAt: new Date() })
    .where(
      and(
        eq(albumShare.id, shareId),
        eq(albumShare.ownerId, ownerId),
        isNull(albumShare.revokedAt),
      ),
    )
    .returning({ id: albumShare.id })
  return revoked.length > 0
}

export type ResolvedShare = {
  shareId: string
  album: AlbumRow & { name: string }
  share: ShareRow
}

/** The public path's single lookup: token to album plus grant. */
export async function loadShareByToken(token: string): Promise<ResolvedShare | null> {
  const rows = await db
    .select({
      shareId: albumShare.id,
      albumId: album.id,
      albumName: album.name,
      ownerId: album.ownerId,
      deletedAt: album.deletedAt,
      kind: albumShare.kind,
      telegramUserId: albumShare.telegramUserId,
      allowDownload: albumShare.allowDownload,
      revokedAt: albumShare.revokedAt,
    })
    .from(albumShare)
    .innerJoin(album, eq(album.id, albumShare.albumId))
    .where(eq(albumShare.token, token))
    .limit(1)

  const row = rows[0]
  if (!row) return null

  return {
    shareId: row.shareId,
    album: {
      id: row.albumId,
      name: row.albumName,
      ownerId: row.ownerId,
      deletedAt: row.deletedAt,
    },
    share: {
      kind: row.kind,
      telegramUserId: row.telegramUserId,
      allowDownload: row.allowDownload,
      revokedAt: row.revokedAt,
    },
  }
}

/** The live grant, if any, that admits this Telegram account to this album. */
export async function loadTelegramShare(
  albumId: string,
  telegramUserId: string,
): Promise<ShareRow | null> {
  const rows = await db
    .select({
      kind: albumShare.kind,
      telegramUserId: albumShare.telegramUserId,
      allowDownload: albumShare.allowDownload,
      revokedAt: albumShare.revokedAt,
    })
    .from(albumShare)
    .where(
      and(
        eq(albumShare.albumId, albumId),
        eq(albumShare.kind, "telegram"),
        eq(albumShare.telegramUserId, telegramUserId),
        isNull(albumShare.revokedAt),
      ),
    )
    .limit(1)
  return rows[0] ?? null
}

/** Albums other people have shared with this Telegram account. */
export async function listAlbumsSharedWith(telegramUserId: string): Promise<AlbumSummary[]> {
  return db
    .select({
      id: album.id,
      name: album.name,
      coverNodeId: album.coverNodeId,
      updatedAt: album.updatedAt,
      itemCount: count(albumItem.id),
    })
    .from(albumShare)
    .innerJoin(album, eq(album.id, albumShare.albumId))
    .leftJoin(albumItem, eq(albumItem.albumId, album.id))
    .where(
      and(
        eq(albumShare.kind, "telegram"),
        eq(albumShare.telegramUserId, telegramUserId),
        isNull(albumShare.revokedAt),
        live,
      ),
    )
    .groupBy(album.id)
    .orderBy(desc(album.updatedAt))
}

/**
 * Records that a link was used, so the owner can see their link is being
 * opened. Deliberately swallows its own failure: no read should break because
 * the bookkeeping did.
 */
export async function touchShareViewed(shareId: string): Promise<void> {
  await db
    .update(albumShare)
    .set({ lastViewedAt: new Date() })
    .where(eq(albumShare.id, shareId))
    .catch((error: unknown) => console.error("[albums] could not record share view", error))
}
