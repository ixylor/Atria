/**
 * Who may see a shared album, and whether they may take the bytes.
 *
 * A pure function over rows already loaded, deliberately separate from any
 * query. Every path that exposes someone else's photos — the public page, the
 * preview endpoint, the download endpoint — funnels through this one decision,
 * so the rules are stated once and can be tested exhaustively without a
 * database.
 */

export type AlbumRow = {
  id: string
  ownerId: string
  deletedAt: Date | null
}

export type ShareRow = {
  kind: "public" | "telegram"
  telegramUserId: string | null
  allowDownload: boolean
  revokedAt: Date | null
}

/** The signed-in user, or null for someone following a link cold. */
export type Viewer = {
  userId: string
  telegramId: string | null
} | null

export type Access = {
  /** How the viewer got in. "none" means they did not. */
  as: "owner" | "public" | "recipient" | "none"
  view: boolean
  download: boolean
}

const DENIED: Access = { as: "none", view: false, download: false }

export function decideAccess(input: {
  album: AlbumRow
  share: ShareRow | null
  viewer: Viewer
}): Access {
  const { album, share, viewer } = input

  // Checked before ownership. A deleted album is gone for everyone, which is
  // what makes "delete the album" a complete revocation of every link into it.
  if (album.deletedAt !== null) return DENIED

  // The owner needs no grant, and no grant can reduce what they may do with
  // their own files.
  if (viewer !== null && viewer.userId === album.ownerId) {
    return { as: "owner", view: true, download: true }
  }

  if (share === null || share.revokedAt !== null) return DENIED

  if (share.kind === "public") {
    return { as: "public", view: true, download: share.allowDownload }
  }

  // A Telegram grant names one account. The null check is not redundant with
  // the equality: without it a share row missing its recipient would admit
  // every signed-in user who has not linked Telegram, because null === null.
  if (
    viewer !== null &&
    viewer.telegramId !== null &&
    share.telegramUserId !== null &&
    viewer.telegramId === share.telegramUserId
  ) {
    return { as: "recipient", view: true, download: share.allowDownload }
  }

  return DENIED
}
