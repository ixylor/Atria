import { getApiSession } from "@/lib/auth/session"
import { parsePartialDate } from "@/lib/contacts/dates"
import { listOccasionSources } from "@/lib/contacts/occasion-repository"
import { upcomingOccasions } from "@/lib/contacts/occasions"

export const runtime = "nodejs"

export const DEFAULT_WINDOW_DAYS = 14
/** A year ahead is the most that could ever be meant; beyond it every date repeats. */
export const MAX_WINDOW_DAYS = 365

/**
 * A whole number of days within the window, or the default for anything else.
 *
 * The absent and empty cases are checked first because `Number(null)` and
 * `Number("")` are both 0, which is a perfectly valid window meaning "today
 * only" — so without this, omitting the parameter would silently ask for the
 * narrowest window rather than the default one.
 */
function windowDays(raw: string | null): number {
  if (raw === null || raw.trim().length === 0) return DEFAULT_WINDOW_DAYS

  const value = Number(raw)
  if (!Number.isInteger(value) || value < 0) return DEFAULT_WINDOW_DAYS
  return Math.min(value, MAX_WINDOW_DAYS)
}

/**
 * The caller's own date, because only the caller knows its timezone.
 *
 * A phone in Kolkata is already on tomorrow while the server is on today, and
 * a birthday notification that arrives a day late is the whole feature failing.
 * Falling back to the server's UTC date keeps the endpoint usable without the
 * parameter.
 */
function todayFrom(raw: string | null): string {
  if (raw !== null && parsePartialDate(raw)?.hasYear === true) return raw
  return new Date().toISOString().slice(0, 10)
}

/**
 * What is coming up: birthdays, anniversaries and custom dates.
 *
 * One endpoint behind both the today screen and the Android reminder — the
 * notification is the same question asked with a one-day window.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const url = new URL(request.url)
  const today = todayFrom(url.searchParams.get("today"))
  const days = windowDays(url.searchParams.get("days"))

  const sources = await listOccasionSources(session.user.id)

  return Response.json({ today, days, occasions: upcomingOccasions(sources, today, days) })
}
