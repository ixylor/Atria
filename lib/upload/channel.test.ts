import { describe, expect, it, vi } from "vitest"
import type { Db } from "@/lib/db"
import { pickStorageChannel } from "./channel"

/**
 * A stub standing in for the Drizzle update builder. The real pick is one SQL
 * statement, so what is worth testing here is the contract around it: the
 * returned chat id, the fact that claiming also stamps the row, and the null
 * that means "this user still has to onboard". The SQL itself is checked
 * against Neon separately.
 */
function stubDb(returning: { chatId: string }[]) {
  const chain = {
    set: vi.fn(() => chain),
    where: vi.fn(() => chain),
    returning: vi.fn(async () => returning),
  }
  return { db: { update: vi.fn(() => chain) } as unknown as Db, chain }
}

describe("pickStorageChannel", () => {
  it("returns the chat id of the channel it claimed", async () => {
    const { db } = stubDb([{ chatId: "-1001234567890" }])

    await expect(pickStorageChannel("user-1", db)).resolves.toBe("-1001234567890")
  })

  it("stamps last_used_at as part of claiming, so the claim and the bookkeeping cannot diverge", async () => {
    const { db, chain } = stubDb([{ chatId: "-1001234567890" }])

    await pickStorageChannel("user-1", db)

    expect(chain.set).toHaveBeenCalledWith(expect.objectContaining({ lastUsedAt: expect.any(Date) }))
  })

  // A user with no selected channel is mid-onboarding, not a broken
  // deployment, so the caller needs a value it can turn into a 409.
  it("returns null when the user has selected no channel", async () => {
    const { db } = stubDb([])

    await expect(pickStorageChannel("user-1", db)).resolves.toBeNull()
  })
})
