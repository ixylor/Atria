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
})
