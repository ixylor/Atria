import { getApiSession } from "@/lib/auth/session"
import { todayFrom, withinFrom } from "@/lib/bills/params"
import { listBills, listLivePayments } from "@/lib/bills/repository"
import { billViews, dueWithin } from "@/lib/bills/views"

export const runtime = "nodejs"

/**
 * What the daily reminder needs: every overdue bill plus those due within
 * `within` days of the phone's `today`. The same views as `GET /api/bills`,
 * filtered, so the notification and the Money tab can never disagree.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const url = new URL(request.url)
  const today = todayFrom(url.searchParams.get("today"))
  const within = withinFrom(url.searchParams.get("within"))

  const [bills, payments] = await Promise.all([
    listBills(session.user.id),
    listLivePayments(session.user.id),
  ])

  return Response.json({ today, within, bills: dueWithin(billViews(bills, payments, today), within) })
}
