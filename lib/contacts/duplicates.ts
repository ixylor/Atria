import { and, eq, inArray, isNull } from "drizzle-orm"
import type { BatchItem } from "drizzle-orm/batch"
import { db } from "@/lib/db"
import { contact, contactField, contactPhoto, ledgerEntry } from "@/lib/db/schema"

/** Just enough of a contact to tell whether it is the same person as another. */
export type DuplicateCandidate = {
  id: string
  displayName: string
  organization: string | null
  starred: boolean
  hasPhoto: boolean
  lastSyncedAt: Date | null
  createdAt: Date
  phones: string[]
  emails: string[]
}

export type DuplicateGroup = {
  keep: DuplicateCandidate
  remove: DuplicateCandidate[]
}

/**
 * The last ten digits, so `+91 98765 43210`, `098765 43210` and `9876543210`
 * are one number. Shorter numbers — extensions, short codes — are kept whole.
 */
export function normalisePhone(value: string): string {
  const digits = value.replace(/\D/g, "")
  return digits.length > 10 ? digits.slice(-10) : digits
}

function normaliseText(value: string | null | undefined): string {
  return (value ?? "").normalize("NFKC").toLowerCase().replace(/\s+/g, " ").trim()
}

/**
 * What two copies of one person have in common: the name, the organization and
 * the full set of numbers and addresses, compared loosely.
 *
 * Deliberately strict about the *set* — two people called "Rahul" with
 * different numbers are two people — and deliberately loose about spelling:
 * case, spacing and phone formatting are how the same contact drifts between a
 * phone, a SIM and a Google account, not how different people differ.
 */
export function contactFingerprint(parts: {
  displayName: string
  organization?: string | null
  phones: readonly string[]
  emails: readonly string[]
}): string {
  const phones = [...new Set(parts.phones.map(normalisePhone).filter((p) => p.length > 0))].sort()
  const emails = [...new Set(parts.emails.map(normaliseText).filter((e) => e.length > 0))].sort()

  // Control characters as separators, as `ContactHash` does on the phone: a
  // name cannot contain one, so no two different contacts spell the same key.
  return [
    normaliseText(parts.displayName),
    normaliseText(parts.organization),
    phones.join("\u001e"),
    emails.join("\u001e"),
  ].join("\u001f")
}

/**
 * Which copy survives: one with a photo, then the one the phone synced most
 * recently — so the next sync lands on the row that is kept rather than the one
 * just removed — then the oldest.
 */
function rank(a: DuplicateCandidate, b: DuplicateCandidate): number {
  if (a.hasPhoto !== b.hasPhoto) return a.hasPhoto ? -1 : 1
  const aSynced = a.lastSyncedAt?.getTime() ?? -Infinity
  const bSynced = b.lastSyncedAt?.getTime() ?? -Infinity
  if (aSynced !== bSynced) return bSynced - aSynced
  return a.createdAt.getTime() - b.createdAt.getTime()
}

export function groupDuplicates(candidates: readonly DuplicateCandidate[]): DuplicateGroup[] {
  const byPrint = new Map<string, DuplicateCandidate[]>()

  for (const candidate of candidates) {
    const print = contactFingerprint(candidate)
    const group = byPrint.get(print)
    if (group) group.push(candidate)
    else byPrint.set(print, [candidate])
  }

  const groups: DuplicateGroup[] = []
  for (const group of byPrint.values()) {
    if (group.length < 2) continue
    const [keep, ...remove] = [...group].sort(rank)
    groups.push({ keep, remove })
  }

  // Alphabetical, so the list on the phone reads like the address book.
  return groups.sort((a, b) => a.keep.displayName.localeCompare(b.keep.displayName))
}

/**
 * Every live contact of this owner with its phones and emails.
 *
 * The whole book at once rather than paged: a personal address book is a few
 * thousand rows, and a duplicate can only be found by comparing against all of
 * them.
 */
async function loadCandidates(ownerId: string): Promise<DuplicateCandidate[]> {
  const live = and(eq(contact.ownerId, ownerId), isNull(contact.deletedAt))

  const [rows, fields, photos] = await Promise.all([
    db
      .select({
        id: contact.id,
        displayName: contact.displayName,
        organization: contact.organization,
        starred: contact.starred,
        lastSyncedAt: contact.lastSyncedAt,
        createdAt: contact.createdAt,
      })
      .from(contact)
      .where(live),
    db
      .select({ contactId: contactField.contactId, kind: contactField.kind, value: contactField.value })
      .from(contactField)
      .innerJoin(contact, eq(contact.id, contactField.contactId))
      .where(and(live, inArray(contactField.kind, ["phone", "email"]))),
    db
      .selectDistinct({ contactId: contactPhoto.contactId })
      .from(contactPhoto)
      .innerJoin(contact, eq(contact.id, contactPhoto.contactId))
      .where(live),
  ])

  const phones = new Map<string, string[]>()
  const emails = new Map<string, string[]>()
  for (const field of fields) {
    const target = field.kind === "phone" ? phones : emails
    const list = target.get(field.contactId)
    if (list) list.push(field.value)
    else target.set(field.contactId, [field.value])
  }
  const withPhoto = new Set(photos.map((row) => row.contactId))

  return rows.map((row) => ({
    ...row,
    hasPhoto: withPhoto.has(row.id),
    phones: phones.get(row.id) ?? [],
    emails: emails.get(row.id) ?? [],
  }))
}

export async function findDuplicates(ownerId: string): Promise<DuplicateGroup[]> {
  return groupDuplicates(await loadCandidates(ownerId))
}

/**
 * Keeps one copy of each duplicated person and soft-deletes the rest.
 *
 * Udhar entries recorded against a removed copy move to the kept one first —
 * otherwise removing a duplicate would quietly hide money someone owes you. A
 * star on any copy survives on the kept one for the same reason.
 *
 * Soft delete, like every other contact delete, which is also what stops the
 * phone putting the removed copies back: sync never recreates a contact whose
 * key belongs to a deleted row. See `lib/contacts/sync.ts`.
 */
export async function removeDuplicates(ownerId: string): Promise<{ removed: number }> {
  const groups = await findDuplicates(ownerId)
  if (groups.length === 0) return { removed: 0 }

  const now = new Date()
  const statements: BatchItem<"pg">[] = []
  let removed = 0

  for (const { keep, remove } of groups) {
    const ids = remove.map((row) => row.id)
    removed += ids.length

    statements.push(
      db
        .update(ledgerEntry)
        .set({ contactId: keep.id })
        .where(and(eq(ledgerEntry.ownerId, ownerId), inArray(ledgerEntry.contactId, ids))),
    )

    if (!keep.starred && remove.some((row) => row.starred)) {
      statements.push(
        db
          .update(contact)
          .set({ starred: true, updatedAt: now })
          .where(and(eq(contact.id, keep.id), eq(contact.ownerId, ownerId))),
      )
    }

    statements.push(
      db
        .update(contact)
        .set({ deletedAt: now })
        .where(and(eq(contact.ownerId, ownerId), inArray(contact.id, ids), isNull(contact.deletedAt))),
    )
  }

  // One batch, so a failure part-way cannot leave udhar entries pointing at a
  // contact that was deleted in a later statement that never ran.
  await db.batch(statements as [BatchItem<"pg">, ...BatchItem<"pg">[]])

  return { removed }
}
