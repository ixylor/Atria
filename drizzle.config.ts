import { config } from "dotenv"

// drizzle-kit runs outside Next.js, so it gets none of Next's automatic env
// loading and must read .env.local itself.
config({ path: ".env.local" })

import { defineConfig } from "drizzle-kit"

/**
 * Used for `drizzle-kit generate`, which only reads the schema and never
 * connects. Applying migrations is `pnpm db:migrate` (scripts/migrate.mjs) —
 * not `drizzle-kit migrate`, which sniffs installed packages, picks Neon's
 * websocket driver, and against the local Docker proxy reports success while
 * applying nothing.
 */
export default defineConfig({
  schema: "./lib/db/schema/index.ts",
  out: "./drizzle",
  dialect: "postgresql",
  dbCredentials: { url: process.env.DATABASE_URL! },
})
