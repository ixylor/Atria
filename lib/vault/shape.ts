import { daysLeft, expiryStatus, milestoneOn, type ExpiryStatus } from "./expiry"
import type { VaultDocumentType } from "./rules"

/** A live document as the repository reads it, holder name joined in. */
export type DocumentRow = {
  id: string
  type: VaultDocumentType
  title: string | null
  holderContactId: string | null
  holderName: string | null
  number: string | null
  issuedOn: string | null
  expiresOn: string | null
  notes: string | null
  createdAt: Date
  updatedAt: Date
}

export type FileRow = {
  documentId: string
  groupId: string
  variant: "original" | "preview"
  position: number
  fileName: string | null
  mimeType: string
  sizeBytes: number
  width: number | null
  height: number | null
}

/** One file as the owner sees it: an original, and a preview if there is one. */
export type VaultFileGroup = {
  groupId: string
  position: number
  fileName: string | null
  mimeType: string
  sizeBytes: number
  width: number | null
  height: number | null
  hasOriginal: boolean
  hasPreview: boolean
}

type Expiry = { status: ExpiryStatus; daysLeft: number | null }

export type VaultDocumentSummary = Omit<DocumentRow, "notes" | "createdAt" | "updatedAt"> &
  Expiry & { fileCount: number; previewGroupId: string | null }

export type VaultDocumentDetail = Omit<DocumentRow, "createdAt" | "updatedAt"> &
  Expiry & { files: VaultFileGroup[] }

export type ExpiringDocument = Pick<DocumentRow, "id" | "type" | "title" | "holderName"> & {
  expiresOn: string
  daysLeft: number
  status: ExpiryStatus
  milestone: string | null
}

function expiryOf(expiresOn: string | null, today: string): Expiry {
  return {
    status: expiryStatus(expiresOn, today),
    daysLeft: expiresOn === null ? null : daysLeft(expiresOn, today),
  }
}

export function groupFiles(rows: FileRow[]): VaultFileGroup[] {
  const groups = new Map<string, { original?: FileRow; preview?: FileRow }>()
  for (const row of rows) {
    const group = groups.get(row.groupId) ?? {}
    group[row.variant] = row
    groups.set(row.groupId, group)
  }

  return [...groups.entries()]
    .map(([groupId, group]) => {
      // A group always has at least one row, or it would not be in the map.
      const main = (group.original ?? group.preview)!
      return {
        groupId,
        position: main.position,
        fileName: main.fileName,
        mimeType: main.mimeType,
        sizeBytes: main.sizeBytes,
        width: main.width,
        height: main.height,
        hasOriginal: group.original !== undefined,
        hasPreview: group.preview !== undefined,
      }
    })
    .sort((a, b) => a.position - b.position || a.groupId.localeCompare(b.groupId))
}

/** Soonest expiry first; no expiry last; then oldest first, then id, so the order is total. */
export function compareByExpiry(a: DocumentRow, b: DocumentRow): number {
  if (a.expiresOn !== b.expiresOn) {
    if (a.expiresOn === null) return 1
    if (b.expiresOn === null) return -1
    return a.expiresOn < b.expiresOn ? -1 : 1
  }
  return a.createdAt.getTime() - b.createdAt.getTime() || a.id.localeCompare(b.id)
}

export function presentList(
  docs: DocumentRow[],
  files: FileRow[],
  today: string,
): VaultDocumentSummary[] {
  const byDocument = new Map<string, FileRow[]>()
  for (const row of files) {
    const list = byDocument.get(row.documentId) ?? []
    list.push(row)
    byDocument.set(row.documentId, list)
  }

  return [...docs].sort(compareByExpiry).map((doc) => {
    const groups = groupFiles(byDocument.get(doc.id) ?? [])
    return {
      id: doc.id,
      type: doc.type,
      title: doc.title,
      holderContactId: doc.holderContactId,
      holderName: doc.holderName,
      number: doc.number,
      issuedOn: doc.issuedOn,
      expiresOn: doc.expiresOn,
      ...expiryOf(doc.expiresOn, today),
      fileCount: groups.length,
      previewGroupId: groups.find((group) => group.hasPreview)?.groupId ?? null,
    }
  })
}

export function presentDetail(
  doc: DocumentRow,
  files: FileRow[],
  today: string,
): VaultDocumentDetail {
  return {
    id: doc.id,
    type: doc.type,
    title: doc.title,
    holderContactId: doc.holderContactId,
    holderName: doc.holderName,
    number: doc.number,
    issuedOn: doc.issuedOn,
    expiresOn: doc.expiresOn,
    notes: doc.notes,
    ...expiryOf(doc.expiresOn, today),
    files: groupFiles(files),
  }
}

/** What the reminder and the Today tab need. No number, because both are read before unlock. */
export function presentExpiring(docs: DocumentRow[], today: string): ExpiringDocument[] {
  return docs
    .filter((doc): doc is DocumentRow & { expiresOn: string } => doc.expiresOn !== null)
    .sort(compareByExpiry)
    .map((doc) => ({
      id: doc.id,
      type: doc.type,
      title: doc.title,
      holderName: doc.holderName,
      expiresOn: doc.expiresOn,
      daysLeft: daysLeft(doc.expiresOn, today),
      status: expiryStatus(doc.expiresOn, today),
      milestone: milestoneOn(doc.expiresOn, today),
    }))
}
