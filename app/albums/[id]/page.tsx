import { notFound } from "next/navigation"
import { requireSession } from "@/lib/auth/session"
import { decideAccess } from "@/lib/albums/access"
import {
  listAlbumPhotos,
  listShares,
  loadAlbum,
  loadTelegramShare,
} from "@/lib/albums/repository"
import { AlbumDetail } from "./album-detail"

export default async function AlbumPage({ params }: PageProps<"/albums/[id]">) {
  const { id } = await params
  const { user } = await requireSession()

  const album = await loadAlbum(id)
  if (!album) notFound()

  const telegramId = (user as { telegramId?: string | null }).telegramId ?? null
  const share =
    user.id !== album.ownerId && telegramId !== null
      ? await loadTelegramShare(album.id, telegramId)
      : null

  const access = decideAccess({
    album,
    share,
    viewer: { userId: user.id, telegramId },
  })
  // Same answer for "no such album" and "not yours", so the page cannot be
  // used to discover that an album id is real.
  if (!access.view) notFound()

  const [photos, shares] = await Promise.all([
    listAlbumPhotos(album.id),
    // A recipient has no business seeing who else the album went to.
    access.as === "owner" ? listShares(album.id) : Promise.resolve([]),
  ])

  return (
    <main className="flex flex-1 flex-col">
      <AlbumDetail
        albumId={album.id}
        name={album.name}
        isOwner={access.as === "owner"}
        canDownload={access.download}
        photos={photos}
        shares={shares.map((share) => ({
          ...share,
          createdAt: share.createdAt.toISOString(),
          revokedAt: share.revokedAt?.toISOString() ?? null,
          lastViewedAt: share.lastViewedAt?.toISOString() ?? null,
        }))}
      />
    </main>
  )
}
