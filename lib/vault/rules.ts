import { z } from "zod"
import { parsePartialDate } from "@/lib/contacts/dates"
import { VAULT_DOCUMENT_TYPES } from "@/lib/db/schema/vault"

export type VaultDocumentType = (typeof VAULT_DOCUMENT_TYPES)[number]

export const MAX_TITLE = 100
export const MAX_NUMBER = 100
export const MAX_NOTES = 4000
export const MAX_FILE_NAME = 255

/**
 * 4 MiB, the ceiling `MAX_CONTACT_PHOTO_BYTES` and `CHUNK_SIZE` share and for
 * the same reason: Vercel caps a request body at about 4.5 MB, so a larger
 * file could never reach this route. The phone re-encodes images to fit and
 * refuses a PDF that is too big before sending it.
 */
export const MAX_VAULT_FILE_BYTES = 4 * 1024 * 1024

export const ALLOWED_VAULT_FILE_TYPES = [
  "image/jpeg",
  "image/png",
  "image/webp",
  "application/pdf",
] as const

/** A preview is always the phone's own small JPEG. */
export const PREVIEW_TYPE = "image/jpeg"

export const DEFAULT_EXPIRING_WITHIN = 90
/** Ten years, which covers a passport and nothing needs more. */
export const MAX_EXPIRING_WITHIN = 3650

/** Everything the vault answers is one owner's and must never sit in a cache. */
export const NO_STORE = { "cache-control": "private, no-store" } as const

export const TITLE_REQUIRED = "title-required"
export const EXPIRES_BEFORE_ISSUED = "expires-before-issued"

const blankToNull = (value: unknown) =>
  typeof value === "string" && value.trim().length === 0 ? null : value

const optionalText = (max: number) => z.preprocess(blankToNull, z.string().trim().max(max).nullish())

/** A full `yyyy-mm-dd`, parsed, so 2026-02-30 is refused here rather than by Postgres. */
const fullDate = z
  .string()
  .refine((raw) => parsePartialDate(raw)?.hasYear === true, { message: "not a date" })

const optionalDate = z.preprocess(blankToNull, fullDate.nullish())

export const vaultDocumentBody = z
  .object({
    type: z.enum(VAULT_DOCUMENT_TYPES),
    title: optionalText(MAX_TITLE),
    holderContactId: z.preprocess(blankToNull, z.uuid().nullish()),
    number: optionalText(MAX_NUMBER),
    issuedOn: optionalDate,
    expiresOn: optionalDate,
    notes: optionalText(MAX_NOTES),
  })
  .refine((body) => body.type !== "other" || (body.title ?? null) !== null, {
    path: ["title"],
    message: TITLE_REQUIRED,
  })
  // String comparison is date comparison for `yyyy-mm-dd`.
  .refine(
    (body) => body.issuedOn == null || body.expiresOn == null || body.issuedOn <= body.expiresOn,
    { path: ["expiresOn"], message: EXPIRES_BEFORE_ISSUED },
  )

export type VaultDocumentBody = z.infer<typeof vaultDocumentBody>

export type VaultDocumentInput = {
  type: VaultDocumentType
  title: string | null
  holderContactId: string | null
  number: string | null
  issuedOn: string | null
  expiresOn: string | null
  notes: string | null
}

/** Every optional made explicit, because both create and PATCH write the whole row. */
export function toDocumentInput(body: VaultDocumentBody): VaultDocumentInput {
  return {
    type: body.type,
    title: body.title ?? null,
    holderContactId: body.holderContactId ?? null,
    number: body.number ?? null,
    issuedOn: body.issuedOn ?? null,
    expiresOn: body.expiresOn ?? null,
    notes: body.notes ?? null,
  }
}

/** Two refusals the form can explain get their own code; the rest are one. */
export function bodyError(error: z.ZodError): string {
  const messages = new Set(error.issues.map((issue) => issue.message))
  if (messages.has(TITLE_REQUIRED)) return TITLE_REQUIRED
  if (messages.has(EXPIRES_BEFORE_ISSUED)) return EXPIRES_BEFORE_ISSUED
  return "invalid-body"
}

/** The caller's own date, because only the caller knows its timezone (as `/api/occasions`). */
export function todayFrom(raw: string | null): string {
  if (raw !== null && parsePartialDate(raw)?.hasYear === true) return raw
  return new Date().toISOString().slice(0, 10)
}

/** Whole days ahead for `/api/vault/expiring`. Checks for absent before `Number()`, which reads "" as 0. */
export function withinDays(raw: string | null): number {
  if (raw === null || raw.trim().length === 0) return DEFAULT_EXPIRING_WITHIN
  const value = Number(raw)
  if (!Number.isInteger(value) || value < 0) return DEFAULT_EXPIRING_WITHIN
  return Math.min(value, MAX_EXPIRING_WITHIN)
}

const UNSAFE_IN_NAME = /[/\\\x00-\x1f\x7f]/g

/** Shown to the owner only; stripped of anything that could pass for a path. */
export function cleanFileName(raw: string | null): string | null {
  if (raw === null) return null
  const cleaned = raw.replace(UNSAFE_IN_NAME, "").trim().slice(0, MAX_FILE_NAME)
  return cleaned.length > 0 ? cleaned : null
}
