import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listManifestPage } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  listManifestPage: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({ listManifestPage, MANIFEST_PAGE_SIZE: 1000 }))

const { GET } = await import("./route")
const { MANIFEST_PAGE_SIZE } = await import("./repository")

function request(query = "") {
  return new Request(`http://localhost:3000/api/files/manifest${query}`)
}

function row(index: number) {
  const suffix = String(index).padStart(12, "0")
  return {
    id: `aaaaaaaa-bbbb-4ccc-8ddd-${suffix}`,
    name: `IMG_${index}.jpg`,
    size: 1024 + index,
    sha256: "a".repeat(64),
  }
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listManifestPage.mockResolvedValue([])
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/files/manifest", () => {
  it("refuses an anonymous caller before touching the database", async () => {
    getApiSession.mockResolvedValue(null)

    const response = await GET(request())

    expect(response.status).toBe(401)
    await expect(response.json()).resolves.toEqual({ error: "unauthorized" })
    expect(listManifestPage).not.toHaveBeenCalled()
  })

  it("returns an empty page for a drive with no files", async () => {
    const response = await GET(request())

    expect(response.status).toBe(200)
    await expect(response.json()).resolves.toEqual({ items: [], nextCursor: null })
  })

  it("queries only the caller's own rows, from the start when no cursor is given", async () => {
    await GET(request())

    expect(listManifestPage).toHaveBeenCalledWith("user-1", null)
  })

  it("passes a well-formed cursor through to the repository", async () => {
    const cursor = "aaaaaaaa-bbbb-4ccc-8ddd-000000000007"

    await GET(request(`?cursor=${cursor}`))

    expect(listManifestPage).toHaveBeenCalledWith("user-1", cursor)
  })

  it("rejects a cursor that is not a uuid without querying", async () => {
    const response = await GET(request("?cursor=not-a-uuid"))

    expect(response.status).toBe(400)
    await expect(response.json()).resolves.toEqual({ error: "invalid-cursor" })
    expect(listManifestPage).not.toHaveBeenCalled()
  })

  it("reports the last id as nextCursor when a full page came back", async () => {
    const rows = Array.from({ length: MANIFEST_PAGE_SIZE }, (_, i) => row(i))
    listManifestPage.mockResolvedValue(rows)

    const body = await (await GET(request())).json()

    expect(body.items).toHaveLength(MANIFEST_PAGE_SIZE)
    expect(body.nextCursor).toBe(rows[MANIFEST_PAGE_SIZE - 1].id)
  })

  it("reports no nextCursor when a partial page came back", async () => {
    listManifestPage.mockResolvedValue([row(0), row(1)])

    const body = await (await GET(request())).json()

    expect(body.items).toHaveLength(2)
    expect(body.nextCursor).toBeNull()
  })

  // A ready row always has a hash — `finalise` writes it in the same statement
  // that sets status='ready'. If one somehow does not, emitting null into a
  // field the Android client has typed as non-null would crash the client, so
  // the row is dropped instead.
  it("drops a ready row with no hash rather than emitting null", async () => {
    listManifestPage.mockResolvedValue([{ ...row(0), sha256: null }, row(1)])

    const body = await (await GET(request())).json()

    expect(body.items).toEqual([
      { id: row(1).id, name: row(1).name, size: row(1).size, sha256: "a".repeat(64) },
    ])
  })

  // The cursor has to come from the raw page, not from the filtered items: if
  // the final row of a full page were dropped for a null hash, deriving the
  // cursor from `items` would re-request the same page forever.
  it("derives nextCursor from the raw page even when its last row was dropped", async () => {
    const rows = Array.from({ length: MANIFEST_PAGE_SIZE }, (_, i) => row(i))
    const last = rows[MANIFEST_PAGE_SIZE - 1]
    rows[MANIFEST_PAGE_SIZE - 1] = { ...last, sha256: null as unknown as string }
    listManifestPage.mockResolvedValue(rows)

    const body = await (await GET(request())).json()

    expect(body.items).toHaveLength(MANIFEST_PAGE_SIZE - 1)
    expect(body.nextCursor).toBe(last.id)
  })
})
