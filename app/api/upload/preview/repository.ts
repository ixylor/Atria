import { and, eq, isNull } from "drizzle-orm"
import { db } from "@/lib/db"
import { node, preview } from "@/lib/db/schema"

export type PreviewTarget = {
  ownerId: string
  kind: "file" | "folder"
  status: "pending" | "ready"
}

export async function loadPreviewTarget(nodeId: string): Promise<PreviewTarget | null> {
  const rows = await db
    .select({ ownerId: node.ownerId, kind: node.kind, status: node.status })
    .from(node)
    .where(and(eq(node.id, nodeId), isNull(node.deletedAt)))
    .limit(1)
  return rows[0] ?? null
}

export type UpsertPreviewInput = {
  nodeId: string
  chatId: string
  messageId: number
  fileUniqueId: string
  fileId: string | null
  sizeBytes: number
  width: number
  height: number
}

/**
 * Upsert rather than insert: `preview.nodeId` is unique, and a retried preview
 * should replace the old pointer instead of failing. The superseded Telegram
 * message is left in the channel — an inert extra message is cheaper than a
 * delete that can fail halfway.
 */
export async function upsertPreview(input: UpsertPreviewInput): Promise<void> {
  await db
    .insert(preview)
    .values(input)
    .onConflictDoUpdate({
      target: preview.nodeId,
      set: {
        chatId: input.chatId,
        messageId: input.messageId,
        fileUniqueId: input.fileUniqueId,
        fileId: input.fileId,
        sizeBytes: input.sizeBytes,
        width: input.width,
        height: input.height,
      },
    })
}
