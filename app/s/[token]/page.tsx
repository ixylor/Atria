import type { Metadata } from "next"
import { notFound } from "next/navigation"
import { decideAccess } from "@/lib/albums/access"
import { listAlbumPhotos, loadShareByToken, touchShareViewed } from "@/lib/albums/repository"
import { isShareToken } from "@/lib/albums/token"
import { SharedAlbum } from "./shared-album"

/**
 * A shared album, open to anyone holding the link.
 *
 * The only route in the app with no session requirement. It resolves the token
 * itself rather than calling `/api/shared/:token`, so the page is one database
 * read instead of a round trip to the app's own origin.
 *
 * Viewers of a public link are treated as anonymous even when they happen to
 * be signed in: `decideAccess` grants on the share, and being logged in as
 * someone else changes nothing about what this link permits.
 */
export const dynamic = "force-dynamic"

export const metadata: Metadata = {
  // A share link should not turn up in search results. This is not access
  // control — the token is that — but an unlisted link that gets indexed is
  // no longer unlisted.
  robots: { index: false, follow: false },
}

export default async function SharedAlbumPage({ params }: PageProps<"/s/[token]">) {
  const { token } = await params
  if (!isShareToken(token)) notFound()

  const resolved = await loadShareByToken(token)
  if (!resolved) notFound()

  const access = decideAccess({
    album: resolved.album,
    share: resolved.share,
    viewer: null,
  })
  // A revoked link, a deleted album and a token that never existed all land
  // here identically.
  if (!access.view) notFound()

  const photos = await listAlbumPhotos(resolved.album.id)
  void touchShareViewed(resolved.shareId).catch(() => {})

  return (
    <main className="flex flex-1 flex-col">
      <SharedAlbum
        token={token}
        name={resolved.album.name}
        canDownload={access.download}
        photos={photos}
      />
    </main>
  )
}
