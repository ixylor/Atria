import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { ownsContact } from "@/lib/contacts/photo"
import {
  getDocument,
  listFileRows,
  softDeleteDocument,
  updateDocument,
} from "@/lib/vault/repository"
import { bodyError, NO_STORE, todayFrom, toDocumentInput, vaultDocumentBody } from "@/lib/vault/rules"
import { presentDetail } from "@/lib/vault/shape"

export const runtime = "nodejs"
export const dynamic = "force-dynamic"

/** A missing document and someone else's answer identically. */
const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

export async function GET(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const stored = await getDocument(session.user.id, id)
  if (!stored) return notFound()

  const today = todayFrom(new URL(request.url).searchParams.get("today"))
  const files = await listFileRows([id])

  return Response.json({ document: presentDetail(stored, files, today) }, { headers: NO_STORE })
}

/**
 * Replaces the editable fields. An omitted field is cleared, as for events:
 * the form always sends everything it shows.
 */
export async function PATCH(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const parsed = vaultDocumentBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: bodyError(parsed.error) }, { status: 400 })

  const current = await getDocument(session.user.id, id)
  if (!current) return notFound()

  const input = toDocumentInput(parsed.data)

  // Only a changed holder is checked. The existing one may have been
  // soft-deleted since, and `ownsContact` excludes those, so re-checking it
  // would make an untouched field fail an unrelated edit.
  if (
    input.holderContactId !== null &&
    input.holderContactId !== current.holderContactId &&
    !(await ownsContact(session.user.id, input.holderContactId))
  ) {
    return Response.json({ error: "invalid-holder" }, { status: 400 })
  }

  if (!(await updateDocument(session.user.id, id, input))) return notFound()

  const stored = await getDocument(session.user.id, id)
  if (!stored) return notFound()

  const today = todayFrom(new URL(request.url).searchParams.get("today"))
  const files = await listFileRows([id])

  return Response.json({ document: presentDetail(stored, files, today) }, { headers: NO_STORE })
}

export async function DELETE(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  if (!(await softDeleteDocument(session.user.id, id))) return notFound()

  return Response.json({ deleted: true })
}
