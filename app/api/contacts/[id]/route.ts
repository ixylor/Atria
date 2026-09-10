import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { getContact, softDeleteContact, updateContact } from "@/lib/contacts/repository"
import { contactBody, toContactInput } from "../route"

export const runtime = "nodejs"

/**
 * A contact that does not exist and a contact belonging to someone else answer
 * identically, so the API cannot be used to learn which ids are real.
 */
const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

export async function GET(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const contact = await getContact(session.user.id, id)
  if (!contact) return notFound()

  return Response.json({ contact })
}

/**
 * A full replacement of the contact, fields included.
 *
 * `PATCH` rather than `PUT` because the id stays in the path and the client
 * never sends the server-owned columns; but within the body there is no partial
 * merge, which is what an edit form actually submits.
 */
export async function PATCH(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const parsed = contactBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  const input = toContactInput(parsed.data)
  if (input === null) return Response.json({ error: "name-required" }, { status: 400 })

  if (!(await updateContact(session.user.id, id, input))) return notFound()

  return Response.json({ contact: await getContact(session.user.id, id) })
}

export async function DELETE(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  if (!(await softDeleteContact(session.user.id, id))) return notFound()

  return Response.json({ deleted: true })
}
