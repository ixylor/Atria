import { getApiSession } from "@/lib/auth/session"
import { listBalances } from "@/lib/ledger/repository"

export const runtime = "nodejs"

/**
 * Everyone with a non-zero balance, plus the two totals.
 *
 * Split into owed-to-you and owed-by-you rather than returned as one net
 * number: "you are ₹200 up overall" is not a useful thing to know when it is
 * three people owing you and one you owe.
 *
 * Totals are per currency for the same reason the column exists — adding
 * rupees to dollars would produce a number that means nothing.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const balances = await listBalances(session.user.id)

  const totals = new Map<string, { currency: string; owedToYou: number; owedByYou: number }>()
  for (const row of balances) {
    const total = totals.get(row.currency) ?? {
      currency: row.currency,
      owedToYou: 0,
      owedByYou: 0,
    }
    if (row.balanceMinor > 0) total.owedToYou += row.balanceMinor
    else total.owedByYou += -row.balanceMinor
    totals.set(row.currency, total)
  }

  return Response.json({ balances, totals: [...totals.values()] })
}
