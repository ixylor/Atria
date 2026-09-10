/**
 * Birthdays and anniversaries are dates that may be missing their year. Every
 * phone lets you save "14 March" without one, and a Postgres `date` cannot
 * represent that — so the encoding is a real date plus a flag.
 *
 * When the year is unknown the date is stored in year 2000, chosen because it
 * is a leap year. In any common year a 29 February birthday would be
 * unrepresentable, and it is exactly the people with that birthday for whom
 * getting this right matters most.
 */
export const PLACEHOLDER_YEAR = 2000

export type PartialDate = {
  /** Always a full ISO date, `yyyy-mm-dd`, placeholder year included. */
  date: string
  hasYear: boolean
}

const FULL = /^(\d{4})-(\d{2})-(\d{2})$/
/** Android's `Event.START_DATE` form for a date with no year. */
const YEARLESS = /^--(\d{2})-(\d{2})$/

export function isLeapYear(year: number): boolean {
  return (year % 4 === 0 && year % 100 !== 0) || year % 400 === 0
}

function isRealDate(year: number, month: number, day: number): boolean {
  if (month < 1 || month > 12 || day < 1) return false
  const lengths = [31, isLeapYear(year) ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31]
  return day <= lengths[month - 1]
}

export function parsePartialDate(raw: string): PartialDate | null {
  const full = FULL.exec(raw)
  if (full) {
    const [, year, month, day] = full
    if (!isRealDate(Number(year), Number(month), Number(day))) return null
    return { date: `${year}-${month}-${day}`, hasYear: true }
  }

  const yearless = YEARLESS.exec(raw)
  if (yearless) {
    const [, month, day] = yearless
    if (!isRealDate(PLACEHOLDER_YEAR, Number(month), Number(day))) return null
    return { date: `${PLACEHOLDER_YEAR}-${month}-${day}`, hasYear: false }
  }

  return null
}

/** The inverse of {@link parsePartialDate}: what a client sends and displays. */
export function formatPartialDate(value: PartialDate): string {
  return value.hasYear ? value.date : `--${value.date.slice(5)}`
}

/**
 * Read off the string rather than through `Date`.
 *
 * `new Date("2000-03-14")` is UTC midnight, so anything that then formats it in
 * a negative-offset timezone gets 13 March. A birthday that moves depending on
 * where the server is running is the bug this avoids.
 */
export function monthDay(value: PartialDate): { month: number; day: number } {
  return {
    month: Number(value.date.slice(5, 7)),
    day: Number(value.date.slice(8, 10)),
  }
}

/**
 * The month and day this occasion falls on in [year].
 *
 * Only 29 February moves: in a common year it is observed on 28 February. Some
 * conventions say 1 March instead; this one keeps the occasion inside its own
 * month. It is a coin flip, decided once here rather than left to each caller.
 */
export function observedMonthDay(
  value: PartialDate,
  year: number,
): { month: number; day: number } {
  const { month, day } = monthDay(value)
  if (month === 2 && day === 29 && !isLeapYear(year)) return { month: 2, day: 28 }
  return { month, day }
}

/**
 * Age reached on the occasion in [year], or null when the year of birth is
 * unknown — the only thing `hasYear` is ever consulted for.
 */
export function ageOn(value: PartialDate, year: number): number | null {
  if (!value.hasYear) return null
  return year - Number(value.date.slice(0, 4))
}
