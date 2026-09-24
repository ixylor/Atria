import { describe, expect, it } from "vitest"
import {
  groupFiles,
  presentDetail,
  presentExpiring,
  presentList,
  type DocumentRow,
  type FileRow,
} from "./shape"

const TODAY = "2026-09-24"

function doc(over: Partial<DocumentRow> = {}): DocumentRow {
  return {
    id: "d1",
    type: "passport",
    title: null,
    holderContactId: null,
    holderName: null,
    number: "P1234567",
    issuedOn: null,
    expiresOn: null,
    notes: "in the safe",
    createdAt: new Date("2026-01-01T00:00:00Z"),
    updatedAt: new Date("2026-01-01T00:00:00Z"),
    ...over,
  }
}

function file(over: Partial<FileRow> = {}): FileRow {
  return {
    documentId: "d1",
    groupId: "g1",
    variant: "original",
    position: 0,
    fileName: "front.jpg",
    mimeType: "image/jpeg",
    sizeBytes: 2000,
    width: 1200,
    height: 800,
    ...over,
  }
}

describe("groupFiles", () => {
  it("pairs an original with its preview, describing the original", () => {
    const groups = groupFiles([
      file({ variant: "preview", sizeBytes: 90, width: 512, height: 341 }),
      file(),
    ])

    expect(groups).toEqual([
      {
        groupId: "g1",
        position: 0,
        fileName: "front.jpg",
        mimeType: "image/jpeg",
        sizeBytes: 2000,
        width: 1200,
        height: 800,
        hasOriginal: true,
        hasPreview: true,
      },
    ])
  })

  it("keeps a PDF with no preview", () => {
    const [group] = groupFiles([
      file({ mimeType: "application/pdf", width: null, height: null, fileName: "policy.pdf" }),
    ])

    expect(group).toMatchObject({ hasOriginal: true, hasPreview: false, mimeType: "application/pdf" })
  })

  it("describes a group whose original never arrived by its preview", () => {
    const [group] = groupFiles([file({ variant: "preview", sizeBytes: 90 })])

    expect(group).toMatchObject({ hasOriginal: false, hasPreview: true, sizeBytes: 90 })
  })

  it("orders groups by position", () => {
    const groups = groupFiles([
      file({ groupId: "g2", position: 1 }),
      file({ groupId: "g1", position: 0 }),
    ])

    expect(groups.map((g) => g.groupId)).toEqual(["g1", "g2"])
  })
})

describe("presentList", () => {
  it("puts the soonest expiry first and documents that never expire last", () => {
    const list = presentList(
      [
        doc({ id: "never" }),
        doc({ id: "later", expiresOn: "2030-01-01" }),
        doc({ id: "expired", expiresOn: "2026-09-01" }),
        doc({ id: "soon", expiresOn: "2026-10-01" }),
      ],
      [],
      TODAY,
    )

    expect(list.map((d) => d.id)).toEqual(["expired", "soon", "later", "never"])
  })

  it("breaks ties by when the document was added", () => {
    const list = presentList(
      [
        doc({ id: "second", createdAt: new Date("2026-02-01T00:00:00Z") }),
        doc({ id: "first", createdAt: new Date("2026-01-01T00:00:00Z") }),
      ],
      [],
      TODAY,
    )

    expect(list.map((d) => d.id)).toEqual(["first", "second"])
  })

  it("reports status, days left, file count and the first preview", () => {
    const [summary] = presentList(
      [doc({ expiresOn: "2026-10-18", holderContactId: "c1", holderName: "Papa" })],
      [
        file({ groupId: "pdf", position: 0, mimeType: "application/pdf" }),
        file({ groupId: "img", position: 1 }),
        file({ groupId: "img", position: 1, variant: "preview" }),
      ],
      TODAY,
    )

    expect(summary).toEqual({
      id: "d1",
      type: "passport",
      title: null,
      holderContactId: "c1",
      holderName: "Papa",
      number: "P1234567",
      issuedOn: null,
      expiresOn: "2026-10-18",
      status: "soon",
      daysLeft: 24,
      fileCount: 2,
      previewGroupId: "img",
    })
  })

  it("leaves notes out of the list", () => {
    const [summary] = presentList([doc()], [], TODAY)

    expect(summary).not.toHaveProperty("notes")
    expect(summary).toMatchObject({ status: "none", daysLeft: null, fileCount: 0, previewGroupId: null })
  })
})

describe("presentDetail", () => {
  it("includes notes and grouped files", () => {
    const detail = presentDetail(doc(), [file()], TODAY)

    expect(detail.notes).toBe("in the safe")
    expect(detail.files).toHaveLength(1)
    expect(detail).not.toHaveProperty("createdAt")
  })
})

describe("presentExpiring", () => {
  it("names today's milestone and skips documents without an expiry", () => {
    const expiring = presentExpiring(
      [doc({ id: "a", expiresOn: "2026-10-24" }), doc({ id: "b" }), doc({ id: "c", expiresOn: "2026-09-17" })],
      TODAY,
    )

    expect(expiring).toEqual([
      {
        id: "c",
        type: "passport",
        title: null,
        holderName: null,
        expiresOn: "2026-09-17",
        daysLeft: -7,
        status: "expired",
        milestone: "expired-1",
      },
      {
        id: "a",
        type: "passport",
        title: null,
        holderName: null,
        expiresOn: "2026-10-24",
        daysLeft: 30,
        status: "soon",
        milestone: "30",
      },
    ])
  })

  // The reminder list never carries a number: it is read before unlock.
  it("never carries the document number", () => {
    const [item] = presentExpiring([doc({ expiresOn: "2026-10-01" })], TODAY)

    expect(item).not.toHaveProperty("number")
  })
})
