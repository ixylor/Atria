import { getApiSession } from "@/lib/auth/session"
import { decideAccess, type Access, type Viewer } from "./access"
import { loadAlbum, loadShareByToken, loadTelegramShare, type ResolvedShare } from "./repository"
import { isShareToken } from "./token"

/**
 * Turns a request into the two facts `decideAccess` needs about the caller.
 *
 * Anonymous is a first-class answer, not a failure: a public share link is
 * meant to work for someone with no account.
 */
export async function viewerFrom(request: Request): Promise<Viewer> {
  const session = await getApiSession(request)
  if (!session) return null
  return {
    userId: session.user.id,
    // Present because `telegramId` is declared as an additional user field on
    // the auth instance. Coerced to null rather than left undefined so the
    // "null is never equal" rule in decideAccess has one shape to check.
    telegramId: (session.user as { telegramId?: string | null }).telegramId ?? null,
  }
}

export type TokenAuthorization =
  | { ok: true; access: Access; resolved: ResolvedShare }
  | { ok: false }

/**
 * Resolves a share token to what its holder may do.
 *
 * Every failure is the same shape, and callers must answer 404 for all of
 * them: distinguishing "no such token" from "revoked" from "album deleted"
 * would turn this endpoint into an oracle for whether a link ever existed.
 */
export async function authorizeToken(
  token: string,
  request: Request,
): Promise<TokenAuthorization> {
  if (!isShareToken(token)) return { ok: false }

  const resolved = await loadShareByToken(token)
  if (!resolved) return { ok: false }

  const access = decideAccess({
    album: resolved.album,
    share: resolved.share,
    viewer: await viewerFrom(request),
  })
  if (!access.view) return { ok: false }

  return { ok: true, access, resolved }
}

export type AlbumAuthorization =
  | { ok: true; access: Access; album: { id: string; ownerId: string; name: string } }
  | { ok: false }

/**
 * Resolves a signed-in caller's access to an album by id — as its owner, or
 * through a Telegram grant addressed to them.
 *
 * The Telegram lookup is skipped for the owner, so the common path is one
 * query rather than two.
 */
export async function authorizeAlbum(
  albumId: string,
  request: Request,
): Promise<AlbumAuthorization> {
  const [album, viewer] = await Promise.all([loadAlbum(albumId), viewerFrom(request)])
  if (!album) return { ok: false }

  const share =
    viewer !== null && viewer.userId !== album.ownerId && viewer.telegramId !== null
      ? await loadTelegramShare(albumId, viewer.telegramId)
      : null

  const access = decideAccess({ album, share, viewer })
  if (!access.view) return { ok: false }

  return { ok: true, access, album }
}
