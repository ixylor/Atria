import { headers } from "next/headers"
import { env } from "@/lib/env"
import type { OnboardingChannel } from "./channel-list"

export type OnboardingStatus = { needsOnboarding: boolean }

/**
 * Reads an onboarding endpoint as the signed-in user.
 *
 * Onboarding state is read over HTTP rather than out of the database so the
 * rules stay owned by the routes instead of being re-derived here and silently
 * diverging from them. The session travels as the incoming cookie, and
 * `BETTER_AUTH_URL` is already the app's own validated origin, so this needs no
 * configuration of its own.
 *
 * Returns `null` for "could not tell" rather than throwing: a blip in this one
 * request should not take down the page that asked.
 */
async function read(path: string): Promise<unknown> {
  const cookie = (await headers()).get("cookie")

  try {
    const response = await fetch(new URL(path, env.BETTER_AUTH_URL), {
      headers: cookie ? { cookie } : undefined,
      cache: "no-store",
    })
    return response.ok ? await response.json() : null
  } catch {
    return null
  }
}

/**
 * `null` means the answer is unknown, and callers must treat it as "stay where
 * you are": a failed probe should neither bounce a user out of their drive nor
 * strand a finished user on the onboarding screen.
 */
export async function fetchOnboardingStatus(): Promise<OnboardingStatus | null> {
  const body = await read("/api/onboarding/status")
  if (typeof body !== "object" || body === null || !("needsOnboarding" in body)) return null

  const { needsOnboarding } = body as { needsOnboarding: unknown }
  return typeof needsOnboarding === "boolean" ? { needsOnboarding } : null
}

/**
 * The list is fetched here rather than on mount so the first paint already
 * shows whatever the bot knows about — the user has just been told to add the
 * bot and come back, and a spinner at that moment reads as "still looking".
 */
export async function fetchDiscoveredChannels(): Promise<OnboardingChannel[]> {
  const body = await read("/api/onboarding/channels")
  if (typeof body !== "object" || body === null || !("channels" in body)) return []

  const { channels } = body as { channels: unknown }
  return Array.isArray(channels) ? (channels as OnboardingChannel[]) : []
}
