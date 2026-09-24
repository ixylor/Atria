import { and, eq, inArray, isNull, ne, sql } from "drizzle-orm"
import { db } from "@/lib/db"
import { vaultDocument, vaultFile } from "@/lib/db/schema"

export type VaultFileVariant = "original" | "preview"

export type StoredVaultFile = {
  documentId: string
  groupId: string
  variant: VaultFileVariant
  fileName: string | null
  mimeType: string
  sizeBytes: number
  width: number | null
  height: number | null
  chatId: string
  messageId: number
  fileUniqueId: string
  fileId: string | null
}

export type VaultFilePointer = {
  fileRowId: string
  chatId: string
  messageId: number
  fileId: string | null
  mimeType: string
}

/** The caller's live document with this id, as a subquery, so a file query is owner-scoped. */
function ownedDocument(ownerId: string, documentId: string) {
  return db
    .select({ id: vaultDocument.id })
    .from(vaultDocument)
    .where(
      and(
        eq(vaultDocument.id, documentId),
        eq(vaultDocument.ownerId, ownerId),
        isNull(vaultDocument.deletedAt),
      ),
    )
}

/** True when this group id already names a file of a different document. */
export async function groupUsedElsewhere(documentId: string, groupId: string): Promise<boolean> {
  const rows = await db
    .select({ id: vaultFile.id })
    .from(vaultFile)
    .where(and(eq(vaultFile.groupId, groupId), ne(vaultFile.documentId, documentId)))
    .limit(1)

  return rows.length > 0
}

/**
 * Stores one variant, replacing a previous upload of the same `(group, variant)`.
 *
 * Call only after `ownsDocument`. The position is the group's existing one,
 * otherwise one past the document's last, worked out in the same statement.
 * `setWhere` is the backstop for the check the route did first: when the
 * conflicting row belongs to another document, nothing is inserted or
 * updated and this answers false.
 */
export async function upsertFile(file: StoredVaultFile): Promise<boolean> {
  const position = sql<number>`coalesce(
    (select vf.position from vault_file vf where vf.group_id = ${file.groupId} limit 1),
    (select max(vf.position) + 1 from vault_file vf where vf.document_id = ${file.documentId}),
    0
  )`

  const written = await db
    .insert(vaultFile)
    .values({ ...file, position })
    .onConflictDoUpdate({
      target: [vaultFile.groupId, vaultFile.variant],
      set: {
        fileName: file.fileName,
        mimeType: file.mimeType,
        sizeBytes: file.sizeBytes,
        width: file.width,
        height: file.height,
        chatId: file.chatId,
        messageId: file.messageId,
        fileUniqueId: file.fileUniqueId,
        fileId: file.fileId,
      },
      setWhere: eq(vaultFile.documentId, file.documentId),
    })
    .returning({ id: vaultFile.id })

  return written.length > 0
}

/** Null for a missing file, a soft-deleted document, and another owner's document alike. */
export async function loadFilePointer(
  ownerId: string,
  documentId: string,
  groupId: string,
  variant: VaultFileVariant,
): Promise<VaultFilePointer | null> {
  const rows = await db
    .select({
      fileRowId: vaultFile.id,
      chatId: vaultFile.chatId,
      messageId: vaultFile.messageId,
      fileId: vaultFile.fileId,
      mimeType: vaultFile.mimeType,
    })
    .from(vaultFile)
    .innerJoin(vaultDocument, eq(vaultDocument.id, vaultFile.documentId))
    .where(
      and(
        eq(vaultFile.documentId, documentId),
        eq(vaultFile.groupId, groupId),
        eq(vaultFile.variant, variant),
        eq(vaultDocument.ownerId, ownerId),
        isNull(vaultDocument.deletedAt),
      ),
    )
    .limit(1)

  return rows[0] ?? null
}

export async function persistVaultFileId(fileRowId: string, fileId: string): Promise<void> {
  await db.update(vaultFile).set({ fileId }).where(eq(vaultFile.id, fileRowId))
}

/** Removes both variants' rows; the Telegram messages stay. False when nothing of this owner's matched. */
export async function deleteFileGroup(
  ownerId: string,
  documentId: string,
  groupId: string,
): Promise<boolean> {
  const deleted = await db
    .delete(vaultFile)
    .where(
      and(
        eq(vaultFile.groupId, groupId),
        eq(vaultFile.documentId, documentId),
        inArray(vaultFile.documentId, ownedDocument(ownerId, documentId)),
      ),
    )
    .returning({ id: vaultFile.id })

  return deleted.length > 0
}
