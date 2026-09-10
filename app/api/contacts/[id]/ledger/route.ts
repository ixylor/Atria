import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { parsePartialDate } from "@/lib/contacts/dates"
import { addEntry, balanceFor, listEntries } from "@/lib/ledger/repository"

export const runtime = "nodejs"

const notFound = () => Response.json({ error: "not-found" }, { status: 404 })

/** A full calendar date. Reuses the contact parser, which rejects 2027-02-29. */
const occurredOn = z.string().refine((raw) => parsePartialDate(raw)?.hasYear === true, {
  message: "not a full date",
})

export const MAX_NOTE = 500

export const ledgerEntryBody = z.object({
  direction: z.enum(["lent", "borrowed"]),
  /**
   * Whole paise, always positive. The sign lives in `direction`, so a negative
   * amount would be a second, contradictory way to say the same thing.
   */
  amountMinor: z.int().positive(),
  currency: z.string().length(3).default("INR"),
  occurredOn,
  note: z.string().trim().max(MAX_NOTE).nullish(),
})

export async function GET(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const entries = await listEntries(session.user.id, id)
  // Null rather than an empty array: a contact with no entries and a contact
  // that is not the caller's must not be told apart.
  if (entries === null) return notFound()

  return Response.json({
    entries,
    balanceMinor: await balanceFor(session.user.id, id),
    currency: "INR",
  })
}

/**
 * Records money moving, in either direction.
 *
 * "Settle up" posts here like anything else — it is an entry the opposite way,
 * which is why there is no settle endpoint and no settled flag.
 */
export async function POST(
  request: Request,
  context: { params: Promise<{ id: string }> },
): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const { id } = await context.params
  if (!z.uuid().safeParse(id).success) return notFound()

  const parsed = ledgerEntryBody.safeParse(await request.json().catch(() => null))
  if (!parsed.success) return Response.json({ error: "invalid-body" }, { status: 400 })

  const entry = await addEntry(session.user.id, id, {
    direction: parsed.data.direction,
    amountMinor: parsed.data.amountMinor,
    currency: parsed.data.currency,
    occurredOn: parsed.data.occurredOn,
    note: parsed.data.note ?? null,
  })
  if (entry === null) return notFound()

  return Response.json({ entry }, { status: 201 })
}
