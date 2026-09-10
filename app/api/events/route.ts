import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { parsePartialDate } from "@/lib/contacts/dates"
import { createEvent, getEvent, listEventOccurrences } from "@/lib/events/repository"
import { resolveWindow } from "@/lib/events/window"

export const runtime = "nodejs"

export const MAX_TITLE = 200
export const MAX_NOTES = 4000
export const MAX_LOCATION = 300

/** Minutes past midnight. 1440 is midnight at the end of the day, an end only. */
const MINUTES_IN_DAY = 24 * 60

/**
 * A full `yyyy-mm-dd`. Parsed rather than merely pattern-matched, so 2026-02-30
 * is rejected here instead of by Postgres; `hasYear` rules out the `--mm-dd`
 * form `parsePartialDate` also accepts, which an event has no meaning for —
 * "every year" is `repeatsYearly`, not a missing year.
 */
export const eventDateSchema = z.string().superRefine((raw, ctx) => {
  if (parsePartialDate(raw)?.hasYear !== true) {
    ctx.addIssue({ code: "custom", message: "not a date" })
  }
})

export const eventBody = z
  .object({
    title: z.string().trim().min(1).max(MAX_TITLE),
    notes: z.string().max(MAX_NOTES).nullish(),
    startsOn: eventDateSchema,
    startsAtMinutes: z
      .number()
      .int()
      .min(0)
      .max(MINUTES_IN_DAY - 1)
      .nullish(),
    endsAtMinutes: z.number().int().min(0).max(MINUTES_IN_DAY).nullish(),
    allDay: z.boolean().optional(),
    repeatsYearly: z.boolean().optional(),
    location: z.string().trim().max(MAX_LOCATION).nullish(),
  })
  // An end with no start is a time nobody can render, and an end before its
  // start is a negative duration. Refused at the edge, so no reader downstream
  // has to defend against either.
  .refine((body) => body.endsAtMinutes == null || body.startsAtMinutes != null, {
    path: ["endsAtMinutes"],
  })
  .refine(
    (body) =>
      body.startsAtMinutes == null ||
      body.endsAtMinutes == null ||
      body.endsAtMinutes >= body.startsAtMinutes,
    { path: ["endsAtMinutes"] },
  )
  // `allDay` is derivable from `startsAtMinutes`, so a body carrying both must
  // agree. Contradictions are refused rather than silently resolved: whichever
  // one we picked would be the one some client meant.
  .refine((body) => body.allDay !== true || body.startsAtMinutes == null, { path: ["allDay"] })
  .refine((body) => body.allDay !== false || body.startsAtMinutes != null, { path: ["allDay"] })

export type EventBody = z.infer<typeof eventBody>

/**
 * A validated body as the repository's input.
 *
 * Every optional becomes explicit here, because both writers replace the row
 * wholesale: a field the body omits is a field the owner cleared.
 */
export function toEventInput(body: EventBody) {
  return {
    title: body.title,
    notes: body.notes ?? null,
    startsOn: body.startsOn,
    startsAtMinutes: body.startsAtMinutes ?? null,
    endsAtMinutes: body.endsAtMinutes ?? null,
    // Derived rather than taken, the two having been checked to agree above.
    allDay: body.startsAtMinutes == null,
    repeatsYearly: body.repeatsYearly ?? false,
    location: body.location ?? null,
  }
}

/**
 * The caller's own date, because only the caller knows its timezone — the same
 * reasoning as `/api/occasions`. It only ever fills in an absent `from`, so a
 * client that sends an explicit window never needs it.
 */
function todayFrom(raw: string | null): string {
  if (raw !== null && parsePartialDate(raw)?.hasYear === true) return raw
  return new Date().toISOString().slice(0, 10)
}

/**
 * The calendar: every occurrence in `[from, to]`, both ends inclusive, with
 * yearly repeats expanded into real dates.
 *
 * The window is echoed back. A client that sent no parameters cannot otherwise
 * know which days it just received, and so cannot tell an empty day from a day
 * it never asked about.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const url = new URL(request.url)

  const resolved = resolveWindow(
    url.searchParams.get("from"),
    url.searchParams.get("to"),
    todayFrom(url.searchParams.get("today")),
  )
  if (!resolved.ok) return Response.json({ error: resolved.error }, { status: 400 })

  const { from, to } = resolved.window

  return Response.json({ from, to, events: await listEventOccurrences(session.user.id, from, to) })
}

export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const parsed = eventBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  const id = await createEvent(session.user.id, toEventInput(parsed.data))

  return Response.json({ event: await getEvent(session.user.id, id) }, { status: 201 })
}
