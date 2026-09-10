import { randomUUID } from "node:crypto"
import { and, eq, gte, isNull, lte, or } from "drizzle-orm"
import { db } from "@/lib/db"
import { event } from "@/lib/db/schema"
import { expandEvents, type EventOccurrence, type StoredEvent } from "./expand"

export type EventInput = {
  title: string
  notes?: string | null
  startsOn: string
  startsAtMinutes?: number | null
  endsAtMinutes?: number | null
  allDay?: boolean
  repeatsYearly?: boolean
  location?: string | null
}

const live = isNull(event.deletedAt)

/** Everything a client is given back. The server-owned columns are not writable. */
const selection = {
  id: event.id,
  title: event.title,
  notes: event.notes,
  startsOn: event.startsOn,
  startsAtMinutes: event.startsAtMinutes,
  endsAtMinutes: event.endsAtMinutes,
  allDay: event.allDay,
  repeatsYearly: event.repeatsYearly,
  location: event.location,
  createdAt: event.createdAt,
  updatedAt: event.updatedAt,
}

/** The writable columns, with every optional resolved to an explicit value. */
function columns(input: EventInput) {
  return {
    title: input.title,
    notes: input.notes ?? null,
    startsOn: input.startsOn,
    startsAtMinutes: input.startsAtMinutes ?? null,
    endsAtMinutes: input.endsAtMinutes ?? null,
    allDay: input.allDay ?? input.startsAtMinutes == null,
    repeatsYearly: input.repeatsYearly ?? false,
    location: input.location ?? null,
  }
}

/**
 * Every occurrence in the inclusive window, repeats expanded.
 *
 * The query fetches candidates, not answers. A one-off is filtered on its own
 * date and an index serves it; a repeating event cannot be, because its
 * `starts_on` is the first occurrence rather than the one being looked for — so
 * every repeat that has begun by the end of the window is read and then sifted
 * by `expandEvents`. That set is small: a repeat is a birthday or an
 * anniversary, and one person has tens of those, not thousands.
 */
export async function listEventOccurrences(
  ownerId: string,
  from: string,
  to: string,
): Promise<EventOccurrence[]> {
  const rows = await db
    .select(selection)
    .from(event)
    .where(
      and(
        eq(event.ownerId, ownerId),
        live,
        or(
          and(eq(event.repeatsYearly, false), gte(event.startsOn, from), lte(event.startsOn, to)),
          and(eq(event.repeatsYearly, true), lte(event.startsOn, to)),
        )!,
      ),
    )

  return expandEvents(rows, from, to)
}

/** Null both for an event that does not exist and for one belonging to someone else. */
export async function getEvent(ownerId: string, id: string): Promise<StoredEvent | null> {
  const rows = await db
    .select(selection)
    .from(event)
    .where(and(eq(event.id, id), eq(event.ownerId, ownerId), live))
    .limit(1)

  return rows[0] ?? null
}

/**
 * The id is generated here rather than read back from the insert, matching
 * `createContact`: the same v4 uuid `gen_random_uuid()` would have produced,
 * and it keeps the call a single statement that needs nothing returned.
 */
export async function createEvent(ownerId: string, input: EventInput): Promise<string> {
  const id = randomUUID()

  await db.insert(event).values({ id, ownerId, ...columns(input) })

  return id
}

/**
 * A wholesale replacement of the writable columns.
 *
 * False both for an event that does not exist and for one belonging to someone
 * else, so the caller answers 404 to each and the two are indistinguishable
 * from outside. The owner predicate is in the `update` itself rather than
 * checked first, so a concurrent delete cannot slip between the two.
 */
export async function updateEvent(
  ownerId: string,
  id: string,
  input: EventInput,
): Promise<boolean> {
  const updated = await db
    .update(event)
    .set({ ...columns(input), updatedAt: new Date() })
    .where(and(eq(event.id, id), eq(event.ownerId, ownerId), live))
    .returning({ id: event.id })

  return updated.length > 0
}

/**
 * Soft delete, as `contact` and `ledger_entry` do: the row survives so a future
 * sync or undo has something to point at, and `live` hides it everywhere else.
 */
export async function softDeleteEvent(ownerId: string, id: string): Promise<boolean> {
  const deleted = await db
    .update(event)
    .set({ deletedAt: new Date() })
    .where(and(eq(event.id, id), eq(event.ownerId, ownerId), live))
    .returning({ id: event.id })

  return deleted.length > 0
}
