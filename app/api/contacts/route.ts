import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { parsePartialDate } from "@/lib/contacts/dates"
import {
  FIELD_KINDS,
  MAX_FIELDS_PER_CONTACT,
  MAX_FIELD_VALUE,
  MAX_LABEL,
  MAX_NAME,
  MAX_NOTES,
  deriveDisplayName,
} from "@/lib/contacts/fields"
import { createContact, getContact, listContacts } from "@/lib/contacts/repository"

export const runtime = "nodejs"

/**
 * A date that may be missing its year, as the client sends it: `yyyy-mm-dd` or
 * `--mm-dd`. Parsed rather than merely pattern-matched, so 2027-02-29 is
 * rejected here instead of by Postgres.
 */
export const partialDateSchema = z.string().transform((raw, ctx) => {
  const parsed = parsePartialDate(raw)
  if (!parsed) {
    ctx.addIssue({ code: "custom", message: "not a date" })
    return z.NEVER
  }
  return parsed
})

export const contactFieldSchema = z.object({
  kind: z.enum(FIELD_KINDS),
  label: z.string().trim().max(MAX_LABEL).nullish(),
  value: z.string().max(MAX_FIELD_VALUE),
  valueDate: partialDateSchema.nullish(),
})

const name = z.string().trim().max(MAX_NAME).nullish()

export const contactBody = z.object({
  displayName: z.string().trim().min(1).max(MAX_NAME).optional(),
  prefix: name,
  givenName: name,
  middleName: name,
  familyName: name,
  suffix: name,
  nickname: name,
  organization: name,
  jobTitle: name,
  department: name,
  birthday: partialDateSchema.nullish(),
  anniversary: partialDateSchema.nullish(),
  notes: z.string().max(MAX_NOTES).nullish(),
  starred: z.boolean().optional(),
  fields: z.array(contactFieldSchema).max(MAX_FIELDS_PER_CONTACT).default([]),
})

export type ContactBody = z.infer<typeof contactBody>

/**
 * Turns a validated body into the repository's input.
 *
 * Null when nothing in it can name the contact. A row with no name is one the
 * owner can never find again, so it is refused rather than stored as
 * "(no name)".
 */
export function toContactInput(body: ContactBody) {
  const fields = body.fields.map((field) => ({
    kind: field.kind,
    label: field.label ?? null,
    value: field.value,
    valueDate: field.valueDate?.date ?? null,
    valueHasYear: field.valueDate?.hasYear ?? true,
  }))

  const displayName =
    body.displayName ??
    deriveDisplayName({
      givenName: body.givenName,
      middleName: body.middleName,
      familyName: body.familyName,
      nickname: body.nickname,
      organization: body.organization,
      fields,
    })

  if (displayName === null) return null

  return {
    displayName,
    prefix: body.prefix ?? null,
    givenName: body.givenName ?? null,
    middleName: body.middleName ?? null,
    familyName: body.familyName ?? null,
    suffix: body.suffix ?? null,
    nickname: body.nickname ?? null,
    organization: body.organization ?? null,
    jobTitle: body.jobTitle ?? null,
    department: body.department ?? null,
    birthday: body.birthday?.date ?? null,
    birthdayHasYear: body.birthday?.hasYear ?? true,
    anniversary: body.anniversary?.date ?? null,
    anniversaryHasYear: body.anniversary?.hasYear ?? true,
    notes: body.notes ?? null,
    starred: body.starred ?? false,
    fields,
  }
}

/** A positive integer, or undefined so the repository applies its own default. */
function pageSize(raw: string | null): number | undefined {
  const value = Number(raw)
  return Number.isInteger(value) && value > 0 ? value : undefined
}

export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const url = new URL(request.url)

  const page = await listContacts(session.user.id, {
    q: url.searchParams.get("q") ?? undefined,
    cursor: url.searchParams.get("cursor") ?? undefined,
    limit: pageSize(url.searchParams.get("limit")),
  })

  return Response.json(page)
}

export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const parsed = contactBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  const input = toContactInput(parsed.data)
  if (input === null) return Response.json({ error: "name-required" }, { status: 400 })

  const id = await createContact(session.user.id, input)

  return Response.json({ contact: await getContact(session.user.id, id) }, { status: 201 })
}
