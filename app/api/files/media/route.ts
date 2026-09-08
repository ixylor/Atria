import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { listMediaPage, MEDIA_PAGE_SIZE, type MediaRow } from "./repository"

export const runtime = "nodejs"

export type MediaItem = {
  id: string
  name: string
  size: number
  mimeType: string | null
  createdAt: string
  width: number | null
  height: number | null
}

export type MediaPage = {
  items: MediaItem[]
  nextCursor: string | null
}

/**
 * `<iso timestamp>|<uuid>`. Opaque to the client, which only ever echoes it
 * back — but readable in a log, which a base64 blob would not be.
 *
 * Positional groups rather than named ones: tsconfig targets ES2017, where
 * named capture groups are a syntax error.
 */
const CURSOR = /^([^|]+)[|]([0-9a-f-]{36})$/i

function parseCursor(raw: string | null): { createdAt: Date; id: string } | null | "invalid" {
  if (raw === null) return null

  const match = CURSOR.exec(raw)
  if (!match) return "invalid"

  const [, at, id] = match
  const createdAt = new Date(at)
  if (Number.isNaN(createdAt.getTime())) return "invalid"
  if (!z.uuid().safeParse(id).success) return "invalid"

  return { createdAt, id }
}

function encodeCursor(row: MediaRow): string {
  return `${row.createdAt.toISOString()}|${row.id}`
}

/**
 * The owner's files newest first, for the mobile gallery.
 *
 * Distinct from `/api/files/manifest`, which exists to answer "is this photo
 * already backed up" and is read whole. This one is scrolled, so it is ordered
 * by time and carries what a tile needs to draw: a MIME type and the stored
 * preview's dimensions.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const cursor = parseCursor(new URL(request.url).searchParams.get("cursor"))
  if (cursor === "invalid") return Response.json({ error: "invalid-cursor" }, { status: 400 })

  const rows = await listMediaPage(session.user.id, cursor)

  // From the row count, not from the mapped items: a full page means there may
  // be more, and any other length means there is not.
  const nextCursor = rows.length === MEDIA_PAGE_SIZE ? encodeCursor(rows[rows.length - 1]) : null

  return Response.json({
    items: rows.map((row) => ({
      id: row.id,
      name: row.name,
      size: row.size,
      mimeType: row.mimeType,
      createdAt: row.createdAt.toISOString(),
      width: row.width,
      height: row.height,
    })),
    nextCursor,
  } satisfies MediaPage)
}
