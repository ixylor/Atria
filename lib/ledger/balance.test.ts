import { describe, expect, it } from "vitest"
import { balanceOf, settlementFor } from "./balance"

const lent = (amountMinor: number) => ({ direction: "lent" as const, amountMinor })
const borrowed = (amountMinor: number) => ({ direction: "borrowed" as const, amountMinor })

describe("balanceOf", () => {
  it("is zero for no entries", () => {
    expect(balanceOf([])).toBe(0)
  })

  it("counts money you gave as owed to you", () => {
    expect(balanceOf([lent(500_00)])).toBe(500_00)
  })

  it("counts money you took as owed by you", () => {
    expect(balanceOf([borrowed(500_00)])).toBe(-500_00)
  })

  // The case a `settled` boolean could never express, and the reason there
  // isn't one.
  it("handles partial repayment", () => {
    expect(balanceOf([lent(5_000_00), borrowed(2_000_00)])).toBe(3_000_00)
  })

  it("is exactly zero once a loan is fully repaid", () => {
    expect(balanceOf([lent(5_000_00), borrowed(2_000_00), borrowed(3_000_00)])).toBe(0)
  })

  // Integers throughout: 0.1 + 0.2 in rupees would not be 0.3.
  it("does not accumulate floating-point error over many entries", () => {
    const entries = Array.from({ length: 300 }, () => lent(10))
    expect(balanceOf(entries)).toBe(3_000)
  })
})

describe("settlementFor", () => {
  it("is null when nothing is owed either way", () => {
    expect(settlementFor(0)).toBeNull()
  })

  // They owe you, so settling is money coming in from them.
  it("settles a debt owed to you with an incoming entry", () => {
    expect(settlementFor(3_000_00)).toEqual({ direction: "borrowed", amountMinor: 3_000_00 })
  })

  // You owe them, so settling is money going out to them.
  it("settles a debt you owe with an outgoing entry", () => {
    expect(settlementFor(-3_000_00)).toEqual({ direction: "lent", amountMinor: 3_000_00 })
  })

  it("produces an entry that zeroes the balance", () => {
    const entries = [lent(5_000_00), borrowed(2_000_00)]
    const settlement = settlementFor(balanceOf(entries))!
    expect(balanceOf([...entries, settlement])).toBe(0)
  })
})
