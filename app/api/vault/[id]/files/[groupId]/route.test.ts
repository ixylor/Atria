import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, loadFilePointer, persistVaultFileId, deleteFileGroup, fetchStoredBytes } =
  vi.hoisted(() => ({
    getApiSession: vi.fn(),
    loadFilePointer: vi.fn(),
    persistVaultFileId: vi.fn(),
    deleteFileGroup: vi.fn(),
    fetchStoredBytes: vi.fn(),
  }))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/vault/files", () => ({ loadFilePointer, persistVaultFileId, deleteFileGroup }))
vi.mock("@/lib/upload/channel", () => ({ pickStorageChannel: vi.fn() }))
vi.mock("@/lib/telegram/fetch-bytes", () => ({ fetchStoredBytes }))

const { GET, DELETE } = await import("./route")
const { encryptVaultBytes } = await import("@/lib/vault/crypto")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const GROUP = "cccccccc-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const params = (id = ID, groupId = GROUP) => ({ params: Promise.resolve({ id, groupId }) })

const request = (query = "", method = "GET") =>
  new Request(`http://localhost:3000/api/vault/${ID}/files/${GROUP}${query}`, { method })

const encrypted = (variant: "original" | "preview") =>
  encryptVaultBytes(new Uint8Array([1, 2, 3]).buffer, {
    ownerId: "user-1",
    documentId: ID,
    groupId: GROUP,
    variant,
  })

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  loadFilePointer.mockResolvedValue({
    fileRowId: "r1",
    chatId: "-100",
    messageId: 7,
    fileId: "f1",
    mimeType: "application/pdf",
  })
  deleteFileGroup.mockResolvedValue(true)
  fetchStoredBytes.mockResolvedValue(encrypted("preview"))
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/vault/[id]/files/[groupId]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(request(), params())).status).toBe(401)
    expect(loadFilePointer).not.toHaveBeenCalled()
  })

  it("serves the preview by default", async () => {
    await GET(request(), params())

    expect(loadFilePointer).toHaveBeenCalledWith("user-1", ID, GROUP, "preview")
  })

  it("serves the original when asked, as the stored type, never cached", async () => {
    fetchStoredBytes.mockResolvedValue(encrypted("original"))
    const response = await GET(request("?variant=original"), params())

    expect(loadFilePointer).toHaveBeenCalledWith("user-1", ID, GROUP, "original")
    expect(response.status).toBe(200)
    expect(response.headers.get("content-type")).toBe("application/pdf")
    expect(response.headers.get("cache-control")).toBe("private, no-store")
    expect(new Uint8Array(await response.arrayBuffer())).toEqual(new Uint8Array([1, 2, 3]))
  })

  it("refuses tampered or unencrypted Telegram bytes", async () => {
    fetchStoredBytes.mockResolvedValue(new Uint8Array([1, 2, 3]).buffer)

    expect((await GET(request("?variant=original"), params())).status).toBe(502)
  })

  it("answers 404 when there is no such file for this owner", async () => {
    loadFilePointer.mockResolvedValue(null)

    expect((await GET(request(), params())).status).toBe(404)
  })

  it("answers 404 for a malformed group without querying", async () => {
    expect((await GET(request(), params(ID, "nope"))).status).toBe(404)
    expect(loadFilePointer).not.toHaveBeenCalled()
  })
})

describe("DELETE /api/vault/[id]/files/[groupId]", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await DELETE(request("", "DELETE"), params())).status).toBe(401)
    expect(deleteFileGroup).not.toHaveBeenCalled()
  })

  it("removes both variants", async () => {
    const response = await DELETE(request("", "DELETE"), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ deleted: true })
    expect(deleteFileGroup).toHaveBeenCalledWith("user-1", ID, GROUP)
  })

  it("answers 404 when nothing of this owner's was removed", async () => {
    deleteFileGroup.mockResolvedValue(false)

    expect((await DELETE(request("", "DELETE"), params())).status).toBe(404)
  })
})
