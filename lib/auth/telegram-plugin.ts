import { APIError, createAuthEndpoint } from "better-auth/api"
import { setSessionCookie } from "better-auth/cookies"
import type { BetterAuthPlugin } from "better-auth"
import { z } from "zod"

export const LOGIN_IDENTIFIER_PREFIX = "telegram-login:"
export const NONCE_TTL_MS = 5 * 60 * 1000

export type TelegramLoginOptions = {
  /** Bot username without the leading @, used to build the t.me deep link. */
  botUsername: string
  /**
   * The one Telegram account this deployment belongs to. Atria is
   * single-tenant: any other account is refused before a user row can be
   * created, so a second user is unrepresentable rather than merely
   * unprivileged.
   */
  ownerTelegramId: string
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
        // Takes no input, but callers must still send `content-type:
        // application/json` (with `{}` is fine). Better Auth enforces a JSON
        // media type on every POST as CSRF hardening — it stops the request
        // qualifying as a "simple" cross-origin request — and returns 415
        // otherwise, whether or not a body schema is declared here.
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

      /**
       * Server-only: called by the Telegram webhook route once it has verified
       * the request genuinely came from Telegram. Never exposed over HTTP —
       * anything that can reach this can log in as anyone.
       */
      telegramBind: createAuthEndpoint.serverOnly(
        {
          method: "POST",
          body: z.object({
            nonce: z.string().min(16).max(128),
            telegramId: z.string().min(1),
            username: z.string().optional(),
            firstName: z.string().optional(),
          }),
        },
        async (ctx) => {
          const identifier = `${LOGIN_IDENTIFIER_PREFIX}${ctx.body.nonce}`
          const existing = await ctx.context.internalAdapter.findVerificationValue(identifier)

          if (!existing || new Date(existing.expiresAt).getTime() < Date.now()) {
            return ctx.json({ bound: false })
          }

          const state = JSON.parse(existing.value) as LoginState
          if (state.status !== "pending") {
            // Already bound. Rebinding would let a second Telegram user take
            // over a login someone else initiated.
            return ctx.json({ bound: false })
          }

          await ctx.context.internalAdapter.updateVerificationByIdentifier(identifier, {
            value: JSON.stringify({
              status: "bound",
              telegramId: ctx.body.telegramId,
              username: ctx.body.username,
              firstName: ctx.body.firstName,
            } satisfies LoginState),
          })

          return ctx.json({ bound: true })
        },
      ),

      telegramStatus: createAuthEndpoint(
        "/telegram/status",
        {
          method: "GET",
          query: z.object({ nonce: z.string().min(16).max(128) }),
        },
        async (ctx) => {
          const identifier = `${LOGIN_IDENTIFIER_PREFIX}${ctx.query.nonce}`
          const existing = await ctx.context.internalAdapter.findVerificationValue(identifier)

          if (!existing || new Date(existing.expiresAt).getTime() < Date.now()) {
            // One response for "never existed" and "expired", so this endpoint
            // cannot be used to probe which nonces are live.
            return ctx.json({ status: "expired" as const })
          }

          const state = JSON.parse(existing.value) as LoginState
          if (state.status === "pending") {
            return ctx.json({ status: "pending" as const })
          }

          // Consume atomically: whoever wins this call gets the session, and a
          // replay finds nothing.
          const consumed = await ctx.context.internalAdapter.consumeVerificationValue(identifier)
          if (!consumed) {
            return ctx.json({ status: "expired" as const })
          }

          // Only now, with the nonce spent, decide whether this account may sign in.
          // Consuming first means a refusal cannot be replayed, and rejecting
          // before any lookup or insert means a stranger's login touches no
          // user or account row at all.
          if (state.telegramId !== options.ownerTelegramId) {
            ctx.context.logger.warn(
              `[telegram-login] refused sign-in by telegram:${state.telegramId}: not the owner of this deployment`,
            )
            // Deliberately not "expired" and not an error carrying the owner
            // id: the caller learns it may not sign in, never who may.
            return ctx.json({ status: "forbidden" as const })
          }

          const owner = await ctx.context.internalAdapter.findAccountOwnerByKey({
            providerId: "telegram",
            accountId: state.telegramId,
          })

          // findAccountOwnerByKey returns a discriminated union. "orphaned"
          // means an account row survived its user — a data-integrity fault we
          // must not paper over, because falling through to createOAuthUser
          // would collide with the existing account.
          if (owner?.kind === "orphaned") {
            ctx.context.logger.error(
              `[telegram-login] account telegram:${state.telegramId} has no user row`,
            )
            throw new APIError("INTERNAL_SERVER_ERROR", { message: "Account is in an inconsistent state" })
          }

          let user = owner?.kind === "owned" ? owner.user : undefined
          if (!user) {
            // Telegram supplies no email address. A stable synthetic one
            // satisfies Better Auth's required field; nothing is ever sent to
            // it, and the .local TLD cannot resolve.
            const created = await ctx.context.internalAdapter.createOAuthUser(
              {
                email: `telegram-${state.telegramId}@telegram.local`,
                emailVerified: false,
                name: state.firstName ?? state.username ?? `Telegram ${state.telegramId}`,
                image: null,
                telegramId: state.telegramId,
                telegramUsername: state.username,
              } as never,
              { providerId: "telegram", accountId: state.telegramId },
            )
            user = created?.user
          }

          if (!user) {
            throw new APIError("INTERNAL_SERVER_ERROR", { message: "Could not provision user" })
          }

          const session = await ctx.context.internalAdapter.createSession(user.id)
          await setSessionCookie(ctx, { session, user })

          return ctx.json({ status: "ok" as const })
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
