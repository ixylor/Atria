import { and, desc, eq, exists, isNull } from "drizzle-orm"
import { db } from "@/lib/db"
import { bill, billPayment } from "@/lib/db/schema"
import type { Repeat } from "./schedule"
import type { BillRecord, PaymentRecord } from "./views"

export type BillInput = {
  name: string
  amountMinor: number | null
  repeat: Repeat
  firstDueOn: string
  notes: string | null
}

export type PaymentInput = {
  dueOn: string
  paidOn: string
  amountMinor: number
  note: string | null
}

const liveBill = isNull(bill.deletedAt)
const livePayment = isNull(billPayment.deletedAt)

const billColumns = {
  id: bill.id,
  name: bill.name,
  amountMinor: bill.amountMinor,
  currency: bill.currency,
  repeat: bill.repeat,
  firstDueOn: bill.firstDueOn,
  notes: bill.notes,
}

const paymentColumns = {
  id: billPayment.id,
  billId: billPayment.billId,
  dueOn: billPayment.dueOn,
  paidOn: billPayment.paidOn,
  amountMinor: billPayment.amountMinor,
  currency: billPayment.currency,
  note: billPayment.note,
  createdAt: billPayment.createdAt,
}

export async function listBills(ownerId: string): Promise<BillRecord[]> {
  return db
    .select(billColumns)
    .from(bill)
    .where(and(eq(bill.ownerId, ownerId), liveBill))
    .orderBy(bill.name)
}

/**
 * Every live payment of every live bill.
 *
 * All of them rather than a window: status looks back up to twelve
 * occurrences — twelve *years* for a yearly bill — and one person's bills
 * produce hundreds of rows over a decade, not millions. The join drops the
 * payments of a deleted bill, which is what keeps them out of the month
 * summary.
 */
export async function listLivePayments(ownerId: string): Promise<PaymentRecord[]> {
  return db
    .select(paymentColumns)
    .from(billPayment)
    .innerJoin(bill, eq(bill.id, billPayment.billId))
    .where(and(eq(billPayment.ownerId, ownerId), eq(bill.ownerId, ownerId), livePayment, liveBill))
}

/** Null when the bill is not this owner's, or deleted — the caller answers 404. */
export async function getBill(ownerId: string, id: string): Promise<BillRecord | null> {
  const rows = await db
    .select(billColumns)
    .from(bill)
    .where(and(eq(bill.id, id), eq(bill.ownerId, ownerId), liveBill))
    .limit(1)
  return rows[0] ?? null
}

export async function createBill(ownerId: string, input: BillInput): Promise<BillRecord> {
  const [row] = await db
    .insert(bill)
    .values({ ownerId, currency: "INR", ...input })
    .returning(billColumns)
  if (!row) throw new Error("insert into bill returned no row")
  return row
}

/** A full replacement of the editable fields. Null when not this owner's. */
export async function updateBill(ownerId: string, id: string, input: BillInput): Promise<BillRecord | null> {
  const rows = await db
    .update(bill)
    .set({ ...input, updatedAt: new Date() })
    .where(and(eq(bill.id, id), eq(bill.ownerId, ownerId), liveBill))
    .returning(billColumns)
  return rows[0] ?? null
}

/**
 * Soft, as everywhere else. The payments are left alone: they stop counting
 * because every payment read joins on a live bill, and an undelete later would
 * bring the history back intact.
 */
export async function softDeleteBill(ownerId: string, id: string): Promise<boolean> {
  const rows = await db
    .update(bill)
    .set({ deletedAt: new Date() })
    .where(and(eq(bill.id, id), eq(bill.ownerId, ownerId), liveBill))
    .returning({ id: bill.id })
  return rows.length > 0
}

/** Newest first, including the parent check in this query to hide deleted bills. */
export async function listPayments(ownerId: string, billId: string): Promise<PaymentRecord[]> {
  return db
    .select(paymentColumns)
    .from(billPayment)
    .innerJoin(bill, eq(bill.id, billPayment.billId))
    .where(and(eq(billPayment.ownerId, ownerId), eq(billPayment.billId, billId), eq(bill.ownerId, ownerId), livePayment, liveBill))
    .orderBy(desc(billPayment.paidOn), desc(billPayment.createdAt))
}

/**
 * Records one occurrence paid. A second live payment for the same occurrence
 * fails on `bill_payment_bill_due_live` and the driver's error propagates —
 * the route turns it into a 409 with `isUniqueViolation`.
 */
export async function addPayment(ownerId: string, billId: string, input: PaymentInput): Promise<PaymentRecord> {
  const [row] = await db
    .insert(billPayment)
    .values({ ownerId, billId, currency: "INR", ...input })
    .returning(paymentColumns)
  if (!row) throw new Error("insert into bill_payment returned no row")
  return row
}

/** Undo. Soft, so the occurrence becomes payable again and the row survives. */
export async function softDeletePayment(ownerId: string, billId: string, paymentId: string): Promise<boolean> {
  const rows = await db
    .update(billPayment)
    .set({ deletedAt: new Date() })
    .where(
      and(
        eq(billPayment.id, paymentId),
        eq(billPayment.billId, billId),
        eq(billPayment.ownerId, ownerId),
        livePayment,
        exists(db.select({ id: bill.id }).from(bill).where(and(eq(bill.id, billId), eq(bill.ownerId, ownerId), liveBill))),
      ),
    )
    .returning({ id: billPayment.id })
  return rows.length > 0
}
