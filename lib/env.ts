import { z } from "zod"

const schema = z.object({
  DATABASE_URL: z.string().min(1),
  BETTER_AUTH_SECRET: z.string().min(32, "BETTER_AUTH_SECRET must be at least 32 characters"),
  BETTER_AUTH_URL: z.url(),
  TELEGRAM_BOT_TOKEN: z.string().min(1),
  // The single Telegram account this deployment serves. Atria is one person's
  // space: this is the whole tenancy model. Numeric because Telegram user ids
  // are, and a typo'd username here would silently lock the owner out.
  OWNER_TELEGRAM_ID: z
    .string()
    .min(1, "OWNER_TELEGRAM_ID is required — Atria serves exactly one Telegram account")
    .regex(/^\d+$/, "OWNER_TELEGRAM_ID must be a numeric Telegram user id, not a username"),
  TELEGRAM_BOT_USERNAME: z.string().min(1),
  TELEGRAM_WEBHOOK_SECRET: z.string().min(16, "TELEGRAM_WEBHOOK_SECRET must be at least 16 characters"),
  // Mail. Every value below is optional so that a deployment with no mailbox
  // connected still boots — the alternative is that adding this feature breaks
  // `pnpm dev` for anyone who has not yet created a Google OAuth client. The
  // modules that need them call `requireMailEnv` and fail with a message
  // naming the missing variable.
  GOOGLE_CLIENT_ID: z.string().min(1).optional(),
  GOOGLE_CLIENT_SECRET: z.string().min(1).optional(),
  /**
   * Base64 of 32 random bytes: `openssl rand -base64 32`. Encrypts the OAuth
   * tokens in `mail_account`. Message bodies are deliberately not encrypted at
   * the application level — see `lib/mail/crypto.ts`.
   */
  MAIL_TOKEN_KEY: z.string().min(1).optional(),

  AZURE_OPENAI_ENDPOINT: z.string().min(1).optional(),
  AZURE_OPENAI_DEPLOYMENT: z.string().min(1).optional(),
  AZURE_OPENAI_VERSION: z.string().min(1).optional(),
  AZURE_OPENAI_API_KEY: z.string().min(1).optional(),

  // Comma-separated extra origins Better Auth should accept browser requests
  // from, on top of BETTER_AUTH_URL. Needed whenever the app is reached at a
  // host other than its baseURL - a Vercel preview deploy, a LAN IP -
  // because the origin check 403s any POST whose Origin is not on the list.
  TRUSTED_ORIGINS: z
    .string()
    .default("")
    .transform((value) =>
      value
        .split(",")
        .map((origin) => origin.trim())
        .filter(Boolean),
    ),
})

export const env = schema.parse({
  DATABASE_URL: process.env.DATABASE_URL,
  BETTER_AUTH_SECRET: process.env.BETTER_AUTH_SECRET,
  BETTER_AUTH_URL: process.env.BETTER_AUTH_URL,
  TELEGRAM_BOT_TOKEN: process.env.TELEGRAM_BOT_TOKEN,
  OWNER_TELEGRAM_ID: process.env.OWNER_TELEGRAM_ID,
  TELEGRAM_BOT_USERNAME: process.env.TELEGRAM_BOT_USERNAME,
  TELEGRAM_WEBHOOK_SECRET: process.env.TELEGRAM_WEBHOOK_SECRET,
  TRUSTED_ORIGINS: process.env.TRUSTED_ORIGINS,
  GOOGLE_CLIENT_ID: process.env.GOOGLE_CLIENT_ID,
  GOOGLE_CLIENT_SECRET: process.env.GOOGLE_CLIENT_SECRET,
  MAIL_TOKEN_KEY: process.env.MAIL_TOKEN_KEY,
  AZURE_OPENAI_ENDPOINT: process.env.AZURE_OPENAI_ENDPOINT,
  AZURE_OPENAI_DEPLOYMENT: process.env.AZURE_OPENAI_DEPLOYMENT,
  AZURE_OPENAI_VERSION: process.env.AZURE_OPENAI_VERSION,
  AZURE_OPENAI_API_KEY: process.env.AZURE_OPENAI_API_KEY,
})

/**
 * Reads an optional mail variable, throwing a message that names it.
 *
 * Optional-at-boot means the failure has to happen somewhere, and a route
 * answering "GOOGLE_CLIENT_ID is not set" beats a `undefined` reaching Google
 * and coming back as an opaque 400.
 */
export function requireEnv(name: keyof typeof env): string {
  const value = env[name]
  if (typeof value !== "string" || value.length === 0) {
    throw new Error(`${name} is not set — required to use Atria Mail`)
  }
  return value
}
