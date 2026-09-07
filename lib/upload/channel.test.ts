import { describe, expect, it, vi } from "vitest"
import type { Db } from "@/lib/db"
import { NoStorageChannelError, pickStorageChannel } from "./channel"

/**
 * A stub standing in for the Drizzle update builder. The real round-robin is
 * one SQL statement, so what is worth testing here is the contract around it:
 * the returned chat id, the fact that claiming also stamps the row, and the
 * failure when nothing is active. The SQL itself is checked against Neon
 * separately.
 */
function stubDb(returning: { chatId: string }[]) {
  const chain = {
    set: vi.fn(() => chain),
    where: vi.fn(() => chain),
    returning: vi.fn(async () => returning),
  }
  const select = vi.fn(() => ({
    from: () => ({ where: () => ({ orderBy: () => ({ limit: () => ({}) }) }) }),
  }))
  return { db: { update: vi.fn(() => chain), select } as unknown as Db, chain }
}

describe("pickStorageChannel", () => {
  it("returns the chat id of the channel it claimed", async () => {
    const { db } = stubDb([{ chatId: "-1001234567890" }])

    await expect(pickStorageChannel(db)).resolves.toBe("-1001234567890")
  })

  it("stamps last_used_at as part of claiming, so the claim and the bookkeeping cannot diverge", async () => {
    const { db, chain } = stubDb([{ chatId: "-1001234567890" }])

    await pickStorageChannel(db)

    expect(chain.set).toHaveBeenCalledWith(expect.objectContaining({ lastUsedAt: expect.any(Date) }))
  })

  it("fails loudly when no active channel exists instead of uploading nowhere", async () => {
    const { db } = stubDb([])

    await expect(pickStorageChannel(db)).rejects.toBeInstanceOf(NoStorageChannelError)
  })
})
