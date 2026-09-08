import { z } from "zod"
import { authorizeAlbum } from "@/lib/albums/authorize"
import { createPublicShare, createTelegramShare, listShares } from "@/lib/albums/repository"

export const runtime = "nodejs"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

/**
 * Telegram ids are numeric and outgrow a safe integer, so they travel as
 * digits in a string and are never parsed into a number. The upper bound is
 * generous rather than exact — the point is to reject a pasted essay, not to
 * predict how long Telegram's ids will get.
 */
const telegramUserId = z.string().regex(/^\d{1,20}$/, "not a Telegram user id")

const shareBody = z.discriminatedUnion("kind", [
  z.object({ kind: z.literal("public"), allowDownload: z.boolean().default(true) }),
  z.object({
    kind: z.literal("telegram"),
    telegramUserId,
    allowDownload: z.boolean().default(true),
  }),
])

export async function GET(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const auth = await authorizeAlbum(id, request)
  if (!auth.ok || auth.access.as !== "owner") return notFound()

  return Response.json({ shares: await listShares(id) })
}

/**
 * Issues a grant.
 *
 * The response carries the token itself for a public share. That is the only
 * time it is minted, but it is not the only time it can be read — `GET` lists
 * it too, because the owner needs to copy their own link again later and a
 * write-only secret would mean re-sharing every time.
 */
export async function POST(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const auth = await authorizeAlbum(id, request)
  if (!auth.ok || auth.access.as !== "owner") return notFound()

  const parsed = shareBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  const share =
    parsed.data.kind === "public"
      ? await createPublicShare(id, auth.album.ownerId, parsed.data.allowDownload)
      : await createTelegramShare(
          id,
          auth.album.ownerId,
          parsed.data.telegramUserId,
          parsed.data.allowDownload,
        )

  return Response.json({ share }, { status: 201 })
}
