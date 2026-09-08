import { requireSession } from "@/lib/auth/session"
import { listAlbums, listAlbumsSharedWith } from "@/lib/albums/repository"
import { AlbumsShell } from "./albums-shell"

export default async function AlbumsPage() {
  const { user } = await requireSession()

  // Declared as an additional user field on the auth instance, so it rides
  // along on the session rather than needing a second read.
  const telegramId = (user as { telegramId?: string | null }).telegramId ?? null

  const [mine, shared] = await Promise.all([
    listAlbums(user.id),
    // No Telegram id means nothing can have been shared with this account:
    // a grant names a Telegram account and there is none to match.
    telegramId === null ? Promise.resolve([]) : listAlbumsSharedWith(telegramId),
  ])

  return (
    <main className="flex flex-1 flex-col">
      <AlbumsShell
        mine={mine.map(serialisable)}
        shared={shared.map(serialisable)}
      />
    </main>
  )
}

/**
 * `Date` does not survive the server/client boundary as a `Date`, and the list
 * only ever displays this value — so it crosses as the string it will be
 * rendered as.
 */
function serialisable(album: {
  id: string
  name: string
  itemCount: number
  coverNodeId: string | null
  updatedAt: Date
}) {
  return { ...album, updatedAt: album.updatedAt.toISOString() }
}
