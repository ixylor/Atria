import { sql } from "drizzle-orm"
import { bigint, date, index, pgTable, text, timestamp, uniqueIndex, uuid } from "drizzle-orm/pg-core"
import { user } from "./auth"

/**
 * Money that leaves on a schedule: rent, an EMI, a subscription.
 *
 * A bill stores only its anchor — `firstDueOn` and how it repeats. Every due
 * date is computed from that by `lib/bills/schedule.ts` rather than stored, so
 * editing the anchor moves every future occurrence at once and there is no
 * table of generated rows to keep in step.
 */
export const bill = pgTable(
  "bill",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    ownerId: text("owner_id")
      .notNull()
      .references(() => user.id, { onDelete: "cascade" }),
    name: text("name").notNull(),
    /**
     * The expected amount in paise, or null when it varies (electricity). The
     * amount actually paid lives on the payment, prefilled from this.
     */
    amountMinor: bigint("amount_minor", { mode: "number" }),
    /** A guard, not a feature — as on `ledger_entry`. Always INR today. */
    currency: text("currency").notNull().default("INR"),
    repeat: text("repeat", { enum: ["monthly", "yearly", "once"] }).notNull(),
    firstDueOn: date("first_due_on", { mode: "string" }).notNull(),
    notes: text("notes"),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
  },
  (t) => [index("bill_owner_live").on(t.ownerId).where(sql`${t.deletedAt} is null`)],
)

/**
 * One occurrence of a bill, paid.
 *
 * `dueOn` names the occurrence being paid and `paidOn` when the money left —
 * they differ whenever a bill is paid late or early. `ownerId` is denormalised
 * from `bill`, as on `ledger_entry`, so the month summary needs no join to
 * authorise.
 */
export const billPayment = pgTable(
  "bill_payment",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    ownerId: text("owner_id")
      .notNull()
      .references(() => user.id, { onDelete: "cascade" }),
    billId: uuid("bill_id")
      .notNull()
      .references(() => bill.id, { onDelete: "cascade" }),
    dueOn: date("due_on", { mode: "string" }).notNull(),
    paidOn: date("paid_on", { mode: "string" }).notNull(),
    amountMinor: bigint("amount_minor", { mode: "number" }).notNull(),
    currency: text("currency").notNull().default("INR"),
    note: text("note"),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
  },
  (t) => [
    // Idempotency lives in the database, not in the handler: two taps on
    // "Mark paid" racing each other cannot both insert. Partial, so undoing a
    // payment (a soft delete) frees the occurrence to be paid again.
    uniqueIndex("bill_payment_bill_due_live")
      .on(t.billId, t.dueOn)
      .where(sql`${t.deletedAt} is null`),
    index("bill_payment_owner_paid").on(t.ownerId, t.paidOn),
  ],
)
