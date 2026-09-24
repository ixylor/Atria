import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { storeSingleMessage } from "@/lib/telegram/single-message"
import { MAX_PREVIEW_BYTES } from "@/lib/upload/rules"
import { groupUsedElsewhere, upsertFile, type VaultFileVariant } from "@/lib/vault/files"
import { encryptVaultBytes } from "@/lib/vault/crypto"
import { ownsDocument } from "@/lib/vault/repository"
import {
  ALLOWED_VAULT_FILE_TYPES,
  cleanFileName,
  MAX_VAULT_FILE_BYTES,
  PREVIEW_TYPE,
} from "@/lib/vault/rules"

// Node runtime: forwards a body to Telegram.
export const runtime = "nodejs"
export const dynamic = "force-dynamic"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

function variantFrom(raw: string | null): VaultFileVariant | null {
  return raw === "original" || raw === "preview" ? raw : null
}

/** Absent is null (PDFs have no size); present must be a positive integer. */
function pixels(raw: string | null): number | null | "invalid" {
  if (raw === null) return null
  const value = Number(raw)
  return Number.isInteger(value) && value > 0 ? value : "invalid"
}

/**
 * Uploads one variant of one vault file, as a raw body.
 *
 * Shaped like the contact photo route: the server never decodes the file. The
 * client reports type and dimensions, and authenticated ciphertext goes to
 * Telegram so neither Telegram nor a channel viewer can inspect the document.
 */
export async function POST(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const url = new URL(request.url)

  const variant = variantFrom(url.searchParams.get("variant"))
  if (variant === null) return Response.json({ error: "variant-required" }, { status: 400 })

  const groupId = url.searchParams.get("group")
  if (groupId === null || !z.uuid().safeParse(groupId).success) {
    return Response.json({ error: "group-required" }, { status: 400 })
  }

  const mimeType = url.searchParams.get("type") ?? ""
  const allowed =
    variant === "preview"
      ? mimeType === PREVIEW_TYPE
      : (ALLOWED_VAULT_FILE_TYPES as readonly string[]).includes(mimeType)
  if (!allowed) return Response.json({ error: "unsupported-type" }, { status: 415 })

  const width = pixels(url.searchParams.get("w"))
  const height = pixels(url.searchParams.get("h"))
  if (width === "invalid" || height === "invalid") {
    return Response.json({ error: "invalid-dimensions" }, { status: 400 })
  }
  if (variant === "preview" && (width === null || height === null)) {
    return Response.json({ error: "dimensions-required" }, { status: 400 })
  }

  if (!(await ownsDocument(session.user.id, id))) return notFound()

  const limit = variant === "preview" ? MAX_PREVIEW_BYTES : MAX_VAULT_FILE_BYTES

  // A declared length over the limit is refused before the body is read.
  const declared = Number(request.headers.get("content-length"))
  if (Number.isFinite(declared) && declared > limit) {
    return Response.json({ error: "file-too-large", limit }, { status: 413 })
  }

  const bytes = await request.arrayBuffer()
  if (bytes.byteLength === 0) return Response.json({ error: "empty-file" }, { status: 400 })
  if (bytes.byteLength > limit) {
    return Response.json({ error: "file-too-large", limit }, { status: 413 })
  }

  // Checked before Telegram is involved, so a conflicting id costs no message.
  if (await groupUsedElsewhere(id, groupId)) {
    return Response.json({ error: "group-conflict" }, { status: 409 })
  }

  const cipherContext = {
    ownerId: session.user.id,
    documentId: id,
    groupId,
    variant,
  }
  const encrypted = encryptVaultBytes(bytes, cipherContext)

  const stored = await storeSingleMessage({
    ownerId: session.user.id,
    // A neutral extension prevents Telegram from rendering a preview or
    // revealing whether this is a photograph or PDF.
    filename: `${groupId}.${variant}.vault`,
    bytes: encrypted,
    logTag: "vault/files",
  })
  if (!stored.ok) return stored.response

  const written = await upsertFile({
    documentId: id,
    groupId,
    variant,
    fileName: cleanFileName(url.searchParams.get("name")),
    mimeType,
    sizeBytes: bytes.byteLength,
    width,
    height,
    ...stored.message,
  })
  if (!written) return Response.json({ error: "group-conflict" }, { status: 409 })

  return Response.json({ stored: true, groupId })
}
