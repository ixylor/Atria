import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listMediaPage } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  listMediaPage: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({ listMediaPage, MEDIA_PAGE_SIZE: 60 }))

const { GET } = await import("./route")
const { MEDIA_PAGE_SIZE } = await import("./repository")

function request(query = "") {
  return new Request(`http://localhost:3000/api/files/media${query}`)
}

function row(index: number, at = "2026-09-08T10:00:00.000Z") {
  return {
    id: `aaaaaaaa-bbbb-4ccc-8ddd-${String(index).padStart(12, "0")}`,
    name: `IMG_${index}.jpg`,
    size: 1024 + index,
    mimeType: "image/jpeg",
    createdAt: new Date(at),
    width: 1600,
    height: 1200,
  }
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listMediaPage.mockResolvedValue([])
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/files/media", () => {
  it("refuses an anonymous caller before touching the database", async () => {
    getApiSession.mockResolvedValue(null)

    const response = await GET(request())

    expect(response.status).toBe(401)
    expect(listMediaPage).not.toHaveBeenCalled()
  })

  it("returns an empty page for a drive with no files", async () => {
    await expect((await GET(request())).json()).resolves.toEqual({
      items: [],
      nextCursor: null,
    })
  })

  it("carries what a tile needs to draw, with dates as strings", async () => {
    listMediaPage.mockResolvedValue([row(1)])

    await expect((await GET(request())).json()).resolves.toEqual({
      items: [
        {
          id: "aaaaaaaa-bbbb-4ccc-8ddd-000000000001",
          name: "IMG_1.jpg",
          size: 1025,
          mimeType: "image/jpeg",
          createdAt: "2026-09-08T10:00:00.000Z",
          width: 1600,
          height: 1200,
        },
      ],
      nextCursor: null,
    })
  })

  it("starts from the top when no cursor is given", async () => {
    await GET(request())

    expect(listMediaPage).toHaveBeenCalledWith("user-1", null)
  })

  it("offers a cursor only when the page was full", async () => {
    listMediaPage.mockResolvedValue(
      Array.from({ length: MEDIA_PAGE_SIZE }, (_unused, index) => row(index)),
    )

    const body = (await (await GET(request())).json()) as { nextCursor: string | null }

    expect(body.nextCursor).toBe(
      "2026-09-08T10:00:00.000Z|aaaaaaaa-bbbb-4ccc-8ddd-000000000059",
    )
  })

  it("offers no cursor on a short page", async () => {
    listMediaPage.mockResolvedValue([row(1)])

    const body = (await (await GET(request())).json()) as { nextCursor: string | null }

    expect(body.nextCursor).toBeNull()
  })

  /**
   * The compound cursor is the whole point: a burst of photos uploaded
   * together shares a timestamp, and a time-only cursor would either skip
   * them or serve the same page forever.
   */
  it("passes both halves of a cursor through to the query", async () => {
    await GET(request("?cursor=2026-09-08T10:00:00.000Z|aaaaaaaa-bbbb-4ccc-8ddd-000000000007"))

    expect(listMediaPage).toHaveBeenCalledWith("user-1", {
      createdAt: new Date("2026-09-08T10:00:00.000Z"),
      id: "aaaaaaaa-bbbb-4ccc-8ddd-000000000007",
    })
  })

  it.each([
    ["no separator", "2026-09-08T10:00:00.000Z"],
    ["a bad date", "not-a-date|aaaaaaaa-bbbb-4ccc-8ddd-000000000007"],
    ["a bad uuid", "2026-09-08T10:00:00.000Z|nope"],
    ["empty", ""],
  ])("rejects a cursor with %s without querying", async (_label, cursor) => {
    const response = await GET(request(`?cursor=${encodeURIComponent(cursor)}`))

    expect(response.status).toBe(400)
    expect(listMediaPage).not.toHaveBeenCalled()
  })
})
