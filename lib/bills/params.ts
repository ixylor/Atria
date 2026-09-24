import { parsePartialDate } from "@/lib/contacts/dates"

export const DEFAULT_WITHIN_DAYS = 3
/** A month ahead is the most a "due soon" question could mean. */
export const MAX_WITHIN_DAYS = 31

/** A full calendar date. Reuses the contact parser, which rejects 2027-02-29. */
export function isFullDate(raw: string): boolean {
  // PostgreSQL dates have no year zero, though the shared contact parser
  // accepts it as a proleptic calendar date.
  return !raw.startsWith("0000-") && parsePartialDate(raw)?.hasYear === true
}

/**
 * The caller's own date, because only the caller knows its timezone — as
 * `/api/occasions` does. Anything unusable falls back to the server's UTC date
 * rather than failing, so the endpoint works without the parameter.
 */
export function todayFrom(raw: string | null): string {
  if (raw !== null && isFullDate(raw)) return raw
  return new Date().toISOString().slice(0, 10)
}

/**
 * A whole number of days, or the default. Absent and blank are checked first
 * because `Number("")` is 0, a valid window meaning "overdue and today only".
 */
export function withinFrom(raw: string | null): number {
  if (raw === null || raw.trim().length === 0) return DEFAULT_WITHIN_DAYS
  const value = Number(raw)
  if (!Number.isInteger(value) || value < 0) return DEFAULT_WITHIN_DAYS
  return Math.min(value, MAX_WITHIN_DAYS)
}
