import { describe, expect, it } from "vitest"
import {
  contactFingerprint,
  groupDuplicates,
  normalisePhone,
  type DuplicateCandidate,
} from "./duplicates"

function candidate(overrides: Partial<DuplicateCandidate> & { id: string }): DuplicateCandidate {
  return {
    displayName: "Asha Patel",
    organization: null,
    starred: false,
    hasPhoto: false,
    lastSyncedAt: null,
    createdAt: new Date("2026-01-01T00:00:00Z"),
    phones: ["+91 98765 43210"],
    emails: [],
    ...overrides,
  }
}

describe("normalisePhone", () => {
  it("treats the country code and formatting as noise", () => {
    expect(normalisePhone("+91 98765 43210")).toBe("9876543210")
    expect(normalisePhone("098765-43210")).toBe("9876543210")
    expect(normalisePhone("9876543210")).toBe("9876543210")
  })

  it("keeps a short number whole", () => {
    expect(normalisePhone("100")).toBe("100")
  })
})

describe("contactFingerprint", () => {
  it("ignores case, spacing and phone formatting", () => {
    expect(
      contactFingerprint({ displayName: "Asha  Patel", phones: ["+91 98765 43210"], emails: [] }),
    ).toBe(contactFingerprint({ displayName: "asha patel", phones: ["9876543210"], emails: [] }))
  })

  it("ignores the order and repetition of numbers", () => {
    expect(contactFingerprint({ displayName: "A", phones: ["111", "222", "111"], emails: [] })).toBe(
      contactFingerprint({ displayName: "A", phones: ["222", "111"], emails: [] }),
    )
  })

  // Two people sharing a first name are two people.
  it("tells apart the same name with different numbers", () => {
    expect(contactFingerprint({ displayName: "Rahul", phones: ["111"], emails: [] })).not.toBe(
      contactFingerprint({ displayName: "Rahul", phones: ["222"], emails: [] }),
    )
  })
})

describe("groupDuplicates", () => {
  it("finds nothing when everyone is different", () => {
    expect(
      groupDuplicates([
        candidate({ id: "a" }),
        candidate({ id: "b", displayName: "Someone Else" }),
      ]),
    ).toEqual([])
  })

  it("keeps the most recently synced copy, so the next sync lands on it", () => {
    const [group] = groupDuplicates([
      candidate({ id: "old", lastSyncedAt: new Date("2026-02-01T00:00:00Z") }),
      candidate({ id: "new", lastSyncedAt: new Date("2026-09-01T00:00:00Z") }),
      candidate({ id: "manual" }),
    ])

    expect(group.keep.id).toBe("new")
    expect(group.remove.map((row) => row.id).sort()).toEqual(["manual", "old"])
  })

  it("prefers a copy with a photo over any other", () => {
    const [group] = groupDuplicates([
      candidate({ id: "synced", lastSyncedAt: new Date("2026-09-01T00:00:00Z") }),
      candidate({ id: "pictured", hasPhoto: true }),
    ])

    expect(group.keep.id).toBe("pictured")
  })

  it("falls back to the oldest copy", () => {
    const [group] = groupDuplicates([
      candidate({ id: "later", createdAt: new Date("2026-05-01T00:00:00Z") }),
      candidate({ id: "first", createdAt: new Date("2026-01-01T00:00:00Z") }),
    ])

    expect(group.keep.id).toBe("first")
  })
})
