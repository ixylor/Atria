import { getApiSession } from "@/lib/auth/session"
import { gmail } from "@/lib/mail/gmail"
import { decodeState } from "@/lib/mail/oauth-state"
import { ProviderError } from "@/lib/mail/provider"
import { upsertAccount } from "@/lib/mail/repository"
import { redirectUri } from "../route"

export const runtime = "nodejs"

/**
 * Where Google sends the browser back to.
 *
 * The session is still required: an authorization code is not proof of who is
 * asking Atria to attach a mailbox, and this endpoint writes. The signed
 * `state` carries the sync window the owner chose before leaving.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const params = new URL(request.url).searchParams

  // The owner pressed cancel on the consent screen, or Google refused.
  const error = params.get("error")
  if (error) return Response.json({ error: "consent-denied", detail: error }, { status: 400 })

  const code = params.get("code")
  if (!code) return Response.json({ error: "missing-code" }, { status: 400 })

  const state = decodeState(params.get("state"))
  if (!state) return Response.json({ error: "bad-state" }, { status: 400 })

  try {
    const { email, ...tokens } = await gmail.exchangeCode(code, redirectUri())

    const accountId = await upsertAccount({
      ownerId: session.user.id,
      provider: "gmail",
      email,
      tokens,
      syncWindowDays: state.syncWindowDays,
    })

    return Response.json({ connected: true, accountId, email })
  } catch (cause) {
    // An exchange failure is the owner's problem to see, not a 500: a reused
    // code, a mismatched redirect uri and a missing refresh token all say
    // something specific and actionable.
    if (cause instanceof ProviderError) {
      return Response.json({ error: "exchange-failed", detail: cause.message }, { status: 400 })
    }
    throw cause
  }
}
