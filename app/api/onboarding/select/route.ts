import { getApiSession } from "@/lib/auth/session"
import { selectChannel } from "@/lib/onboarding/repository"

export const runtime = "nodejs"

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  let channelId: unknown
  try {
    channelId = ((await request.json()) as { channelId?: unknown }).channelId
  } catch {
    channelId = undefined
  }
  // A malformed id gets the same answer as an id belonging to someone else, so
  // this endpoint cannot be used to probe for channel ids.
  if (typeof channelId !== "string" || !UUID.test(channelId)) {
    return Response.json({ error: "channel-not-found" }, { status: 404 })
  }

  const selected = await selectChannel(session.user.id, channelId)
  if (!selected) return Response.json({ error: "channel-not-found" }, { status: 404 })

  return Response.json({ ok: true })
}
