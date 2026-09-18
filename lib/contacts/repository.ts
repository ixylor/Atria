import { randomUUID } from "node:crypto"
import { and, asc, eq, gt, ilike, inArray, isNull, or, sql } from "drizzle-orm"
import { db } from "@/lib/db"
import { contact, contactField, contactPhoto } from "@/lib/db/schema"
import { decodeCursor, encodeCursor } from "./cursor"
import { normaliseFields, type ContactFieldInput, type NormalisedField } from "./fields"

export const DEFAULT_PAGE_SIZE = 50
export const MAX_PAGE_SIZE = 200

export type ContactSummary = {
  id: string
  displayName: string
  organization: string | null
  starred: boolean
  /** The first phone and email, so a list row renders without a second request. */
  phone: string | null
  email: string | null
  hasPhoto: boolean
}

export type ContactDetail = ContactSummary & {
  prefix: string | null
  givenName: string | null
  middleName: string | null
  familyName: string | null
  suffix: string | null
  nickname: string | null
  jobTitle: string | null
  department: string | null
  notes: string | null
  birthday: string | null
  birthdayHasYear: boolean
  anniversary: string | null
  anniversaryHasYear: boolean
  sourceKey: string | null
  createdAt: Date
  updatedAt: Date
  fields: NormalisedField[]
}

export type ContactInput = {
  displayName: string
  prefix?: string | null
  givenName?: string | null
  middleName?: string | null
  familyName?: string | null
  suffix?: string | null
  nickname?: string | null
  organization?: string | null
  jobTitle?: string | null
  department?: string | null
  birthday?: string | null
  birthdayHasYear?: boolean
  anniversary?: string | null
  anniversaryHasYear?: boolean
  notes?: string | null
  starred?: boolean
  fields: ContactFieldInput[]
}

const live = isNull(contact.deletedAt)

/**
 * `%` and `_` are wildcards in LIKE, so without this a search for "50%" would
 * match every contact and a search for "_" would match all of them too.
 */
function escapeLike(input: string): string {
  return input.replace(/[\\%_]/g, (character) => `\\${character}`)
}

/** The writable columns, with every optional resolved to an explicit value. */
function columns(input: ContactInput) {
  return {
    displayName: input.displayName,
    prefix: input.prefix ?? null,
    givenName: input.givenName ?? null,
    middleName: input.middleName ?? null,
    familyName: input.familyName ?? null,
    suffix: input.suffix ?? null,
    nickname: input.nickname ?? null,
    organization: input.organization ?? null,
    jobTitle: input.jobTitle ?? null,
    department: input.department ?? null,
    birthday: input.birthday ?? null,
    birthdayHasYear: input.birthdayHasYear ?? true,
    anniversary: input.anniversary ?? null,
    anniversaryHasYear: input.anniversaryHasYear ?? true,
    notes: input.notes ?? null,
    starred: input.starred ?? false,
  }
}

/**
 * The summary decorations — first phone, first email, whether a photo exists —
 * fetched for a whole page at once.
 *
 * Two extra queries rather than a lateral join per row: the page is at most
 * [MAX_PAGE_SIZE] contacts, and this reads as what it is.
 */
async function decorate(ids: string[]) {
  if (ids.length === 0) {
    return {
      phones: new Map<string, string>(),
      emails: new Map<string, string>(),
      photos: new Set<string>(),
    }
  }

  const [fields, photos] = await Promise.all([
    db
      .select({
        contactId: contactField.contactId,
        kind: contactField.kind,
        value: contactField.value,
      })
      .from(contactField)
      .where(
        and(
          inArray(contactField.contactId, ids),
          inArray(contactField.kind, ["phone", "email"]),
          eq(contactField.position, 0),
        ),
      ),
    db
      .select({ contactId: contactPhoto.contactId })
      .from(contactPhoto)
      .where(and(inArray(contactPhoto.contactId, ids), eq(contactPhoto.variant, "preview"))),
  ])

  const phones = new Map<string, string>()
  const emails = new Map<string, string>()
  for (const field of fields) {
    if (field.kind === "phone") phones.set(field.contactId, field.value)
    if (field.kind === "email") emails.set(field.contactId, field.value)
  }

  return { phones, emails, photos: new Set(photos.map((row) => row.contactId)) }
}

