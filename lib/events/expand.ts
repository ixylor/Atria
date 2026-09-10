import { observedMonthDay } from "@/lib/contacts/dates"
import { toUtcDays } from "./window"

/** One row of `event`, as the repository reads it. */
export type StoredEvent = {
  id: string
  title: string
  notes: string | null
  startsOn: string
  startsAtMinutes: number | null
  endsAtMinutes: number | null
  allDay: boolean
  repeatsYearly: boolean
  location: string | null
  createdAt: Date
  updatedAt: Date
}

export type EventOccurrence = StoredEvent & {
  /** The `yyyy-mm-dd` this particular occurrence falls on. */
  date: string
  /**
   * True for every year after the first. The client needs it to say "3rd
   * anniversary" rather than repeating the stored year, and to know that
   * editing this occurrence edits the whole series.
   */
  repeatOccurrence: boolean
}

const pad = (value: number) => String(value).padStart(2, "0")

/**
 * Every occurrence of [events] inside the inclusive window [from]..[to].
 *
 * Done here rather than in SQL, deliberately. A repeat's date is a month/day
 * predicate over a shifting year, which no index can serve, so SQL would buy
 * nothing at one owner's scale; and expressing the 29 February rule in a query
 * would make a second copy of it, when the entire point of `observedMonthDay`
 * is that the rule is written once. `lib/contacts/occasions.ts` splits the work
 * the same way for the same reason.
 */
export function expandEvents(
  events: readonly StoredEvent[],
  from: string,
  to: string,
): EventOccurrence[] {
  const fromDays = toUtcDays(from)
  const toDays = toUtcDays(to)
  const firstYear = Number(from.slice(0, 4))
  const lastYear = Number(to.slice(0, 4))

  const occurrences: EventOccurrence[] = []

  for (const event of events) {
    if (!event.repeatsYearly) {
      const days = toUtcDays(event.startsOn)
      if (days >= fromDays && days <= toDays) {
        occurrences.push({ ...event, date: event.startsOn, repeatOccurrence: false })
      }
      continue
    }

    const startYear = Number(event.startsOn.slice(0, 4))

    for (let year = firstYear; year <= lastYear; year++) {
      // A yearly event does not exist before it was first set: an anniversary
      // dated next year is not yet an anniversary.
      if (year < startYear) continue

      const { month, day } = observedMonthDay({ date: event.startsOn, hasYear: true }, year)
      const date = `${year}-${pad(month)}-${pad(day)}`

      const days = toUtcDays(date)
      // A window rarely covers a whole year, so most years produce a date that
      // falls outside it — the year loop finds candidates, this decides.
      if (days < fromDays || days > toDays) continue

      // Compared as dates rather than as years, so a 29 February event
      // observed on the 28th in its own start year is still the original.
      occurrences.push({ ...event, date, repeatOccurrence: date !== event.startsOn })
    }
  }

  // Day, then all-day events before timed ones, then by start time, then by
  // title. Fully determined, so the same window always renders in the same
  // order rather than in whatever order the database returned the rows.
  return occurrences.sort(
    (a, b) =>
      toUtcDays(a.date) - toUtcDays(b.date) ||
      (a.startsAtMinutes ?? -1) - (b.startsAtMinutes ?? -1) ||
      a.title.localeCompare(b.title),
  )
}
