import { sql } from "drizzle-orm"
import { bigint, date, index, pgTable, text, timestamp, uuid } from "drizzle-orm/pg-core"
import { contact } from "./contacts"
import { user } from "./auth"

/**
 * Udhar: money lent to a person or borrowed from them.
 *
 * There is no `settled` column. Settling is an ordinary entry in the opposite
 * direction, so partial repayment needs no special case and the date the money
 * came back survives — see `lib/ledger/balance.ts`.
 */
export const ledgerEntry = pgTable(
  "ledger_entry",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    /**
     * Denormalised from `contact` so the balances query — every person with a
     * non-zero balance — needs no join.
     */
    ownerId: text("owner_id")
      .notNull()
      .references(() => user.id, { onDelete: "cascade" }),
    contactId: uuid("contact_id")
      .notNull()
      .references(() => contact.id, { onDelete: "cascade" }),

    /** Which way the money moved, not who is in debt. See `balance.ts`. */
    direction: text("direction", { enum: ["lent", "borrowed"] }).notNull(),
    /**
     * Minor units — paise. ₹1,250.50 is 125050.
     *
     * An integer, never a numeric and never a float: floats lose money under
     * addition, and adding these up is the only thing this column is for.
     * `mode: "number"` tops out at 2^53 paise, about ninety trillion rupees.
     */
    amountMinor: bigint("amount_minor", { mode: "number" }).notNull(),
    /**
     * Present so two currencies can never be silently summed into one total.
     * There is no currency picker; this is a guard, not a feature.
     */
    currency: text("currency").notNull().default("INR"),

    /** When the money moved, which is often not when it was recorded. */
    occurredOn: date("occurred_on", { mode: "string" }).notNull(),
    note: text("note"),

    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
  },
  (t) => [
    index("ledger_entry_owner_contact").on(t.ownerId, t.contactId, t.occurredOn),
    // The home-page query: every live entry of one owner, grouped per person.
    index("ledger_entry_owner_live").on(t.ownerId).where(sql`${t.deletedAt} is null`),
  ],
)