/**
 * How many contacts match, ignoring pagination.
 *
 * Cheap at a personal address book's scale, so a plain `count(*)` rather than
 * an approximation is worth it: the "N people" a screen wants to show has to
 * be an actual number, not an estimate that drifts from what the list itself
 * shows.
 */
export async function countContacts(ownerId: string, q?: string): Promise<number> {
  const filters = [eq(contact.ownerId, ownerId), live]

  const query = q?.trim()
  if (query !== undefined && query.length > 0) {
    const pattern = `%${escapeLike(query)}%`
    filters.push(
      or(
        ilike(contact.displayName, pattern),
        ilike(contact.organization, pattern),
        sql`exists (select 1 from ${contactField} where ${contactField.contactId} = ${contact.id} and ${contactField.value} ilike ${pattern})`,
      )!,
    )
  }

  const [row] = await db
    .select({ count: sql<number>`count(*)::int` })
    .from(contact)
    .where(and(...filters))

  return row?.count ?? 0
}

/**
 * One page of contacts, ordered by display name.
 *
 * Keyset paging on `(display_name, id)` rather than an offset, so adding a
 * contact while the owner is paging cannot make a row appear twice or not at
 * all.
 */
export async function listContacts(
  ownerId: string,
  options: { q?: string; cursor?: string; limit?: number } = {},
): Promise<{ contacts: ContactSummary[]; nextCursor: string | null; total?: number }> {
  const limit = Math.min(Math.max(options.limit ?? DEFAULT_PAGE_SIZE, 1), MAX_PAGE_SIZE)
  const after = options.cursor ? decodeCursor(options.cursor) : null

  const filters = [eq(contact.ownerId, ownerId), live]

  const query = options.q?.trim()
  if (query !== undefined && query.length > 0) {
    const pattern = `%${escapeLike(query)}%`
    // Matching any field value too, so searching a phone number finds the
    // person. `exists` rather than a join, so one contact stays one row.
    filters.push(
      or(
        ilike(contact.displayName, pattern),
        ilike(contact.organization, pattern),
        sql`exists (select 1 from ${contactField} where ${contactField.contactId} = ${contact.id} and ${contactField.value} ilike ${pattern})`,
      )!,
    )
  }

  if (after) {
    filters.push(
      or(
        gt(contact.displayName, after.displayName),
        and(eq(contact.displayName, after.displayName), gt(contact.id, after.id)),
      )!,
    )
  }

  // One more than asked for: its presence is how we know there is a next page,
  // without a second count query.
  const rows = await db
    .select({
      id: contact.id,
      displayName: contact.displayName,
      organization: contact.organization,
      starred: contact.starred,
    })
    .from(contact)
    .where(and(...filters))
    .orderBy(asc(contact.displayName), asc(contact.id))
    .limit(limit + 1)

  const page = rows.slice(0, limit)
  const last = page[page.length - 1]
  const nextCursor =
    rows.length > limit && last ? encodeCursor({ displayName: last.displayName, id: last.id }) : null

  const { phones, emails, photos } = await decorate(page.map((row) => row.id))

  return {
    contacts: page.map((row) => ({
      ...row,
      phone: phones.get(row.id) ?? null,
      email: emails.get(row.id) ?? null,
      hasPhoto: photos.has(row.id),
    })),
    // Only worth asking on the first page — a client paging further already
    // has the number and re-asking on every scroll would be a count query per
    // page for no new information.
    total: options.cursor ? undefined : await countContacts(ownerId, options.q),
    nextCursor,
  }
}

