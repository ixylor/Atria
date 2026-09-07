import { headers } from "next/headers"
import { redirect } from "next/navigation"
import { auth, type Session } from "@/lib/auth"

/**
 * Every protected route funnels through here, so the redirect rule lives in
 * one place rather than being re-derived per page.
 */
export async function requireSession(): Promise<Session> {
  const session = await auth.api.getSession({ headers: await headers() })
  if (!session) redirect("/login")
  return session
}

/**
 * Route-handler counterpart to `requireSession`. A route handler must answer
 * 401 rather than redirect — a `fetch` caller cannot follow a redirect to a
 * login page in any useful way.
 */
export async function getApiSession(request: Request): Promise<Session | null> {
  return auth.api.getSession({ headers: request.headers })
}
