import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const {
  getApiSession,
  ownsContact,
  currentPhotoSource,
  upsertPhoto,
  loadPhotoPointer,
  persistPhotoFileId,
  clearPhoto,
  pickStorageChannel,
  sendDocument,
  fetchStoredBytes,
} = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  ownsContact: vi.fn(),
  currentPhotoSource: vi.fn(),
  upsertPhoto: vi.fn(),
  loadPhotoPointer: vi.fn(),
  persistPhotoFileId: vi.fn(),
  clearPhoto: vi.fn(),
  pickStorageChannel: vi.fn(),
  sendDocument: vi.fn(),
  fetchStoredBytes: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/contacts/photo", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/lib/contacts/photo")>()),
  ownsContact,
  currentPhotoSource,
  upsertPhoto,
  loadPhotoPointer,
  persistPhotoFileId,
  clearPhoto,
}))
vi.mock("@/lib/upload/channel", () => ({ pickStorageChannel }))
vi.mock("@/lib/telegram/fetch-bytes", () => ({ fetchStoredBytes }))
vi.mock("@/lib/telegram/client", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/lib/telegram/client")>()),
  sendDocument,
}))

const { POST, GET, DELETE } = await import("./route")

const ID = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
const params = (id = ID) => ({ params: Promise.resolve({ id }) })

function upload(query = "?variant=original&w=100&h=100", bytes = new Uint8Array([1, 2, 3])) {
  return new Request(`http://localhost:3000/api/contacts/${ID}/photo${query}`, {
    method: "POST",
    body: bytes,
  })
}

const read = (query = "") =>
  new Request(`http://localhost:3000/api/contacts/${ID}/photo${query}`)

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  ownsContact.mockResolvedValue(true)
  currentPhotoSource.mockResolvedValue(null)
  upsertPhoto.mockResolvedValue(undefined)
  clearPhoto.mockResolvedValue(true)
  pickStorageChannel.mockResolvedValue("-100123")
  sendDocument.mockResolvedValue({
    message_id: 7,
    document: { file_unique_id: "u1", file_id: "f1" },
  })
  loadPhotoPointer.mockResolvedValue({
    photoId: "p1",
    chatId: "-100123",
    messageId: 7,
    fileId: "f1",
    mimeType: "image/png",
    sizeBytes: 3,
  })
  fetchStoredBytes.mockResolvedValue(new Uint8Array([1, 2, 3]).buffer)
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/contacts/[id]/photo", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(upload(), params())).status).toBe(401)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("stores the original", async () => {
    const response = await POST(upload(), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ stored: true })
    expect(upsertPhoto).toHaveBeenCalledWith(
      expect.objectContaining({
        contactId: ID,
        variant: "original",
        source: "manual",
        mimeType: "image/jpeg",
        messageId: 7,
        width: 100,
        height: 100,
      }),
    )
  })

  it("records the declared type so the original is served as itself", async () => {
    await POST(upload("?variant=original&w=100&h=100&type=image/png"), params())

    expect(upsertPhoto).toHaveBeenCalledWith(
      expect.objectContaining({ mimeType: "image/png" }),
    )
  })

  it("refuses a type it will not serve", async () => {
    const response = await POST(
      upload("?variant=original&w=100&h=100&type=image/svg%2Bxml"),
      params(),
    )

    expect(response.status).toBe(415)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  // The owner's own choice outranks the phone's, or every nightly sync would
  // undo it.
  it("keeps a manual photo rather than letting a device sync overwrite it", async () => {
    currentPhotoSource.mockResolvedValue("manual")

    const response = await POST(upload("?variant=original&w=1&h=1&source=device"), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ stored: false, reason: "manual-photo-kept" })
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("lets a manual upload replace a device photo", async () => {
    currentPhotoSource.mockResolvedValue("device")

    await POST(upload(), params())

    expect(upsertPhoto).toHaveBeenCalledWith(expect.objectContaining({ source: "manual" }))
  })

  it("requires a variant", async () => {
    const response = await POST(upload("?w=1&h=1"), params())

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "variant-required" })
  })

  it("requires dimensions, because the server never decodes the image", async () => {
    const response = await POST(upload("?variant=original"), params())

    expect(response.status).toBe(400)
    expect(await response.json()).toEqual({ error: "dimensions-required" })
  })

  it("rejects an empty body", async () => {
    const response = await POST(upload("?variant=original&w=1&h=1", new Uint8Array()), params())

    expect(response.status).toBe(400)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("rejects a preview larger than a preview may be", async () => {
    const tooBig = new Uint8Array(200 * 1024)

    const response = await POST(upload("?variant=preview&w=1&h=1", tooBig), params())

    expect(response.status).toBe(413)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("answers 404 for a contact the caller does not own", async () => {
    ownsContact.mockResolvedValue(false)

    expect((await POST(upload(), params())).status).toBe(404)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("asks the caller to finish onboarding when there is no storage channel", async () => {
    pickStorageChannel.mockResolvedValue(null)

    const response = await POST(upload(), params())

    expect(response.status).toBe(409)
    expect(await response.json()).toEqual({ error: "onboarding-required" })
  })
})

describe("GET /api/contacts/[id]/photo", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(read(), params())).status).toBe(401)
  })

  it("serves the preview by default, since that is what a list wants", async () => {
    const response = await GET(read(), params())

    expect(response.status).toBe(200)
    expect(loadPhotoPointer).toHaveBeenCalledWith("user-1", ID, "preview")
  })

  it("serves the original when asked", async () => {
    await GET(read("?variant=original"), params())

    expect(loadPhotoPointer).toHaveBeenCalledWith("user-1", ID, "original")
  })

  it("answers with the stored type rather than assuming jpeg", async () => {
    const response = await GET(read("?variant=original"), params())

    expect(response.headers.get("content-type")).toBe("image/png")
    expect(response.headers.get("cache-control")).toBe("private, max-age=3600")
  })

  it("answers 404 when there is no photo", async () => {
    loadPhotoPointer.mockResolvedValue(null)

    expect((await GET(read(), params())).status).toBe(404)
  })
})

describe("DELETE /api/contacts/[id]/photo", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await DELETE(read(), params())).status).toBe(401)
    expect(clearPhoto).not.toHaveBeenCalled()
  })

  it("clears both variants", async () => {
    const response = await DELETE(read(), params())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ deleted: true })
    expect(clearPhoto).toHaveBeenCalledWith("user-1", ID)
  })

  it("answers 404 for a contact the caller does not own", async () => {
    clearPhoto.mockResolvedValue(false)

    expect((await DELETE(read(), params())).status).toBe(404)
  })
})
