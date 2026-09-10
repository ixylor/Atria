/**
 * Applies the migrations in ./drizzle.
 *
 * This exists instead of `drizzle-kit migrate` because drizzle-kit picks its
 * transport by sniffing installed packages: with `@neondatabase/serverless`
 * present it always chooses Neon's *websocket* driver, which the local Docker
 * proxy does not serve — the command then reports success while applying
 * nothing at all, which is worse than failing.
 *
 * Running the migrator over the same HTTP driver as the app means whatever can
 * migrate can also serve requests, locally and on Vercel alike.
 *
 * Usage: pnpm db:migrate
 */
import { config } from "dotenv"

config({ path: ".env.local" })

const { neon, neonConfig } = await import("@neondatabase/serverless")
const { drizzle } = await import("drizzle-orm/neon-http")
const { migrate } = await import("drizzle-orm/neon-http/migrator")

const url = process.env.DATABASE_URL
if (!url) {
  console.error("DATABASE_URL is not set. Copy .env.example to .env.local first.")
  process.exit(1)
}

const { hostname } = new URL(url)
const isLocal = hostname === "db.localtest.me"

// Mirrors lib/db/index.ts: the local proxy speaks Neon's HTTP protocol on 4444.
if (isLocal) {
  neonConfig.fetchEndpoint = (host) => `http://${host}:4444/sql`
}

console.log(`Migrating ${isLocal ? "local Docker database" : hostname}…`)

try {
  await migrate(drizzle(neon(url)), { migrationsFolder: "./drizzle" })
  console.log("Migrations applied.")
} catch (error) {
  console.error("Migration failed:", error instanceof Error ? error.message : error)
  if (isLocal) console.error("Is the database up? Try `pnpm db:up`.")
  process.exit(1)
}
