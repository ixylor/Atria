/**
 * Udhar arithmetic.
 *
 * `direction` describes which way the money moved, not who is in debt:
 * `lent` is money that went out to them, `borrowed` is money that came in from
 * them. A repayment is therefore an ordinary entry in the opposite direction —
 * which is the whole reason there is no `settled` flag on `ledger_entry`.
 *
 * A flag has no answer for partial repayment: lend ₹5,000, receive ₹2,000, and
 * the entry is neither settled nor unsettled. With entries, "settled" simply
 * means the balance is zero, and *when* the money came back is preserved
 * instead of being destroyed by flipping a boolean.
 */
export type Direction = "lent" | "borrowed"

export type BalanceEntry = {
  direction: Direction
  /** Minor units — paise. Never a float: this column's whole job is being summed. */
  amountMinor: number
}

/**
 * Positive means it is owed to you, negative that you owe it.
 *
 * Integer arithmetic throughout, which is the point of storing paise rather
 * than rupees: summing three hundred ten-paise entries in floating point does
 * not reliably give thirty rupees.
 */
export function balanceOf(entries: readonly BalanceEntry[]): number {
  let balance = 0
  for (const entry of entries) {
    balance += entry.direction === "lent" ? entry.amountMinor : -entry.amountMinor
  }
  return balance
}

/**
 * The entry that clears [balance], or null when there is nothing to clear.
 *
 * "Settle up" is not a special operation — it posts this like any other entry,
 * so settling in full and settling in part travel the identical code path.
 */
export function settlementFor(balance: number): BalanceEntry | null {
  if (balance === 0) return null

  return balance > 0
    ? // They owe you, so clearing it is money coming in from them.
      { direction: "borrowed", amountMinor: balance }
    : // You owe them, so clearing it is money going out to them.
      { direction: "lent", amountMinor: -balance }
}
