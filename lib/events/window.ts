import { parsePartialDate } from "@/lib/contacts/dates"

/** A month is what a calendar screen asks for; a day either side is slack. */
export const DEFAULT_WINDOW_DAYS = 30
/**
 * Just over a year, so "the whole of next year" is askable and nothing longer
 * is. The cost of a wide window is not the query — it is the repeat expansion,
 * which produces one row per event per year and is done in memory.
 */
export const MAX_WINDOW_DAYS = 400

const MS_PER_DAY = 24 * 60 * 60 * 1000

/**
 * A `yyyy-mm-dd` string as a count of whole days, built from its own components.
 *
 * Never `new Date(string)`: parsing an ISO date yields UTC midnight, which in
 * any negative-offset zone formats back as the previous day, so a window would
 * silently shift depending on where the server runs. This mirrors the same
 * function in `lib/contacts/occasions.ts`, which is module-private there for
 * exactly the reason it is small enough to have twice rather than to export
 * across features.
 */
export function toUtcDays(date: string): number {
  const year = Number(date.slice(0, 4))
  const month = Number(date.slice(5, 7))
  const day = Number(date.slice(8, 10))
  return Date.UTC(year, month - 1, day) / MS_PER_DAY
}

const pad = (value: number) => String(value).padStart(2, "0")

/** [date] shifted by [days], back through `Date.UTC` so month and year ends carry. */
export function addDays(date: string, days: number): string {
  const shifted = new Date((toUtcDays(date) + days) * MS_PER_DAY)
  return `${shifted.getUTCFullYear()}-${pad(shifted.getUTCMonth() + 1)}-${pad(shifted.getUTCDate())}`
}

export type EventWindow = { from: string; to: string }

export type ResolvedWindow =
  | { ok: true; window: EventWindow }
  | { ok: false; error: "invalid-range" | "window-too-large" }

/**
 * A real `yyyy-mm-dd`, or null.
 *
 * `parsePartialDate` rather than a regex, so 2026-02-30 is refused here instead
 * of by Postgres; `hasYear` rules out its `--mm-dd` form, which a calendar
 * window has no meaning for.
 */
function isoDate(raw: string): string | null {
  return parsePartialDate(raw)?.hasYear === true ? raw : null
}

/**
 * The window a `GET /api/events` call is actually asking about.
 *
 * Malformed parameters are refused rather than quietly replaced by the default,
 * which is the opposite of what `/api/occasions` does with `days`: there, a bad
 * value still yields a sensible list, whereas here it would answer a different
 * question than the one asked and the caller would have no way to tell.
 *
 * [today] is passed in rather than read from the clock so this is testable and
 * so the caller — who alone knows its timezone — decides what today is.
 */
export function resolveWindow(
  rawFrom: string | null,
  rawTo: string | null,
  today: string,
): ResolvedWindow {
  const from = rawFrom === null ? today : isoDate(rawFrom)
  if (from === null) return { ok: false, error: "invalid-range" }

  const to = rawTo === null ? addDays(from, DEFAULT_WINDOW_DAYS) : isoDate(rawTo)
  if (to === null) return { ok: false, error: "invalid-range" }

  const span = toUtcDays(to) - toUtcDays(from)
  if (span < 0) return { ok: false, error: "invalid-range" }
  if (span > MAX_WINDOW_DAYS) return { ok: false, error: "window-too-large" }

  return { ok: true, window: { from, to } }
}
