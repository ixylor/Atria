import { getApiSession } from "@/lib/auth/session"
import { hasSelectedChannel } from "@/lib/onboarding/repository"

export const runtime = "nodejs"

export type OnboardingStatus = { needsOnboarding: boolean }

/**
 * Onboarding is not a flag on the user: it is derived from whether the user has
 * a selected channel, so there is no second source of truth to fall out of sync
 * with the channel rows.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const selected = await hasSelectedChannel(session.user.id)

  return Response.json({ needsOnboarding: !selected } satisfies OnboardingStatus)
}
