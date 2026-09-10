import { randomUUID } from "node:crypto"
import { and, eq, inArray, isNotNull, isNull } from "drizzle-orm"
import type { BatchItem } from "drizzle-orm/batch"
import { db } from "@/lib/db"
import { contact, contactField } from "@/lib/db/schema"
import { normaliseFields } from "./fields"
import type { ContactInput } from "./repository"

/** What the phone reports about one contact without sending the whole thing. */
export type SyncEntry = { sourceKey: string; sourceHash: string }

export type SyncedContact = ContactInput & {
  sourceKey: string
  sourceHash: string
}

/**
 * A cap on one request, not on how many contacts a phone may have. A bigger
 * address book simply arrives as more than one call, and this bounds the
 * `in (...)` list the lookup below builds.
 */
export const MAX_PLAN_ENTRIES = 2000
export const MAX_SYNC_BATCH = 200

/**
 * Which of [incoming] the server needs in full.
 *
 * A key is stale when the server has never seen it, or holds a different hash,
 * or holds no hash at all — the last covering rows written before hashes
 * existed.
 *
 * The hash is the device's own and is never recomputed here. It is a change
 * token, not an integrity check: the cost of a wrong one is a missed update
 * rather than corruption, which is what makes trusting it safe, and what makes
 * "Resync everything" (which ignores hashes entirely) the fix.
 */
export function staleSourceKeys(
  known: ReadonlyMap<string, string | null>,
  incoming: readonly SyncEntry[],
): string[] {
  const stale: string[] = []
  const seen = new Set<string>()

  for (const entry of incoming) {
    if (seen.has(entry.sourceKey)) continue
    seen.add(entry.sourceKey)

    const hash = known.get(entry.sourceKey)
    if (hash === undefined || hash === null || hash !== entry.sourceHash) {
      stale.push(entry.sourceKey)
    }
  }

  return stale
}

/** The hashes this owner already holds for the given keys. */
export async function knownHashes(
  ownerId: string,
  sourceKeys: readonly string[],
): Promise<Map<string, string | null>> {
  if (sourceKeys.length === 0) return new Map()

  const rows = await db
    .select({ sourceKey: contact.sourceKey, sourceHash: contact.sourceHash })
    .from(contact)
    .where(
      and(
        eq(contact.ownerId, ownerId),
        isNotNull(contact.sourceKey),
        inArray(contact.sourceKey, [...sourceKeys]),
        isNull(contact.deletedAt),
      ),
    )

  const known = new Map<string, string | null>()
  for (const row of rows) {
    // Non-null by the query's own filter; narrowed because the column is
    // nullable for contacts created in Atria.
    if (row.sourceKey !== null) known.set(row.sourceKey, row.sourceHash)
  }

  return known
}

export async function planSync(ownerId: string, incoming: readonly SyncEntry[]): Promise<string[]> {
  return staleSourceKeys(
    await knownHashes(
      ownerId,
      incoming.map((entry) => entry.sourceKey),
    ),
    incoming,
  )
}

/**
 * Writes a batch of contacts from the phone.
 *
 * Keyed on `sourceKey`, so replaying a batch updates rather than duplicating —
 * which is what makes a failed batch safe for the phone to simply send again.
 *
 * Existing ids are read first because a `db.batch` cannot see its own results,
 * and the fields of an updated contact have to be deleted by contact id before
 * the new ones go in. Contacts created in Atria have a null `sourceKey` and so
 * can never be matched here — sync cannot touch them.
 */
export async function upsertSyncedContacts(
  ownerId: string,
  contacts: readonly SyncedContact[],
): Promise<{ created: number; updated: number }> {
  if (contacts.length === 0) return { created: 0, updated: 0 }

  const existing = await knownIds(
    ownerId,
    contacts.map((row) => row.sourceKey),
  )

  const now = new Date()
  const statements: BatchItem<"pg">[] = []
  let created = 0
  let updated = 0

  for (const row of contacts) {
    const columns = {
      displayName: row.displayName,
      prefix: row.prefix ?? null,
      givenName: row.givenName ?? null,
      middleName: row.middleName ?? null,
      familyName: row.familyName ?? null,
      suffix: row.suffix ?? null,
      nickname: row.nickname ?? null,
      organization: row.organization ?? null,
      jobTitle: row.jobTitle ?? null,
      department: row.department ?? null,
      birthday: row.birthday ?? null,
      birthdayHasYear: row.birthdayHasYear ?? true,
      anniversary: row.anniversary ?? null,
      anniversaryHasYear: row.anniversaryHasYear ?? true,
      notes: row.notes ?? null,
      starred: row.starred ?? false,
      sourceKey: row.sourceKey,
      sourceHash: row.sourceHash,
      lastSyncedAt: now,
    }

    const id = existing.get(row.sourceKey)

    if (id === undefined) {
      const fresh = randomUUID()
      statements.push(db.insert(contact).values({ id: fresh, ownerId, ...columns }))
      statements.push(...fieldStatements(fresh, row, false))
      created += 1
    } else {
      statements.push(
        db
          .update(contact)
          .set({ ...columns, updatedAt: now })
          .where(and(eq(contact.id, id), eq(contact.ownerId, ownerId))),
      )
      statements.push(...fieldStatements(id, row, true))
      updated += 1
    }
  }

  // `db.batch`, never `db.transaction` — the Neon HTTP driver has none. Batch
  // maps to a real transaction server-side, so a half-written contact is not a
  // state the phone can leave behind.
  //
  // The cast is the non-empty-tuple assertion `batch` requires; the array
  // cannot be empty here because `contacts` is not, and every contact
  // contributes at least one statement.
  await db.batch(statements as [BatchItem<"pg">, ...BatchItem<"pg">[]])

  return { created, updated }
}

function fieldStatements(
  contactId: string,
  row: SyncedContact,
  replacing: boolean,
): BatchItem<"pg">[] {
  const statements = []

  if (replacing) {
    statements.push(db.delete(contactField).where(eq(contactField.contactId, contactId)))
  }

  const fields = normaliseFields(row.fields)
  if (fields.length > 0) {
    statements.push(
      db.insert(contactField).values(fields.map((field) => ({ ...field, contactId }))),
    )
  }

  return statements
}

async function knownIds(
  ownerId: string,
  sourceKeys: readonly string[],
): Promise<Map<string, string>> {
  if (sourceKeys.length === 0) return new Map()

  const rows = await db
    .select({ id: contact.id, sourceKey: contact.sourceKey })
    .from(contact)
    .where(
      and(
        eq(contact.ownerId, ownerId),
        isNotNull(contact.sourceKey),
        inArray(contact.sourceKey, [...sourceKeys]),
        isNull(contact.deletedAt),
      ),
    )

  const ids = new Map<string, string>()
  for (const row of rows) {
    if (row.sourceKey !== null) ids.set(row.sourceKey, row.id)
  }

  return ids
}
