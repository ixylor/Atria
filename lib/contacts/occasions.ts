import { ageOn, observedMonthDay, type PartialDate } from "./dates"

export type OccasionKind = "birthday" | "anniversary" | "custom"

/** One contact's dates, as the repository reads them. */
export type OccasionSource = {
  contactId: string
  displayName: string
  hasPhoto: boolean
  birthday: string | null
  birthdayHasYear: boolean
  anniversary: string | null
  anniversaryHasYear: boolean
  /** `contact_field` rows of kind `date`. */
  customDates: { label: string | null; date: string; hasYear: boolean }[]
}

export type Occasion = {
  contactId: string
  displayName: string
  hasPhoto: boolean
  kind: OccasionKind
  label: string | null
  /** The date it is observed on, in the year it next falls. */
  date: string
  daysAway: number
  /** Null whenever the original year is unknown. */
  turningAge: number | null
}

const MS_PER_DAY = 24 * 60 * 60 * 1000

/**
 * Dates are handled as `yyyy-mm-dd` strings and compared as UTC midnights built
 * from their own components.
 *
 * Never `new Date(string)` and never `Date.now()`: parsing an ISO date yields
 * UTC midnight, which in any negative-offset zone is the previous day, and a
 * birthday that moves depending on where the server runs is the bug this whole
 * module exists to avoid. The caller decides what "today" is and passes it in,
 * which also makes every case below testable.
 */
function toUtcDays(date: string): number {
  const year = Number(date.slice(0, 4))
  const month = Number(date.slice(5, 7))
  const day = Number(date.slice(8, 10))
  return Date.UTC(year, month - 1, day) / MS_PER_DAY
}

const pad = (value: number) => String(value).padStart(2, "0")

/**
 * The next time [value] comes round on or after [today], as an observed date.
 *
 * This year and next are both tried, which is what makes the window wrap from
 * December into January — a plain month/day comparison would report a January
 * birthday as ten months past rather than five days off.
 */
function nextOccurrence(
  value: PartialDate,
  today: string,
): { date: string; daysAway: number; year: number } | null {
  const todayDays = toUtcDays(today)
  const thisYear = Number(today.slice(0, 4))

  for (const year of [thisYear, thisYear + 1]) {
    const { month, day } = observedMonthDay(value, year)
    const date = `${year}-${pad(month)}-${pad(day)}`
    const daysAway = toUtcDays(date) - todayDays
    if (daysAway >= 0) return { date, daysAway, year }
  }

  return null
}

function occasionFrom(
  source: OccasionSource,
  kind: OccasionKind,
  label: string | null,
  value: PartialDate,
  today: string,
  days: number,
): Occasion | null {
  const next = nextOccurrence(value, today)
  if (!next || next.daysAway > days) return null

  return {
    contactId: source.contactId,
    displayName: source.displayName,
    hasPhoto: source.hasPhoto,
    kind,
    label,
    date: next.date,
    daysAway: next.daysAway,
    turningAge: ageOn(value, next.year),
  }
}

/**
 * Everything happening between [today] and [days] later, inclusive at both ends
 * — so `days: 0` means today alone.
 *
 * Computed here rather than in SQL. A month/day predicate cannot use an index
 * anyway, so SQL would buy no speed at one owner's few thousand contacts; and
 * doing it here keeps the 29 February rule in `dates.ts` as the single place it
 * is written, instead of duplicating it into a query where it could drift.
 */
export function upcomingOccasions(
  sources: readonly OccasionSource[],
  today: string,
  days: number,
): Occasion[] {
  const occasions: Occasion[] = []

  for (const source of sources) {
    if (source.birthday) {
      const occasion = occasionFrom(
        source,
        "birthday",
        null,
        { date: source.birthday, hasYear: source.birthdayHasYear },
        today,
        days,
      )
      if (occasion) occasions.push(occasion)
    }

    if (source.anniversary) {
      const occasion = occasionFrom(
        source,
        "anniversary",
        null,
        { date: source.anniversary, hasYear: source.anniversaryHasYear },
        today,
        days,
      )
      if (occasion) occasions.push(occasion)
    }

    for (const custom of source.customDates) {
      const occasion = occasionFrom(
        source,
        "custom",
        custom.label,
        { date: custom.date, hasYear: custom.hasYear },
        today,
        days,
      )
      if (occasion) occasions.push(occasion)
    }
  }

  // Soonest first; ties by name so the order is stable rather than whatever the
  // database happened to return.
  return occasions.sort(
    (a, b) => a.daysAway - b.daysAway || a.displayName.localeCompare(b.displayName),
  )
}
