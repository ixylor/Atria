import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { getEvent, softDeleteEvent, updateEvent } from "@/lib/events/repository"
import { eventBody, toEventInput } from "../route"

export const runtime = "nodejs"

/**
 * An event that does not exist and an event belonging to someone else answer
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

  const event = await getEvent(session.user.id, id)
  if (!event) return notFound()

  return Response.json({ event })
}

/**
 * A full replacement of the event.
 *
 * `PATCH` rather than `PUT` because the id stays in the path and the client
 * never sends the server-owned columns; but within the body there is no partial
 * merge — an omitted `notes` clears the note, which is what an edit form that
 * emptied the box actually submits.
 */
export async function PATCH(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const parsed = eventBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  if (!(await updateEvent(session.user.id, id, toEventInput(parsed.data)))) return notFound()

  return Response.json({ event: await getEvent(session.user.id, id) })
}

export async function DELETE(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  if (!(await softDeleteEvent(session.user.id, id))) return notFound()

  return Response.json({ deleted: true })
}
