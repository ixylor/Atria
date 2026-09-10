import { sql } from "drizzle-orm"
import { boolean, date, index, integer, pgTable, text, timestamp, uuid } from "drizzle-orm/pg-core"
import { user } from "./auth"

/**
 * A dated thing: an appointment, a trip, a yearly reminder.
 *
 * Deliberately not modelled on iCalendar. There is no RRULE, no VTIMEZONE and
 * no attendee list, because the only recurrence this space has ever needed is
 * "the same day every year" — which is one boolean rather than a parser.
 */
export const event = pgTable(
  "event",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    ownerId: text("owner_id")
      .notNull()
      .references(() => user.id, { onDelete: "cascade" }),

    title: text("title").notNull(),
    notes: text("notes"),

    /**
     * The day it happens, as `yyyy-mm-dd`.
     *
     * `mode: "string"` for the same reason as `contact.birthday`: the value
     * crosses the server/client boundary as itself, where a `Date` would be
     * re-interpreted in whatever timezone the reader happens to be in.
     */
    startsOn: date("starts_on", { mode: "string" }).notNull(),

    /**
     * Minutes past local midnight — 9:30am is 570 — and null when the event is
     * all-day.
     *
     * An integer rather than a `time` column because this app has no timezone
     * story: there is one owner, every event is in their own day, and a `time`
     * round-trips through `Date` in the driver, which would drag a timezone
     * into a value that never had one. Minutes also make "starts before noon"
     * and "how long is it" ordinary arithmetic.
     */
    startsAtMinutes: integer("starts_at_minutes"),
    /**
     * The end, same units. Kept >= `startsAtMinutes` by the API rather than by
     * a check constraint, so a legacy row can never make a migration fail; the
     * only writer is `lib/events/repository.ts`.
     *
     * 1440 is allowed and means midnight at the end of the day.
     */
    endsAtMinutes: integer("ends_at_minutes"),

    /**
     * Redundant with `startsAtMinutes is null` and stored anyway: it is what a
     * client reads to decide whether to render a time at all, and having it as
     * a column means that decision does not depend on every reader repeating
     * the same null check.
     */
    allDay: boolean("all_day").notNull().default(true),
    /**
     * A birthday-like event: observed on the same month and day every year
     * from `startsOn` onwards. Expanded into concrete dates in
     * `lib/events/expand.ts`, never in SQL — see the note there.
     */
    repeatsYearly: boolean("repeats_yearly").notNull().default(false),

    location: text("location"),

    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
  },
  (t) => [
    // The calendar query: one owner's events in a date window.
    index("event_owner_starts_on").on(t.ownerId, t.startsOn),
    // Repeating events are fetched by owner alone — their `starts_on` is the
    // first occurrence, not the one being looked for — so that read needs an
    // index that does not mention the date at all.
    index("event_owner_live").on(t.ownerId).where(sql`${t.deletedAt} is null`),
  ],
)
