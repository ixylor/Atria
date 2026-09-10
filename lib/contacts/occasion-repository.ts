import { and, eq, exists, isNotNull, isNull, or } from "drizzle-orm"
import { db } from "@/lib/db"
import { contact, contactField, contactPhoto } from "@/lib/db/schema"
import type { OccasionSource } from "./occasions"

/**
 * Every contact of this owner that has any date on it at all.
 *
 * Narrowed in the database and then assembled in memory: the filter removes the
 * contacts that can never produce an occasion, and what is left is a small set
 * for one person. The occasion logic itself stays in `occasions.ts`, where it
 * is pure and tested — see the note there on why this is not one clever query.
 */
export async function listOccasionSources(ownerId: string): Promise<OccasionSource[]> {
  const hasDateField = exists(
    db
      .select({ one: contactField.id })
      .from(contactField)
      .where(
        and(
          eq(contactField.contactId, contact.id),
          eq(contactField.kind, "date"),
          isNotNull(contactField.valueDate),
        ),
      ),
  )

  const rows = await db
    .select({
      contactId: contact.id,
      displayName: contact.displayName,
      birthday: contact.birthday,
      birthdayHasYear: contact.birthdayHasYear,
      anniversary: contact.anniversary,
      anniversaryHasYear: contact.anniversaryHasYear,
    })
    .from(contact)
    .where(
      and(
        eq(contact.ownerId, ownerId),
        isNull(contact.deletedAt),
        or(isNotNull(contact.birthday), isNotNull(contact.anniversary), hasDateField)!,
      ),
    )

  if (rows.length === 0) return []

  // Scoped by owner rather than by the ids above: every contact with a date
  // field is already in `rows` by the filter, so the two agree, and an owner
  // predicate keeps these queries off a list that grows with the address book.
  const [dates, photos] = await Promise.all([
    db
      .select({
        contactId: contactField.contactId,
        label: contactField.label,
        valueDate: contactField.valueDate,
        valueHasYear: contactField.valueHasYear,
      })
      .from(contactField)
      .innerJoin(contact, eq(contact.id, contactField.contactId))
      .where(
        and(
          eq(contact.ownerId, ownerId),
          eq(contactField.kind, "date"),
          isNotNull(contactField.valueDate),
        ),
      ),
    db
      .select({ contactId: contactPhoto.contactId })
      .from(contactPhoto)
      .innerJoin(contact, eq(contact.id, contactPhoto.contactId))
      .where(and(eq(contact.ownerId, ownerId), eq(contactPhoto.variant, "preview"))),
  ])

  const customDates = new Map<string, OccasionSource["customDates"]>()
  for (const row of dates) {
    // Non-null by the query's own filter; narrowed here because the column
    // itself is nullable for every other field kind.
    if (row.valueDate === null) continue
    const list = customDates.get(row.contactId) ?? []
    list.push({ label: row.label, date: row.valueDate, hasYear: row.valueHasYear })
    customDates.set(row.contactId, list)
  }

  const withPhoto = new Set(photos.map((row) => row.contactId))

  return rows.map((row) => ({
    ...row,
    hasPhoto: withPhoto.has(row.contactId),
    customDates: customDates.get(row.contactId) ?? [],
  }))
}
