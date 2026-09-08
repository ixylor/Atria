import { describe, expect, it } from "vitest"
import { decideAccess, type AlbumRow, type ShareRow, type Viewer } from "./access"

const OWNER = "user-owner"

const album: AlbumRow = { id: "album-1", ownerId: OWNER, deletedAt: null }

const owner: Viewer = { userId: OWNER, telegramId: "111" }
const stranger: Viewer = { userId: "user-other", telegramId: "222" }
const anonymous: Viewer = null

function publicShare(overrides: Partial<ShareRow> = {}): ShareRow {
  return {
    kind: "public",
    telegramUserId: null,
    allowDownload: true,
    revokedAt: null,
    ...overrides,
  }
}

function telegramShare(overrides: Partial<ShareRow> = {}): ShareRow {
  return {
    kind: "telegram",
    telegramUserId: "222",
    allowDownload: true,
    revokedAt: null,
    ...overrides,
  }
}

describe("the owner", () => {
  it("sees and downloads their own album with no share at all", () => {
    expect(decideAccess({ album, share: null, viewer: owner })).toEqual({
      as: "owner",
      view: true,
      download: true,
    })
  })

  it("keeps full access through a view-only public share of their own album", () => {
    const access = decideAccess({ album, share: publicShare({ allowDownload: false }), viewer: owner })

    expect(access).toEqual({ as: "owner", view: true, download: true })
  })

  it("loses access to an album they deleted, so a stale link dies with it", () => {
    const deleted = { ...album, deletedAt: new Date() }

    expect(decideAccess({ album: deleted, share: null, viewer: owner }).view).toBe(false)
  })
})

describe("a public link", () => {
  it("lets a stranger view and download when downloads are allowed", () => {
    expect(decideAccess({ album, share: publicShare(), viewer: stranger })).toEqual({
      as: "public",
      view: true,
      download: true,
    })
  })

  it("works for someone with no account at all — that is the point of it", () => {
    expect(decideAccess({ album, share: publicShare(), viewer: anonymous }).view).toBe(true)
  })

  it("withholds downloads when the owner shared view-only", () => {
    const access = decideAccess({ album, share: publicShare({ allowDownload: false }), viewer: anonymous })

    expect(access).toEqual({ as: "public", view: true, download: false })
  })

  it("stops working the moment it is revoked", () => {
    const access = decideAccess({ album, share: publicShare({ revokedAt: new Date() }), viewer: anonymous })

    expect(access).toEqual({ as: "none", view: false, download: false })
  })

  it("dies with the album it points at", () => {
    const deleted = { ...album, deletedAt: new Date() }

    expect(decideAccess({ album: deleted, share: publicShare(), viewer: anonymous }).view).toBe(false)
  })
})

describe("a Telegram share", () => {
  it("admits the account it names", () => {
    expect(decideAccess({ album, share: telegramShare(), viewer: stranger })).toEqual({
      as: "recipient",
      view: true,
      download: true,
    })
  })

  it("refuses a signed-in user whose Telegram id is a different one", () => {
    const other: Viewer = { userId: "user-third", telegramId: "999" }

    expect(decideAccess({ album, share: telegramShare(), viewer: other }).view).toBe(false)
  })

  it("refuses an anonymous viewer even though the share exists", () => {
    expect(decideAccess({ album, share: telegramShare(), viewer: anonymous }).view).toBe(false)
  })

  /**
   * The dangerous case: a user row with no Telegram id must not match a share
   * row that also has none. Null is "unknown", never "equal".
   */
  it("refuses a viewer with no Telegram id against a share with no recipient", () => {
    const unlinked: Viewer = { userId: "user-unlinked", telegramId: null }
    const malformed = telegramShare({ telegramUserId: null })

    expect(decideAccess({ album, share: malformed, viewer: unlinked }).view).toBe(false)
  })

  it("honours a view-only grant", () => {
    const access = decideAccess({
      album,
      share: telegramShare({ allowDownload: false }),
      viewer: stranger,
    })

    expect(access).toEqual({ as: "recipient", view: true, download: false })
  })

  it("stops working when revoked", () => {
    const access = decideAccess({
      album,
      share: telegramShare({ revokedAt: new Date() }),
      viewer: stranger,
    })

    expect(access.view).toBe(false)
  })
})

describe("no grant at all", () => {
  it("refuses a stranger with no share", () => {
    expect(decideAccess({ album, share: null, viewer: stranger })).toEqual({
      as: "none",
      view: false,
      download: false,
    })
  })

  it("refuses an anonymous viewer with no share", () => {
    expect(decideAccess({ album, share: null, viewer: anonymous }).view).toBe(false)
  })
})
