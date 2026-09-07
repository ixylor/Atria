import { config } from "dotenv"

// drizzle-kit runs outside Next.js, so it gets none of Next's automatic env
// loading and must read .env.local itself.
config({ path: ".env.local" })

import { defineConfig } from "drizzle-kit"

export default defineConfig({
  schema: "./lib/db/schema/index.ts",
  out: "./drizzle",
  dialect: "postgresql",
  dbCredentials: { url: process.env.DATABASE_URL! },
})