/** Null both for a contact that does not exist and for one belonging to someone else. */
export async function getContact(ownerId: string, id: string): Promise<ContactDetail | null> {
  const rows = await db
    .select()
    .from(contact)
    .where(and(eq(contact.id, id), eq(contact.ownerId, ownerId), live))
    .limit(1)

  const row = rows[0]
  if (!row) return null

  const fields = await db
    .select({
      kind: contactField.kind,
      label: contactField.label,
      value: contactField.value,
      valueDate: contactField.valueDate,
      valueHasYear: contactField.valueHasYear,
      position: contactField.position,
    })
    .from(contactField)
    .where(eq(contactField.contactId, id))
    .orderBy(asc(contactField.kind), asc(contactField.position))

  const { phones, emails, photos } = await decorate([id])

  return {
    id: row.id,
    displayName: row.displayName,
    organization: row.organization,
    starred: row.starred,
    phone: phones.get(id) ?? null,
    email: emails.get(id) ?? null,
    hasPhoto: photos.has(id),
    prefix: row.prefix,
    givenName: row.givenName,
    middleName: row.middleName,
    familyName: row.familyName,
    suffix: row.suffix,
    nickname: row.nickname,
    jobTitle: row.jobTitle,
    department: row.department,
    notes: row.notes,
    birthday: row.birthday,
    birthdayHasYear: row.birthdayHasYear,
    anniversary: row.anniversary,
    anniversaryHasYear: row.anniversaryHasYear,
    sourceKey: row.sourceKey,
    createdAt: row.createdAt,
    updatedAt: row.updatedAt,
    fields,
  }
}

/**
 * Creates the contact and its fields as one unit.
 *
 * `db.batch`, not `db.transaction`: the Neon HTTP driver has no transactions
 * and throws outright if asked for one. Batch does map to a real transaction
 * server-side, so a failure inserting the fields cannot leave a nameless
 * half-contact behind.
 *
 * The price of batch is that statements cannot read each other's results, so
 * the id is generated here rather than returned by the insert — a v4 uuid from
 * `randomUUID` is the same thing `gen_random_uuid()` would have produced.
 */
export async function createContact(ownerId: string, input: ContactInput): Promise<string> {
  const id = randomUUID()
  const fields = normaliseFields(input.fields)

  const insertContact = db.insert(contact).values({ id, ownerId, ...columns(input) })

  if (fields.length === 0) {
    await db.batch([insertContact])
  } else {
    await db.batch([
      insertContact,
      db.insert(contactField).values(fields.map((field) => ({ ...field, contactId: id }))),
    ])
  }

  return id
}

/**
 * False both for a contact that does not exist and for one belonging to someone
 * else, so the caller answers 404 for each and the two are indistinguishable
 * from outside.
 *
 * Fields are replaced wholesale — delete then insert, in one batch so the
 * contact is never briefly field-less. That is what an edit form submits;
 * per-field patching would need stable field ids round-tripped through the UI
 * for no gain.
 */
export async function updateContact(
  ownerId: string,
  id: string,
  input: ContactInput,
): Promise<boolean> {
  const owned = await db
    .select({ id: contact.id })
    .from(contact)
    .where(and(eq(contact.id, id), eq(contact.ownerId, ownerId), live))
    .limit(1)

  if (owned.length === 0) return false

  const fields = normaliseFields(input.fields)

  const updateRow = db
    .update(contact)
    .set({ ...columns(input), updatedAt: new Date() })
    .where(and(eq(contact.id, id), eq(contact.ownerId, ownerId)))

  const clearFields = db.delete(contactField).where(eq(contactField.contactId, id))

  if (fields.length === 0) {
    await db.batch([updateRow, clearFields])
  } else {
    await db.batch([
      updateRow,
      clearFields,
      db.insert(contactField).values(fields.map((field) => ({ ...field, contactId: id }))),
    ])
  }

  return true
}

/**
 * Soft delete, as `node` and `album` do. The row stays so a later sync cannot
 * silently resurrect a contact the owner deliberately removed, and the partial
 * unique index on `sourceKey` stops covering it.
 */
export async function softDeleteContact(ownerId: string, id: string): Promise<boolean> {
  const deleted = await db
    .update(contact)
    .set({ deletedAt: new Date() })
    .where(and(eq(contact.id, id), eq(contact.ownerId, ownerId), live))
    .returning({ id: contact.id })

  return deleted.length > 0
}
