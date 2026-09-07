import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

/**
 * A fluent Drizzle chain, captured rather than executed. This asserts the
 * shape of the query — one left join, not a second round trip — without a
 * database.
 */
const { select } = vi.hoisted(() => ({ select: vi.fn() }))

vi.mock("@/lib/db", () => ({ db: { select } }))

const { listChildren } = await import("./list")

const row = {
  id: "n1",
  kind: "file" as const,
  name: "photo.jpg",
  mimeType: "image/jpeg",
  size: 1024,
  sha256: "a".repeat(64),
  updatedAt: new Date("2026-09-07T04:01:16.505Z"),
  previewWidth: 512,
  previewHeight: 384,
}

let orderBy: ReturnType<typeof vi.fn>

beforeEach(() => {
  orderBy = vi.fn().mockResolvedValue([row])
  const chain = {
    from: vi.fn().mockReturnThis(),
    leftJoin: vi.fn().mockReturnThis(),
    where: vi.fn().mockReturnThis(),
    orderBy,
  }
  select.mockReturnValue(chain)
})

afterEach(() => vi.clearAllMocks())

describe("listChildren", () => {
  it("reports preview dimensions when a preview exists", async () => {
    const entries = await listChildren("user-1", null)

    expect(entries[0].preview).toEqual({ width: 512, height: 384 })
  })

  /**
   * Null is the grid's whole tile-kind signal, and it has to cover three
   * different situations identically: not media, media the browser could not
   * decode, and files uploaded before previews existed.
   */
  it("reports null when there is no preview", async () => {
    orderBy.mockResolvedValue([{ ...row, previewWidth: null, previewHeight: null }])

    const entries = await listChildren("user-1", null)

    expect(entries[0].preview).toBeNull()
  })

  it("gets previews from a join rather than a second query", async () => {
    await listChildren("user-1", null)

    expect(select).toHaveBeenCalledTimes(1)
    expect(select.mock.results[0].value.leftJoin).toHaveBeenCalledTimes(1)
  })

  it("still hands the client an ISO string it can pass across the boundary", async () => {
    const entries = await listChildren("user-1", null)

    expect(entries[0].updatedAt).toBe("2026-09-07T04:01:16.505Z")
  })
})
