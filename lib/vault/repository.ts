import { randomUUID } from "node:crypto"
import { and, asc, eq, inArray, isNotNull, isNull, lte } from "drizzle-orm"
import { db } from "@/lib/db"
import { contact, vaultDocument, vaultFile } from "@/lib/db/schema"
import type { VaultDocumentInput } from "./rules"
import type { DocumentRow, FileRow } from "./shape"

const live = isNull(vaultDocument.deletedAt)

/**
 * The holder's name is joined in without `contact.deletedAt`, deliberately:
 * a soft-deleted contact still holds the document, and moving Papa's passport
 * under "Yours" because his card was tidied away would be wrong. The owner
 * condition in the join keeps another owner's contact out even if an id were
 * ever wrong.
 */
const selection = {
  id: vaultDocument.id,
  type: vaultDocument.type,
  title: vaultDocument.title,
  holderContactId: vaultDocument.holderContactId,
  holderName: contact.displayName,
  number: vaultDocument.number,
  issuedOn: vaultDocument.issuedOn,
  expiresOn: vaultDocument.expiresOn,
  notes: vaultDocument.notes,
  createdAt: vaultDocument.createdAt,
  updatedAt: vaultDocument.updatedAt,
}

const holderJoin = and(
  eq(contact.id, vaultDocument.holderContactId),
  eq(contact.ownerId, vaultDocument.ownerId),
)

function columns(input: VaultDocumentInput) {
  return {
    type: input.type,
    title: input.title,
    holderContactId: input.holderContactId,
    number: input.number,
    issuedOn: input.issuedOn,
    expiresOn: input.expiresOn,
    notes: input.notes,
  }
}

export async function listDocuments(ownerId: string): Promise<DocumentRow[]> {
  return db
    .select(selection)
    .from(vaultDocument)
    .leftJoin(contact, holderJoin)
    .where(and(eq(vaultDocument.ownerId, ownerId), live))
}

/** Null both for a missing document and for someone else's. */
export async function getDocument(ownerId: string, id: string): Promise<DocumentRow | null> {
  const rows = await db
    .select(selection)
    .from(vaultDocument)
    .leftJoin(contact, holderJoin)
    .where(and(eq(vaultDocument.id, id), eq(vaultDocument.ownerId, ownerId), live))
    .limit(1)

  return rows[0] ?? null
}

export async function ownsDocument(ownerId: string, id: string): Promise<boolean> {
  const rows = await db
    .select({ id: vaultDocument.id })
    .from(vaultDocument)
    .where(and(eq(vaultDocument.id, id), eq(vaultDocument.ownerId, ownerId), live))
    .limit(1)

  return rows.length > 0
}

export async function createDocument(ownerId: string, input: VaultDocumentInput): Promise<string> {
  const id = randomUUID()
  await db.insert(vaultDocument).values({ id, ownerId, ...columns(input) })
  return id
}

/** Whole-row replacement; the owner predicate is inside the update so nothing can slip between. */
export async function updateDocument(
  ownerId: string,
  id: string,
  input: VaultDocumentInput,
): Promise<boolean> {
  const updated = await db
    .update(vaultDocument)
    .set({ ...columns(input), updatedAt: new Date() })
    .where(and(eq(vaultDocument.id, id), eq(vaultDocument.ownerId, ownerId), live))
    .returning({ id: vaultDocument.id })

  return updated.length > 0
}

/** Soft delete. The files' rows and messages stay, as they do for a deleted contact. */
export async function softDeleteDocument(ownerId: string, id: string): Promise<boolean> {
  const deleted = await db
    .update(vaultDocument)
    .set({ deletedAt: new Date() })
    .where(and(eq(vaultDocument.id, id), eq(vaultDocument.ownerId, ownerId), live))
    .returning({ id: vaultDocument.id })

  return deleted.length > 0
}

/** Expired, and expiring on or before `until` (inclusive). Served by `vault_document_owner_expires`. */
export async function listExpiring(ownerId: string, until: string): Promise<DocumentRow[]> {
  return db
    .select(selection)
    .from(vaultDocument)
    .leftJoin(contact, holderJoin)
    .where(
      and(
        eq(vaultDocument.ownerId, ownerId),
        live,
        isNotNull(vaultDocument.expiresOn),
        lte(vaultDocument.expiresOn, until),
      ),
    )
    .orderBy(asc(vaultDocument.expiresOn))
}

export async function countDocuments(ownerId: string): Promise<number> {
  return db.$count(vaultDocument, and(eq(vaultDocument.ownerId, ownerId), live))
}

/**
 * The file rows behind these documents.
 *
 * Takes ids rather than an owner because every caller already holds ids from
 * an owner-scoped query. Never pass an id that came straight from a request.
 */
export async function listFileRows(documentIds: string[]): Promise<FileRow[]> {
  if (documentIds.length === 0) return []
  return db
    .select({
      documentId: vaultFile.documentId,
      groupId: vaultFile.groupId,
      variant: vaultFile.variant,
      position: vaultFile.position,
      fileName: vaultFile.fileName,
      mimeType: vaultFile.mimeType,
      sizeBytes: vaultFile.sizeBytes,
      width: vaultFile.width,
      height: vaultFile.height,
    })
    .from(vaultFile)
    .where(inArray(vaultFile.documentId, documentIds))
}
