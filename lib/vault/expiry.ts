import { toUtcDays } from "@/lib/events/window"

export type ExpiryStatus = "expired" | "soon" | "ok" | "none"

/** Days before expiry that earn a reminder. */
export const MILESTONE_DAYS = [90, 30, 7] as const
/** Inclusive: a document expiring in exactly 30 days is already "soon". */
export const SOON_DAYS = 30
/** Once expired, the reminder repeats on this cadence until the date is edited. */
export const EXPIRED_REPEAT_DAYS = 7

/**
 * Whole days from `today` to `expiresOn`, negative once expired.
 *
 * Computed from the date components in UTC for the reason `toUtcDays`
 * explains: a zone with daylight saving would make some days 23 or 25 hours
 * long and round the answer off by one.
 */
export function daysLeft(expiresOn: string, today: string): number {
  return toUtcDays(expiresOn) - toUtcDays(today)
}

export function expiryStatus(expiresOn: string | null, today: string): ExpiryStatus {
  if (expiresOn === null) return "none"
  const left = daysLeft(expiresOn, today)
  if (left < 0) return "expired"
  if (left <= SOON_DAYS) return "soon"
  return "ok"
}

/**
 * The milestone due on `today`, or null when today is not one.
 *
 * `"90" | "30" | "7"` before, `"0"` on the day, then `"expired-<n>"` every
 * seventh day after it, where n is the number of weeks expired. Only an exact
 * day counts. A phone that was off on the 30-day mark still gets the 7-day
 * one, and dedupe lives on the device (see the Android reminder store).
 */
export function milestoneOn(expiresOn: string | null, today: string): string | null {
  if (expiresOn === null) return null
  const left = daysLeft(expiresOn, today)
  if (left === 0) return "0"
  if (left > 0) return (MILESTONE_DAYS as readonly number[]).includes(left) ? String(left) : null
  const overdue = -left
  return overdue % EXPIRED_REPEAT_DAYS === 0 ? `expired-${overdue / EXPIRED_REPEAT_DAYS}` : null
}
