import { betterAuth } from "better-auth"
import { drizzleAdapter } from "better-auth/adapters/drizzle"
import { nextCookies } from "better-auth/next-js"
import { db } from "@/lib/db"
import { env } from "@/lib/env"
import { telegramLogin } from "./telegram-plugin"

export const auth = betterAuth({
  appName: "Atria",
  baseURL: env.BETTER_AUTH_URL,
  secret: env.BETTER_AUTH_SECRET,
  database: drizzleAdapter(db, { provider: "pg" }),
  // baseURL is trusted implicitly; this adds the hosts the app is actually
  // reached at when they differ (tunnel, LAN IP, preview deploy).
  trustedOrigins: env.TRUSTED_ORIGINS,
  // Telegram is the only sign-in method (spec: "Telegram only"). No passwords
  // to reset, no email deliverability to operate. Together with the owner gate
  // in telegramLogin, this is what makes Atria single-tenant: there is no
  // second code path that can create a user.
  emailAndPassword: { enabled: false },
  user: {
    additionalFields: {
      // unique so two rows can never claim the same Telegram account. Postgres
      // permits many NULLs under a unique constraint, which is what we want
      // for any future non-Telegram user.
      telegramId: { type: "string", required: false, input: false, unique: true },
      telegramUsername: { type: "string", required: false, input: false },
    },
  },
  session: {
    expiresIn: 60 * 60 * 24 * 7,
    cookieCache: { enabled: true, maxAge: 60 * 5 },
  },
  advanced: {
    useSecureCookies: process.env.NODE_ENV === "production",
  },
  // nextCookies must be last so it observes cookies set by other plugins.
  plugins: [
    telegramLogin({
      botUsername: env.TELEGRAM_BOT_USERNAME,
      ownerTelegramId: env.OWNER_TELEGRAM_ID,
    }),
    nextCookies(),
  ],
})

export type Session = typeof auth.$Infer.Session
