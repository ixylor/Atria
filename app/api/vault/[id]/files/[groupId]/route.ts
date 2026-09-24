import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { serveStoredMessage } from "@/lib/telegram/single-message"
import { deleteFileGroup, loadFilePointer, persistVaultFileId } from "@/lib/vault/files"
import { decryptVaultBytes } from "@/lib/vault/crypto"

export const runtime = "nodejs"
export const dynamic = "force-dynamic"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

type Context = { params: Promise<{ id: string; groupId: string }> }

async function ids(context: Context): Promise<{ id: string; groupId: string } | null> {
  const { id, groupId } = await context.params
  return z.uuid().safeParse(id).success && z.uuid().safeParse(groupId).success
    ? { id, groupId }
    : null
}

/**
 * The decrypted bytes. `no-store` rather than the photo route's hour: a scan
 * of a passport must not stay in any cache on the phone, including OkHttp's
 * on-disk one, after the vault locks.
 */
export async function GET(request: Request, context: Context): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const path = await ids(context)
  if (!path) return notFound()

  const variant =
    new URL(request.url).searchParams.get("variant") === "original" ? "original" : "preview"

  const pointer = await loadFilePointer(session.user.id, path.id, path.groupId, variant)
  if (!pointer) return notFound()

  return serveStoredMessage({
    pointer,
    mimeType: pointer.mimeType,
    cacheControl: "private, no-store",
    persistFileId: (fileId) => persistVaultFileId(pointer.fileRowId, fileId),
    logTag: "vault/files",
    transformBytes: (bytes) =>
      decryptVaultBytes(bytes, {
        ownerId: session.user.id,
        documentId: path.id,
        groupId: path.groupId,
        variant,
      }),
  })
}

export async function DELETE(request: Request, context: Context): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const path = await ids(context)
  if (!path) return notFound()

  if (!(await deleteFileGroup(session.user.id, path.id, path.groupId))) return notFound()

  return Response.json({ deleted: true })
}
