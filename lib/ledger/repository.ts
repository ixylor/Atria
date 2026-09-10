import { and, desc, eq, isNull, sql } from "drizzle-orm"
import { db } from "@/lib/db"
import { contact, ledgerEntry } from "@/lib/db/schema"
import type { Direction } from "./balance"

export type LedgerEntryRow = {
  id: string
  direction: Direction
  amountMinor: number
  currency: string
  occurredOn: string
  note: string | null
  createdAt: Date
}

export type ContactBalance = {
  contactId: string
  displayName: string
  currency: string
  /** Positive is owed to you, negative you owe. Never zero — those are omitted. */
  balanceMinor: number
}

export type LedgerEntryInput = {
  direction: Direction
  amountMinor: number
  currency: string
  occurredOn: string
  note?: string | null
}

const live = isNull(ledgerEntry.deletedAt)

/**
 * Confirms the contact is this owner's before anything is written against it.
 *
 * Without this, posting an entry with a guessed contact id would let an owner
 * attach money to a row that is not theirs. Every ledger write goes through
 * here first, exactly as every album write goes through `ownedFileIds`.
 */
async function ownsContact(ownerId: string, contactId: string): Promise<boolean> {
  const rows = await db
    .select({ id: contact.id })
    .from(contact)
    .where(and(eq(contact.id, contactId), eq(contact.ownerId, ownerId), isNull(contact.deletedAt)))
    .limit(1)

  return rows.length > 0
}

/** Null when the contact is not this owner's, so the caller answers 404. */
export async function listEntries(
  ownerId: string,
  contactId: string,
): Promise<LedgerEntryRow[] | null> {
  if (!(await ownsContact(ownerId, contactId))) return null

  return db
    .select({
      id: ledgerEntry.id,
      direction: ledgerEntry.direction,
      amountMinor: ledgerEntry.amountMinor,
      currency: ledgerEntry.currency,
      occurredOn: ledgerEntry.occurredOn,
      note: ledgerEntry.note,
      createdAt: ledgerEntry.createdAt,
    })
    .from(ledgerEntry)
    .where(and(eq(ledgerEntry.ownerId, ownerId), eq(ledgerEntry.contactId, contactId), live))
    // Newest movement first, with createdAt breaking ties so two entries on the
    // same day have a stable order rather than whatever the planner returns.
    .orderBy(desc(ledgerEntry.occurredOn), desc(ledgerEntry.createdAt))
}

/** Null when the contact is not this owner's. */
export async function addEntry(
  ownerId: string,
  contactId: string,
  input: LedgerEntryInput,
): Promise<LedgerEntryRow | null> {
  if (!(await ownsContact(ownerId, contactId))) return null

  const inserted = await db
    .insert(ledgerEntry)
    .values({
      ownerId,
      contactId,
      direction: input.direction,
      amountMinor: input.amountMinor,
      currency: input.currency,
      occurredOn: input.occurredOn,
      note: input.note ?? null,
    })
    .returning({
      id: ledgerEntry.id,
      direction: ledgerEntry.direction,
      amountMinor: ledgerEntry.amountMinor,
      currency: ledgerEntry.currency,
      occurredOn: ledgerEntry.occurredOn,
      note: ledgerEntry.note,
      createdAt: ledgerEntry.createdAt,
    })

  return inserted[0] ?? null
}

/**
 * Soft delete, so the history stays readable. A balance that changed because an
 * entry was removed is a question the owner will ask later, and a hard delete
 * cannot answer it.
 */
export async function softDeleteEntry(ownerId: string, entryId: string): Promise<boolean> {
  const deleted = await db
    .update(ledgerEntry)
    .set({ deletedAt: new Date() })
    .where(and(eq(ledgerEntry.id, entryId), eq(ledgerEntry.ownerId, ownerId), live))
    .returning({ id: ledgerEntry.id })

  return deleted.length > 0
}

/**
 * Every person with a non-zero balance.
 *
 * Summed in Postgres rather than by pulling every entry into memory: this is
 * the home page's query and the number of entries grows without bound while the
 * number of people does not. `lent` counts positive and `borrowed` negative,
 * matching `balanceOf` — the two must agree, which is why the expression here
 * is written to mirror it directly.
 *
 * Grouped by currency as well as contact, so a rupee balance and a dollar
 * balance for the same person stay two rows rather than one meaningless sum.
 */
export async function listBalances(ownerId: string): Promise<ContactBalance[]> {
  const balance = sql<number>`sum(
    case when ${ledgerEntry.direction} = 'lent'
      then ${ledgerEntry.amountMinor}
      else -${ledgerEntry.amountMinor}
    end
  )`

  const rows = await db
    .select({
      contactId: ledgerEntry.contactId,
      displayName: contact.displayName,
      currency: ledgerEntry.currency,
      balanceMinor: balance,
    })
    .from(ledgerEntry)
    .innerJoin(contact, eq(contact.id, ledgerEntry.contactId))
    .where(and(eq(ledgerEntry.ownerId, ownerId), live, isNull(contact.deletedAt)))
    .groupBy(ledgerEntry.contactId, contact.displayName, ledgerEntry.currency)
    .having(sql`${balance} <> 0`)
    .orderBy(contact.displayName)

  // Postgres returns sum() as a string for bigint inputs, because the total can
  // outgrow a JS number in the general case. It cannot here — the column itself
  // is capped at 2^53 paise — so this is a narrowing that is safe by
  // construction rather than by hope.
  return rows.map((row) => ({ ...row, balanceMinor: Number(row.balanceMinor) }))
}

/** The balance for one person, in one currency. Zero when there is nothing owed. */
export async function balanceFor(
  ownerId: string,
  contactId: string,
  currency = "INR",
): Promise<number> {
  const balances = await listBalances(ownerId)
  return (
    balances.find((row) => row.contactId === contactId && row.currency === currency)
      ?.balanceMinor ?? 0
  )
}
