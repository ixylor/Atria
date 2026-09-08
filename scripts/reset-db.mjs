/**
 * Drops every table and lets the migrations rebuild them.
 *
 * Destructive and deliberately hard to run by accident: it requires
 * `--yes` on the command line. Everything already backed up becomes
 * unrecoverable, because the Telegram messages holding the bytes are only
 * reachable through the chat_id/message_id pointers stored here.
 *
 * Plain .mjs for the same reason `setup-telegram.mjs` is: it runs outside
 * Next.js, so it gets neither the "@/" alias nor TypeScript stripping.
 *
 * Usage: node scripts/reset-db.mjs --yes    then: pnpm db:migrate
 */
import { config } from "dotenv"
config({ path: ".env.local", quiet: true })

import { neon } from "@neondatabase/serverless"

if (!process.argv.includes("--yes")) {
  console.error("Refusing to run without --yes. This deletes every row in the database.")
  process.exit(1)
}

const url = process.env.DATABASE_URL
if (!url) {
  console.error("DATABASE_URL is not set. Check .env.local.")
  process.exit(1)
}

const sql = neon(url)

// Dropping and recreating the schema rather than truncating: it also clears the
// drizzle migration journal's table, so `db:migrate` replays from empty instead
// of believing the schema is already current.
await sql`drop schema if exists public cascade`
await sql`create schema public`
await sql`drop schema if exists drizzle cascade`

console.log("Database cleared. Run: pnpm db:migrate")
