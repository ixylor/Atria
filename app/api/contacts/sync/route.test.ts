import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, upsertSyncedContacts } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  upsertSyncedContacts: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/contacts/sync", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/lib/contacts/sync")>()),
  upsertSyncedContacts,
}))
vi.mock("@/lib/contacts/repository", () => ({
  listContacts: vi.fn(),
  createContact: vi.fn(),
  getContact: vi.fn(),
  updateContact: vi.fn(),
  softDeleteContact: vi.fn(),
}))

const { POST } = await import("./route")

function post(body: unknown) {
  return new Request("http://localhost:3000/api/contacts/sync", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  })
}

const asha = {
  sourceKey: "device-1:lookup-a",
  sourceHash: "h1",
  displayName: "Asha Patel",
  birthday: "--03-14",
  fields: [{ kind: "phone", label: "mobile", value: "555" }],
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  upsertSyncedContacts.mockResolvedValue({ created: 1, updated: 0, alreadyBackedUp: 0, deleted: 0 })
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/contacts/sync", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(post({ contacts: [asha] }))).status).toBe(401)
    expect(upsertSyncedContacts).not.toHaveBeenCalled()
  })

  it("upserts a contact from the phone, keeping its sync identity", async () => {
    const response = await POST(post({ contacts: [asha] }))

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ created: 1, updated: 0, alreadyBackedUp: 0, skipped: 0 })
    expect(upsertSyncedContacts).toHaveBeenCalledWith("user-1", [
      expect.objectContaining({
        sourceKey: "device-1:lookup-a",
        sourceHash: "h1",
        displayName: "Asha Patel",
        birthday: "2000-03-14",
        birthdayHasYear: false,
      }),
    ])
  })

  it("carries the fields through", async () => {
    await POST(post({ contacts: [asha] }))

    const [, contacts] = upsertSyncedContacts.mock.calls[0]
    expect(contacts[0].fields).toEqual([
      { kind: "phone", label: "mobile", value: "555", valueDate: null, valueHasYear: true },
    ])
  })

  // Phones accumulate genuinely empty rows; refusing the whole batch over one
  // would leave the phone with no way forward.
  it("skips an unnameable contact instead of failing the batch", async () => {
    upsertSyncedContacts.mockResolvedValue({ created: 1, updated: 0, alreadyBackedUp: 0, deleted: 0 })

    const response = await POST(
      post({
        contacts: [asha, { sourceKey: "device-1:blank", sourceHash: "h2", notes: "" }],
      }),
    )

    expect(await response.json()).toEqual({ created: 1, updated: 0, alreadyBackedUp: 0, skipped: 1 })
    expect(upsertSyncedContacts.mock.calls[0][1]).toHaveLength(1)
  })

  it("accepts an empty batch without touching the database", async () => {
    upsertSyncedContacts.mockResolvedValue({ created: 0, updated: 0, alreadyBackedUp: 0, deleted: 0 })

    const response = await POST(post({ contacts: [] }))

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ created: 0, updated: 0, alreadyBackedUp: 0, skipped: 0 })
  })

  it("rejects a batch larger than one request may carry", async () => {
    const response = await POST(
      post({
        contacts: Array.from({ length: 201 }, (_, index) => ({
          ...asha,
          sourceKey: `device-1:${index}`,
        })),
      }),
    )

    expect(response.status).toBe(400)
    expect(upsertSyncedContacts).not.toHaveBeenCalled()
  })

  // A device id (36-char UUID) plus a colon plus an Android lookup key: a
  // contact aggregated from several accounts (Google, a SIM, WhatsApp, …)
  // produces a lookup key well past 300 characters on a real phone, so the
  // bound has to hold a realistic one, not just a short example.
  it("accepts a source key as long as a heavily-merged phone contact produces", async () => {
    const longSourceKey = "a".repeat(347)
    const response = await POST(post({ contacts: [{ ...asha, sourceKey: longSourceKey }] }))

    expect(response.status).toBe(200)
    expect(upsertSyncedContacts.mock.calls[0][1]).toEqual([
      expect.objectContaining({ sourceKey: longSourceKey }),
    ])
  })

  it("rejects a contact with no sync identity", async () => {
    const withoutKey: Record<string, unknown> = { ...asha }
    delete withoutKey.sourceKey

    const response = await POST(post({ contacts: [withoutKey] }))

    expect(response.status).toBe(400)
    expect(upsertSyncedContacts).not.toHaveBeenCalled()
  })

  it("answers 400 on a body that is not JSON", async () => {
    const response = await POST(
      new Request("http://localhost:3000/api/contacts/sync", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: "{not json",
      }),
    )

    expect(response.status).toBe(400)
    expect(upsertSyncedContacts).not.toHaveBeenCalled()
  })
})
