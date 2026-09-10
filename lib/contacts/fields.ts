/**
 * The repeated half of a contact. A phone contact has several numbers and
 * several addresses, each with a label, which is the whole reason
 * `contact_field` exists as a table rather than as columns.
 */
export const FIELD_KINDS = ["phone", "email", "address", "url", "im", "relation", "date"] as const

export type FieldKind = (typeof FIELD_KINDS)[number]

/** Bounds a single request, so one contact cannot ask Postgres for thousands of inserts. */
export const MAX_FIELDS_PER_CONTACT = 100
/** Long enough for a multi-line formatted address, which is the largest field. */
export const MAX_FIELD_VALUE = 500
export const MAX_LABEL = 60
export const MAX_NAME = 200
export const MAX_NOTES = 10_000

export type ContactFieldInput = {
  kind: FieldKind
  label?: string | null
  value: string
  /** Only meaningful when `kind` is `date`. */
  valueDate?: string | null
  valueHasYear?: boolean
}

export type NormalisedField = {
  kind: FieldKind
  label: string | null
  value: string
  valueDate: string | null
  valueHasYear: boolean
  position: number
}

/**
 * Trims, drops the empties, and numbers what is left.
 *
 * Edit forms submit blank rows — a user adds a second phone box and never fills
 * it — so dropping them here means no route handler and no client has to
 * remember to. Positions are dense and counted per kind, so "the first phone"
 * is position 0 among phones rather than wherever it happened to land in the
 * submitted array.
 */
export function normaliseFields(fields: ContactFieldInput[]): NormalisedField[] {
  const counters = new Map<FieldKind, number>()
  const normalised: NormalisedField[] = []

  for (const field of fields) {
    const value = field.value.trim()
    if (value.length === 0) continue

    const label = field.label?.trim()
    const position = counters.get(field.kind) ?? 0
    counters.set(field.kind, position + 1)

    normalised.push({
      kind: field.kind,
      label: label !== undefined && label.length > 0 ? label : null,
      value,
      // Only a `date` field carries a typed date. Anything else that supplied
      // one is dropped rather than stored where nothing will ever read it.
      valueDate: field.kind === "date" ? (field.valueDate ?? null) : null,
      valueHasYear: field.kind === "date" ? (field.valueHasYear ?? true) : true,
      position,
    })
  }

  return normalised
}

/**
 * What to show when the user typed no display name of their own.
 *
 * Null means there is nothing to show at all, which the caller turns into a
 * validation error — a contact with no name is a row nobody can ever find
 * again.
 */
export function deriveDisplayName(parts: {
  givenName?: string | null
  middleName?: string | null
  familyName?: string | null
  nickname?: string | null
  organization?: string | null
  fields?: ContactFieldInput[]
}): string | null {
  const name = [parts.givenName, parts.middleName, parts.familyName]
    .map((part) => part?.trim())
    .filter((part): part is string => part !== undefined && part.length > 0)
    .join(" ")
  if (name.length > 0) return name

  for (const fallback of [parts.nickname, parts.organization]) {
    const trimmed = fallback?.trim()
    if (trimmed !== undefined && trimmed.length > 0) return trimmed
  }

  const first = normaliseFields(parts.fields ?? [])[0]
  return first ? first.value : null
}
