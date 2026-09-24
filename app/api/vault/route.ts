import { getApiSession } from "@/lib/auth/session"
import { ownsContact } from "@/lib/contacts/photo"
import { createDocument, getDocument, listDocuments, listFileRows } from "@/lib/vault/repository"
import { bodyError, NO_STORE, todayFrom, toDocumentInput, vaultDocumentBody } from "@/lib/vault/rules"
import { presentDetail, presentList } from "@/lib/vault/shape"

export const runtime = "nodejs"
export const dynamic = "force-dynamic"

/** The whole vault, soonest expiry first. `today` is the phone's, as everywhere dates matter. */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const today = todayFrom(new URL(request.url).searchParams.get("today"))
  const documents = await listDocuments(session.user.id)
  const files = await listFileRows(documents.map((doc) => doc.id))

  return Response.json(
    { today, documents: presentList(documents, files, today) },
    { headers: NO_STORE },
  )
}

export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const parsed = vaultDocumentBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: bodyError(parsed.error) }, { status: 400 })

  const input = toDocumentInput(parsed.data)

  // 400 rather than 404: the document is what is being created, and the
  // holder is a bad field in it. The same answer whether the contact is
  // someone else's or does not exist at all.
  if (input.holderContactId !== null && !(await ownsContact(session.user.id, input.holderContactId))) {
    return Response.json({ error: "invalid-holder" }, { status: 400 })
  }

  const id = await createDocument(session.user.id, input)
  const stored = await getDocument(session.user.id, id)
  const today = todayFrom(new URL(request.url).searchParams.get("today"))

  return Response.json(
    { document: stored && presentDetail(stored, [], today) },
    { status: 201, headers: NO_STORE },
  )
}
