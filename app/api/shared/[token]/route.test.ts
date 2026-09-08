import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { authorizeToken, listAlbumPhotos, touchShareViewed } = vi.hoisted(() => ({
  authorizeToken: vi.fn(),
  listAlbumPhotos: vi.fn(),
  touchShareViewed: vi.fn(),
}))

vi.mock("@/lib/albums/authorize", () => ({ authorizeToken }))
vi.mock("@/lib/albums/repository", () => ({ listAlbumPhotos, touchShareViewed }))

const { GET } = await import("./route")

const TOKEN = "a".repeat(43)

function request() {
  return new Request(`http://localhost:3000/api/shared/${TOKEN}`)
}

function params(token = TOKEN) {
  return { params: Promise.resolve({ token }) }
}

function granted(overrides: { download?: boolean } = {}) {
  return {
    ok: true,
    access: { as: "public", view: true, download: overrides.download ?? true },
    resolved: {
      shareId: "share-1",
      album: { id: "album-1", ownerId: "owner-1", name: "Goa 2026", deletedAt: null },
      share: { kind: "public", telegramUserId: null, allowDownload: true, revokedAt: null },
    },
  }
}

beforeEach(() => {
  authorizeToken.mockResolvedValue(granted())
  listAlbumPhotos.mockResolvedValue([])
  touchShareViewed.mockResolvedValue(undefined)
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/shared/[token]", () => {
  it("serves the album to a viewer with no session", async () => {
    listAlbumPhotos.mockResolvedValue([
      { id: "node-1", name: "IMG_1.jpg", size: 100, mimeType: "image/jpeg", width: 4, height: 3 },
    ])

    const response = await GET(request(), params())

    expect(response.status).toBe(200)
    await expect(response.json()).resolves.toEqual({
      album: { name: "Goa 2026" },
      canDownload: true,
      photos: [
        { id: "node-1", name: "IMG_1.jpg", size: 100, mimeType: "image/jpeg", width: 4, height: 3 },
      ],
    })
  })

  it("answers 404 when the token grants nothing, without reading any photo", async () => {
    authorizeToken.mockResolvedValue({ ok: false })

    const response = await GET(request(), params())

    expect(response.status).toBe(404)
    expect(listAlbumPhotos).not.toHaveBeenCalled()
  })

  /**
   * A revoked link, a deleted album, a token that never existed and a
   * malformed one must be indistinguishable. Anything else lets a caller test
   * whether a link was ever real.
   */
  it("gives the same body for every kind of failure", async () => {
    authorizeToken.mockResolvedValue({ ok: false })

    const response = await GET(request(), params("not-a-token"))

    await expect(response.json()).resolves.toEqual({ error: "not-found" })
  })

  it("reports a view-only share so the client can hide its download buttons", async () => {
    authorizeToken.mockResolvedValue(granted({ download: false }))

    const response = await GET(request(), params())

    await expect(response.json()).resolves.toMatchObject({ canDownload: false })
  })

  it("never names the owner in the response", async () => {
    const response = await GET(request(), params())

    expect(JSON.stringify(await response.json())).not.toContain("owner-1")
  })

  it("reads photos from the album the token resolved to, not from the path", async () => {
    await GET(request(), params())

    expect(listAlbumPhotos).toHaveBeenCalledWith("album-1")
  })

  it("records that the link was opened", async () => {
    await GET(request(), params())

    expect(touchShareViewed).toHaveBeenCalledWith("share-1")
  })

  it("still answers when recording the view fails", async () => {
    touchShareViewed.mockRejectedValue(new Error("db down"))

    const response = await GET(request(), params())

    expect(response.status).toBe(200)
  })

  it("forbids caching, so a revoked link cannot be served from a stale page", async () => {
    const response = await GET(request(), params())

    expect(response.headers.get("cache-control")).toBe("no-store")
  })
})
