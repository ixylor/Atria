import { describe, expect, it } from "vitest"
import { getTableConfig } from "drizzle-orm/pg-core"
import { bill, billPayment } from "./bills"

describe("bill table", () => {
  const config = getTableConfig(bill)
  const column = (name: string) => config.columns.find((c) => c.name === name)

  it("is named bill", () => {
    expect(config.name).toBe("bill")
  })

  it("has the columns the spec requires", () => {
    expect(config.columns.map((c) => c.name).sort()).toEqual(
      [
        "amount_minor",
        "created_at",
        "currency",
        "deleted_at",
        "first_due_on",
        "id",
        "name",
        "notes",
        "owner_id",
        "repeat",
        "updated_at",
      ].sort(),
    )
  })

  // Null means "varies": electricity has no expected amount.
  it("stores the expected amount as optional integer paise", () => {
    expect(column("amount_minor")?.getSQLType()).toBe("bigint")
    expect(column("amount_minor")?.notNull).toBe(false)
  })

  it("defaults the currency so two currencies cannot be silently summed", () => {
    expect(column("currency")?.notNull).toBe(true)
    expect(column("currency")?.hasDefault).toBe(true)
  })

  it("anchors every occurrence on a calendar date", () => {
    expect(column("first_due_on")?.getSQLType()).toBe("date")
    expect(column("first_due_on")?.notNull).toBe(true)
  })

  it("indexes each owner's live bills", () => {
    const index = config.indexes.find((i) => i.config.name === "bill_owner_live")
    expect(index).toBeDefined()
    expect(index?.config.where).toBeDefined()
  })
})

describe("bill_payment table", () => {
  const config = getTableConfig(billPayment)
  const column = (name: string) => config.columns.find((c) => c.name === name)

  it("has the columns the spec requires", () => {
    expect(config.columns.map((c) => c.name).sort()).toEqual(
      [
        "amount_minor",
        "bill_id",
        "created_at",
        "currency",
        "deleted_at",
        "due_on",
        "id",
        "note",
        "owner_id",
        "paid_on",
      ].sort(),
    )
  })

  it("always records what was actually paid", () => {
    expect(column("amount_minor")?.getSQLType()).toBe("bigint")
    expect(column("amount_minor")?.notNull).toBe(true)
  })

  // The idempotency guarantee: paying the same occurrence twice is a 409, but
  // an undone (soft-deleted) payment does not block paying it again.
  it("allows one live payment per occurrence", () => {
    const index = config.indexes.find((i) => i.config.name === "bill_payment_bill_due_live")
    expect(index?.config.unique).toBe(true)
    expect(index?.config.columns.map((c) => (c as { name: string }).name)).toEqual([
      "bill_id",
      "due_on",
    ])
    expect(index?.config.where).toBeDefined()
  })

  it("indexes payments by owner and paid date", () => {
    expect(config.indexes.find((i) => i.config.name === "bill_payment_owner_paid")).toBeDefined()
  })
})
