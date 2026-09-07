import { getApiSession } from "@/lib/auth/session"
import { listManifestPage, MANIFEST_PAGE_SIZE, type ManifestRow } from "./repository"

export const runtime = "nodejs"

export type ManifestEntry = {
  id: string
  name: string
  size: number
  sha256: string
}

export type ManifestPage = {
  items: ManifestEntry[]
  nextCursor: string | null
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

function hashed(row: ManifestRow): row is ManifestRow & { sha256: string } {
  if (row.sha256 === null) {
    // A ready node with no hash means `finalise` did not run to completion.
    // Worth a log line: it is a data-integrity fault, not a client error.
    console.error(`[files/manifest] ready node ${row.id} has no sha256`)
    return false
  }
  return true
}

/**
 * Every file the caller owns, flat. The Android client matches the camera roll
 * against this, which is a question about the whole drive rather than about one
 * folder — so this is a flat manifest and not a sibling of `listChildren`.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const cursor = new URL(request.url).searchParams.get("cursor")
  // A well-formed cursor pointing at a deleted row is fine — it yields an empty
  // page. Only a malformed one is a client error.
  if (cursor !== null && !UUID.test(cursor)) {
    return Response.json({ error: "invalid-cursor" }, { status: 400 })
  }

  const rows = await listManifestPage(session.user.id, cursor)

  // From `rows`, not from `items`: a dropped last row would otherwise make the
  // client request the same page forever.
  const nextCursor = rows.length === MANIFEST_PAGE_SIZE ? rows[rows.length - 1].id : null

  return Response.json({
    items: rows.filter(hashed).map(({ id, name, size, sha256 }) => ({ id, name, size, sha256 })),
    nextCursor,
  } satisfies ManifestPage)
}
