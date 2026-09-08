/**
 * Error copy lives here rather than in the components so the two routes to a
 * channel — picking a discovered one, typing one in — cannot drift into
 * describing the same failure differently.
 *
 * The server answers with slugs. A slug or an HTTP status is a debugging
 * artefact, never something a user can act on, so the fallback is deliberately
 * generic instead of echoing the code back the way `lib/download/messages.ts`
 * does for an operator-facing failure.
 */
const MESSAGES: Record<string, string> = {
  "not-a-channel": "That is a chat or a group, not a channel. Create a channel and add the bot to it.",
  "bot-not-admin": "Add the bot as an admin of that channel first",
  "already-claimed": "Another account already stores files in that channel. Pick a different one.",
  "telegram-unreachable": "Telegram did not answer. Wait a moment and try again.",
  "channel-not-found": "That channel is no longer on your list. Refresh and pick it again.",
}

const FALLBACK = "That did not work. Try again."

/** Shown when the request never reached us, so there is no slug to look up. */
export const UNREACHABLE_MESSAGE = "Could not reach v-drive. Check your connection and try again."

export function onboardingErrorMessage(slug: string | undefined): string {
  return (slug && MESSAGES[slug]) || FALLBACK
}

/**
 * A failing response may carry no body, a non-JSON body, or a shape we never
 * agreed on. All three have to end up at the same generic message rather than
 * throwing while we are already handling an error.
 */
export function errorSlugFrom(body: unknown): string | undefined {
  if (typeof body !== "object" || body === null || !("error" in body)) return undefined
  const { error } = body as { error: unknown }
  return typeof error === "string" ? error : undefined
}
