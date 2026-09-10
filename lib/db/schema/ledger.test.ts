import { describe, expect, it } from "vitest"
import { getTableConfig } from "drizzle-orm/pg-core"
import { ledgerEntry } from "./ledger"

describe("ledger_entry table", () => {
  const config = getTableConfig(ledgerEntry)

  it("is named ledger_entry", () => {
    expect(config.name).toBe("ledger_entry")
  })

  it("has the columns the spec requires", () => {
    expect(config.columns.map((c) => c.name).sort()).toEqual(
      [
        "amount_minor",
        "contact_id",
        "created_at",
        "currency",
        "deleted_at",
        "direction",
        "id",
        "note",
        "occurred_on",
        "owner_id",
      ].sort(),
    )
  })

  // Floats lose money under addition, and adding these up is all this column
  // is for.
  it("stores the amount as an integer count of minor units", () => {
    expect(config.columns.find((c) => c.name === "amount_minor")?.getSQLType()).toBe("bigint")
  })

  // Settling is an entry in the opposite direction, which is what makes
  // partial repayment an ordinary case rather than a special one.
  it("has no settled flag", () => {
    expect(config.columns.map((c) => c.name)).not.toContain("settled")
    expect(config.columns.map((c) => c.name)).not.toContain("settled_at")
  })

  it("defaults the currency so two currencies cannot be silently summed", () => {
    const currency = config.columns.find((c) => c.name === "currency")
    expect(currency?.notNull).toBe(true)
    expect(currency?.hasDefault).toBe(true)
  })

  it("records when the money moved, separately from when it was recorded", () => {
    expect(config.columns.find((c) => c.name === "occurred_on")?.getSQLType()).toBe("date")
    expect(config.columns.find((c) => c.name === "occurred_on")?.notNull).toBe(true)
  })
})
