import { getApiSession } from "@/lib/auth/session"
import { addDays } from "@/lib/events/window"
import { countDocuments, listExpiring } from "@/lib/vault/repository"
import { NO_STORE, todayFrom, withinDays } from "@/lib/vault/rules"
import { presentExpiring } from "@/lib/vault/shape"

export const runtime = "nodejs"
export const dynamic = "force-dynamic"

/**
 * Expired documents, and those expiring within `within` days of the phone's
 * `today`. Read by the daily reminder (90), Today (30) and the Atria-tab row.
 *
 * `total` is here so that row can say "4 documents" without loading the list,
 * which carries numbers and is read only after unlock.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const url = new URL(request.url)
  const today = todayFrom(url.searchParams.get("today"))
  const within = withinDays(url.searchParams.get("within"))

  const [documents, total] = await Promise.all([
    listExpiring(session.user.id, addDays(today, within)),
    countDocuments(session.user.id),
  ])

  return Response.json(
    { today, within, total, documents: presentExpiring(documents, today) },
    { headers: NO_STORE },
  )
}
