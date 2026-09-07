import { createAuthEndpoint } from "better-auth/api"
import type { BetterAuthPlugin } from "better-auth"
import { z } from "zod"

export const LOGIN_IDENTIFIER_PREFIX = "telegram-login:"
export const NONCE_TTL_MS = 5 * 60 * 1000

export type TelegramLoginOptions = {
  /** Bot username without the leading @, used to build the t.me deep link. */
  botUsername: string
}

/**
 * A login attempt is "pending" until the webhook proves which Telegram user
 * carried the nonce to the bot, at which point it becomes "bound".
 */
export type LoginState =
  | { status: "pending" }
  | { status: "bound"; telegramId: string; username?: string; firstName?: string }

/** 24 random bytes -> 32 base64url characters, well above the 128-bit floor. */
function mintNonce(): string {
  const bytes = new Uint8Array(24)
  crypto.getRandomValues(bytes)
  return btoa(String.fromCharCode(...bytes))
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/, "")
}

export function telegramLogin(options: TelegramLoginOptions) {
  return {
    id: "telegram-login",

    endpoints: {
      telegramStart: createAuthEndpoint(
        "/telegram/start",
        { method: "POST", body: z.object({}).optional() },
        async (ctx) => {
          const nonce = mintNonce()
          const expiresAt = new Date(Date.now() + NONCE_TTL_MS)

          await ctx.context.internalAdapter.createVerificationValue({
            identifier: `${LOGIN_IDENTIFIER_PREFIX}${nonce}`,
            value: JSON.stringify({ status: "pending" } satisfies LoginState),
            expiresAt,
          })

          return ctx.json({
            nonce,
            url: `https://t.me/${options.botUsername}?start=${nonce}`,
            expiresAt: expiresAt.toISOString(),
          })
        },
      ),
    },

    // These endpoints are unauthenticated by necessity, so they get their own
    // budget rather than sharing the global one.
    rateLimit: [
      { pathMatcher: (path: string) => path === "/telegram/start", window: 60, max: 10 },
      { pathMatcher: (path: string) => path === "/telegram/status", window: 60, max: 120 },
    ],
  } satisfies BetterAuthPlugin
}
