import { and, eq, isNull } from "drizzle-orm"
import { db } from "@/lib/db"
import { node, preview } from "@/lib/db/schema"

export type PreviewPointer = {
  ownerId: string
  previewId: string
  chatId: string
  messageId: number
  fileId: string | null
}

export async function loadPreviewPointer(nodeId: string): Promise<PreviewPointer | null> {
  const rows = await db
    .select({
      ownerId: node.ownerId,
      previewId: preview.id,
      chatId: preview.chatId,
      messageId: preview.messageId,
      fileId: preview.fileId,
    })
    .from(preview)
    .innerJoin(node, eq(node.id, preview.nodeId))
    .where(and(eq(preview.nodeId, nodeId), isNull(node.deletedAt)))
    .limit(1)
  return rows[0] ?? null
}

export async function persistPreviewFileId(previewId: string, fileId: string): Promise<void> {
  await db.update(preview).set({ fileId }).where(eq(preview.id, previewId))
}
