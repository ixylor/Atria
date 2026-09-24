import { isLeapYear } from "@/lib/contacts/dates"

/**
 * When a bill falls due, and what state it is in.
 *
 * Pure — no clock and no database. `today` is always passed in, because only
 * the phone knows what day it is (see `/api/occasions`). Dates are ISO
 * `yyyy-mm-dd` strings throughout: they compare correctly as strings, and
 * never routing a calendar day through `Date` is what keeps a due date from
 * moving with the server's timezone.
 */

export type Repeat = "monthly" | "yearly" | "once"
export type Schedule = { repeat: Repeat; firstDueOn: string }
export type BillStatus = "overdue" | "due" | "done"
export type BillState = { status: BillStatus; nextDueOn: string | null; daysAway: number | null }

/** Unpaid occurrences older than this many are not nagged about. */
export const OVERDUE_LOOKBACK = 12

type Ymd = { year: number; month: number; day: number }

function parse(iso: string): Ymd {
  return {
    year: Number(iso.slice(0, 4)),
    month: Number(iso.slice(5, 7)),
    day: Number(iso.slice(8, 10)),
  }
}

function format({ year, month, day }: Ymd): string {
  return `${String(year).padStart(4, "0")}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`
}

export function daysInMonth(year: number, month: number): number {
  return [31, isLeapYear(year) ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31][month - 1]
}

/** `to - from` in whole days. Through UTC so no daylight-saving day is 23 hours. */
export function daysBetween(from: string, to: string): number {
  // ISO parsing preserves years 0001–0099; Date.UTC silently adds 1900.
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000)
}

/**
 * The n-th due date, 0 being `firstDueOn`; null when there is none.
 *
 * The day always comes from `firstDueOn`, never from the previous occurrence:
 * a bill on the 31st is on the 28th in February and back on the 31st in March.
 * Clamping covers 29 February yearly bills too — 28 February in common years.
 */
export function occurrenceAt(schedule: Schedule, n: number): string | null {
  if (!Number.isInteger(n) || n < 0) return null
  const first = parse(schedule.firstDueOn)

  if (schedule.repeat === "once") return n === 0 ? schedule.firstDueOn : null

  if (schedule.repeat === "monthly") {
    const index = first.month - 1 + n
    const year = first.year + Math.floor(index / 12)
    // API dates use four-digit years. Returning an expanded year would break
    // lexical ordering and could keep occurrences() looping past its window.
    if (year > 9999) return null
    const month = (index % 12) + 1
    return format({ year, month, day: Math.min(first.day, daysInMonth(year, month)) })
  }

  const year = first.year + n
  if (year > 9999) return null
  return format({
    year,
    month: first.month,
    day: Math.min(first.day, daysInMonth(year, first.month)),
  })
}

/** The largest n whose occurrence is strictly before `date`, or -1. */
export function lastIndexBefore(schedule: Schedule, date: string): number {
  if (schedule.firstDueOn >= date) return -1
  if (schedule.repeat === "once") return 0

  const first = parse(schedule.firstDueOn)
  const target = parse(date)
  // The occurrence in the target's own month (or year). It may be on or after
  // the date, in which case the one before it is the answer — never further
  // back, because consecutive occurrences are a whole month or year apart.
  let n =
    schedule.repeat === "monthly"
      ? (target.year - first.year) * 12 + (target.month - first.month)
      : target.year - first.year
  while (n >= 0 && (occurrenceAt(schedule, n) as string) >= date) n--
  return n
}

/** Every due date in `[from, to]`, inclusive, never before `firstDueOn`. */
export function occurrences(schedule: Schedule, from: string, to: string): string[] {
  if (to < from) return []
  const found: string[] = []
  for (let n = lastIndexBefore(schedule, from) + 1; ; n++) {
    const date = occurrenceAt(schedule, n)
    if (date === null || date > to) break
    found.push(date)
  }
  return found
}

export function isOccurrence(schedule: Schedule, date: string): boolean {
  return occurrences(schedule, date, date).length === 1
}

/**
 * Overdue, due, or done, for `today`.
 *
 * - `overdue`: the earliest unpaid occurrence before today, looking back at
 *   most {@link OVERDUE_LOOKBACK} occurrences; `daysAway` is negative.
 * - `due`: otherwise the earliest unpaid occurrence on or after today. Paid-in-
 *   advance occurrences are skipped; each skip consumes one payment, so the
 *   loop ends within `paid.size + 1` steps.
 * - `done`: only a `once` bill, once paid.
 *
 * `paid` holds the `dueOn` of each live payment. A payment whose date is not an
 * occurrence (the bill was edited afterwards) simply never matches.
 */
export function billState(schedule: Schedule, paid: ReadonlySet<string>, today: string): BillState {
  const last = lastIndexBefore(schedule, today)

  for (let n = Math.max(0, last - OVERDUE_LOOKBACK + 1); n <= last; n++) {
    const date = occurrenceAt(schedule, n) as string
    if (!paid.has(date)) {
      return { status: "overdue", nextDueOn: date, daysAway: daysBetween(today, date) }
    }
  }

  for (let n = last + 1, steps = 0; steps <= paid.size; n++, steps++) {
    const date = occurrenceAt(schedule, n)
    if (date === null) break
    if (!paid.has(date)) {
      return { status: "due", nextDueOn: date, daysAway: daysBetween(today, date) }
    }
  }

  // A repeating bill never becomes paid forever. At the calendar boundary
  // there is simply no next date representable by the API's yyyy-mm-dd.
  return { status: schedule.repeat === "once" ? "done" : "due", nextDueOn: null, daysAway: null }
}
