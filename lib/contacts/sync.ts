import { randomUUID } from "node:crypto"
import { and, eq, inArray, isNotNull, isNull, sql } from "drizzle-orm"
import type { BatchItem } from "drizzle-orm/batch"
import { db } from "@/lib/db"
import { contact, contactField } from "@/lib/db/schema"
import { contactFingerprint } from "./duplicates"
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
  deleted: ReadonlySet<string> = new Set(),
): string[] {
  const stale: string[] = []
  const seen = new Set<string>()

  for (const entry of incoming) {
    if (seen.has(entry.sourceKey)) continue
    seen.add(entry.sourceKey)

    // Deleted in Atria — by hand, or as a removed duplicate. Asking for it
    // again would bring back exactly what the owner just removed.
    if (!known.has(entry.sourceKey) && deleted.has(entry.sourceKey)) continue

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

/**
 * The keys of this owner's deleted contacts, among the given ones.
 *
 * A contact deleted in Atria stays deleted even though the phone still has it.
 * Without this the next sync would find no live row for its key and insert a
 * fresh copy — which is how removing a duplicate would undo itself overnight.
 */
export async function deletedSourceKeys(
  ownerId: string,
  sourceKeys: readonly string[],
): Promise<Set<string>> {
  if (sourceKeys.length === 0) return new Set()

  const rows = await db
    .selectDistinct({ sourceKey: contact.sourceKey })
    .from(contact)
    .where(
      and(
        eq(contact.ownerId, ownerId),
        isNotNull(contact.sourceKey),
        inArray(contact.sourceKey, [...sourceKeys]),
        isNotNull(contact.deletedAt),
      ),
    )

  const deleted = new Set<string>()
  for (const row of rows) if (row.sourceKey !== null) deleted.add(row.sourceKey)
  return deleted
}

/**
 * Re-keys contacts the server already holds under a key the phone no longer
 * uses, when the phone reports an unknown key with the very same hash.
 *
 * This is the case that duplicated whole address books: reinstalling the app
 * (or clearing its data) mints a new device id, and Android reissues a
 * contact's lookup key when accounts re-merge it. Either way the key is new
 * while the contact is not — and `ContactHash` on the phone covers content
 * only, never the key, so an identical hash is an identical contact.
 *
 * Only a row whose current key is absent from [incomingKeys] may be taken: a
 * key the phone still reports belongs to another of its contacts, and taking
 * it would have the two trade the row back and forth on every sync.
 */
async function adoptByHash(
  ownerId: string,
  unknown: readonly SyncEntry[],
  incomingKeys: ReadonlySet<string>,
): Promise<Map<string, string>> {
  const adopted = new Map<string, string>()
  if (unknown.length === 0) return adopted

  const hashes = [...new Set(unknown.map((entry) => entry.sourceHash))]
  const rows = await db
    .select({ id: contact.id, sourceKey: contact.sourceKey, sourceHash: contact.sourceHash })
    .from(contact)
    .where(
      and(
        eq(contact.ownerId, ownerId),
        isNotNull(contact.sourceKey),
        inArray(contact.sourceHash, hashes),
        isNull(contact.deletedAt),
      ),
    )

  const byHash = new Map<string, string[]>()
  for (const row of rows) {
    if (row.sourceKey === null || row.sourceHash === null) continue
    if (incomingKeys.has(row.sourceKey)) continue
    const ids = byHash.get(row.sourceHash)
    if (ids) ids.push(row.id)
    else byHash.set(row.sourceHash, [row.id])
  }

  const statements: BatchItem<"pg">[] = []
  for (const entry of unknown) {
    const id = byHash.get(entry.sourceHash)?.shift()
    if (id === undefined) continue
    adopted.set(entry.sourceKey, entry.sourceHash)
    statements.push(
      db
        .update(contact)
        .set({ sourceKey: entry.sourceKey })
        .where(and(eq(contact.id, id), eq(contact.ownerId, ownerId))),
    )
  }

  if (statements.length > 0) {
    await db.batch(statements as [BatchItem<"pg">, ...BatchItem<"pg">[]])
  }

  return adopted
}

export type SyncPlan = {
  /** Keys the phone must send in full. */
  stale: string[]
  /** Contacts recognised under a new key and re-linked rather than re-sent. */
  adopted: number
}

export async function planSync(ownerId: string, incoming: readonly SyncEntry[]): Promise<SyncPlan> {
  const unique = new Map<string, SyncEntry>()
  for (const entry of incoming) if (!unique.has(entry.sourceKey)) unique.set(entry.sourceKey, entry)
  const keys = [...unique.keys()]

  const [known, deleted] = await Promise.all([
    knownHashes(ownerId, keys),
    deletedSourceKeys(ownerId, keys),
  ])

  const unknown = [...unique.values()].filter(
    (entry) => !known.has(entry.sourceKey) && !deleted.has(entry.sourceKey),
  )
  const adopted = await adoptByHash(ownerId, unknown, new Set(keys))
  for (const [key, hash] of adopted) known.set(key, hash)

  return { stale: staleSourceKeys(known, incoming, deleted), adopted: adopted.size }
}

/**
 * Writes a batch of contacts from the phone.
 *
 * Keyed on `sourceKey`, so replaying a batch updates rather than duplicating —
 * which is what makes a failed batch safe for the phone to simply send again.
 *
 * Existing ids are read first because a `db.batch` cannot see its own results,
 * and the fields of an updated contact have to be deleted by contact id before
 * the new ones go in.
 *
 * A contact the server has no row for is not inserted blindly: if Atria
 * already holds the same person (see [contentMatches]) that row is linked to
 * the new key instead, and counted as already backed up. A contact created in
 * Atria is only ever linked this way — its content is never overwritten by
 * the link — and one that matches nothing stays out of sync's reach. A key
 * that only a deleted contact carries is skipped, never recreated.
 */
export async function upsertSyncedContacts(
  ownerId: string,
  contacts: readonly SyncedContact[],
): Promise<SyncOutcome> {
  const outcome: SyncOutcome = { created: 0, updated: 0, alreadyBackedUp: 0, deleted: 0 }
  if (contacts.length === 0) return outcome

  const keys = contacts.map((row) => row.sourceKey)
  const [existing, deleted] = await Promise.all([
    knownIds(ownerId, keys),
    deletedSourceKeys(ownerId, keys),
  ])

  // Only the rows that would otherwise become brand-new contacts are compared
  // by content — everything else already has its row.
  const fresh = contacts.filter(
    (row) => !existing.has(row.sourceKey) && !deleted.has(row.sourceKey),
  )
  const matches = await contentMatches(ownerId, fresh, new Set(keys))

  const now = new Date()
  const statements: BatchItem<"pg">[] = []

  for (const row of contacts) {
    if (!existing.has(row.sourceKey) && deleted.has(row.sourceKey)) {
      outcome.deleted += 1
      continue
    }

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
    const match = id === undefined ? matches.get(row.sourceKey) : undefined

    if (match?.manual) {
      // Typed or imported in Atria, and identical to this phone contact. It is
      // linked rather than overwritten: the content already agrees, and a
      // hand-made contact's notes and extras are not the phone's to replace.
      statements.push(
        db
          .update(contact)
          .set({ sourceKey: row.sourceKey, sourceHash: row.sourceHash, lastSyncedAt: now })
          .where(and(eq(contact.id, match.id), eq(contact.ownerId, ownerId))),
      )
      outcome.alreadyBackedUp += 1
    } else if (match) {
      // The same person, synced before under another install's key.
      statements.push(
        db
          .update(contact)
          .set({ ...columns, updatedAt: now })
          .where(and(eq(contact.id, match.id), eq(contact.ownerId, ownerId))),
      )
      statements.push(...fieldStatements(match.id, row, true))
      outcome.alreadyBackedUp += 1
    } else if (id === undefined) {
      const created = randomUUID()
      statements.push(db.insert(contact).values({ id: created, ownerId, ...columns }))
      statements.push(...fieldStatements(created, row, false))
      outcome.created += 1
    } else {
      statements.push(
        db
          .update(contact)
          .set({ ...columns, updatedAt: now })
          .where(and(eq(contact.id, id), eq(contact.ownerId, ownerId))),
      )
      statements.push(...fieldStatements(id, row, true))
      outcome.updated += 1
    }
  }

  if (statements.length === 0) return outcome

  // `db.batch`, never `db.transaction` — the Neon HTTP driver has none. Batch
  // maps to a real transaction server-side, so a half-written contact is not a
  // state the phone can leave behind.
  //
  // The cast is the non-empty-tuple assertion `batch` requires; the early
  // return above is what guarantees it.
  await db.batch(statements as [BatchItem<"pg">, ...BatchItem<"pg">[]])

  return outcome
}

export type SyncOutcome = {
  created: number
  updated: number
  /** Linked to a contact Atria already held instead of being inserted again. */
  alreadyBackedUp: number
  /** Deleted in Atria, so deliberately not brought back. */
  deleted: number
}

/** `"${deviceId}:${lookupKey}"` → the device id. Lookup keys may contain colons; device ids never do. */
function deviceOf(sourceKey: string): string {
  const colon = sourceKey.indexOf(":")
  return colon === -1 ? sourceKey : sourceKey.slice(0, colon)
}

/**
 * For each would-be new contact, an existing contact that is the same person
 * by `contactFingerprint` — the second guard against duplicates, after the
 * plan's hash match, for the cases a hash cannot see: a contact brought in by
 * "Import from phone", or one whose phone-side hash drifted.
 *
 * A synced row is only taken when it came from a *different* install and its
 * key is not in this batch. Two identical contacts on one phone are two rows
 * on the phone too, and letting them share one here would have them trade it
 * on every sync.
 */
async function contentMatches(
  ownerId: string,
  fresh: readonly SyncedContact[],
  batchKeys: ReadonlySet<string>,
): Promise<Map<string, { id: string; manual: boolean }>> {
  const matches = new Map<string, { id: string; manual: boolean }>()
  if (fresh.length === 0) return matches

  const names = [...new Set(fresh.map((row) => row.displayName.trim().toLowerCase()))]
  const rows = await db
    .select({
      id: contact.id,
      displayName: contact.displayName,
      organization: contact.organization,
      sourceKey: contact.sourceKey,
    })
    .from(contact)
    .where(
      and(
        eq(contact.ownerId, ownerId),
        isNull(contact.deletedAt),
        inArray(sql`lower(trim(${contact.displayName}))`, names),
      ),
    )
  if (rows.length === 0) return matches

  const fields = await db
    .select({ contactId: contactField.contactId, kind: contactField.kind, value: contactField.value })
    .from(contactField)
    .where(
      and(
        inArray(
          contactField.contactId,
          rows.map((row) => row.id),
        ),
        inArray(contactField.kind, ["phone", "email"]),
      ),
    )

  const byPrint = new Map<string, (typeof rows)[number][]>()
  for (const row of rows) {
    const own = fields.filter((field) => field.contactId === row.id)
    const print = contactFingerprint({
      displayName: row.displayName,
      organization: row.organization,
      phones: own.filter((field) => field.kind === "phone").map((field) => field.value),
      emails: own.filter((field) => field.kind === "email").map((field) => field.value),
    })
    const list = byPrint.get(print)
    if (list) list.push(row)
    else byPrint.set(print, [row])
  }

  const taken = new Set<string>()
  for (const row of fresh) {
    const own = normaliseFields(row.fields)
    const print = contactFingerprint({
      displayName: row.displayName,
      organization: row.organization,
      phones: own.filter((field) => field.kind === "phone").map((field) => field.value),
      emails: own.filter((field) => field.kind === "email").map((field) => field.value),
    })

    const candidate = byPrint.get(print)?.find(
      (existing) =>
        !taken.has(existing.id) &&
        (existing.sourceKey === null ||
          (!batchKeys.has(existing.sourceKey) &&
            deviceOf(existing.sourceKey) !== deviceOf(row.sourceKey))),
    )
    if (!candidate) continue

    taken.add(candidate.id)
    matches.set(row.sourceKey, { id: candidate.id, manual: candidate.sourceKey === null })
  }

  return matches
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
