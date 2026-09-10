import { z } from "zod"
import { getApiSession } from "@/lib/auth/session"
import { env } from "@/lib/env"
import { gmail } from "@/lib/mail/gmail"
import { encodeState } from "@/lib/mail/oauth-state"

export const runtime = "nodejs"

/**
 * The redirect URI registered with Google. Derived from `BETTER_AUTH_URL`
 * rather than from the incoming request: Google matches it exactly, and
 * trusting the request's own host would let a proxied `Host` header point the
 * callback somewhere else.
 */
export function redirectUri(): string {
  return `${env.BETTER_AUTH_URL.replace(/\/$/, "")}/api/mail/connect/gmail/callback`
}

/** 30, 90 or 365 days of history, or all of it. */
const windowParam = z.enum(["30", "90", "365", "all"]).default("90")

export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const parsed = windowParam.safeParse(
    new URL(request.url).searchParams.get("syncWindowDays") ?? undefined,
  )
  if (!parsed.success) {
    return Response.json({ error: "bad-sync-window" }, { status: 400 })
  }

  const syncWindowDays = parsed.data === "all" ? null : Number(parsed.data)

  // 302 rather than a JSON body with a url in it: this endpoint is opened in
  // a browser tab by the client, and a redirect is what a browser does with it.
  return Response.redirect(gmail.authorizeUrl(encodeState(syncWindowDays), redirectUri()), 302)
}
