import { neon, neonConfig } from "@neondatabase/serverless"
import { drizzle } from "drizzle-orm/neon-http"
import { env } from "@/lib/env"
import * as schema from "./schema"

/**
 * Local development runs Postgres in Docker behind an HTTP proxy that speaks
 * Neon's protocol (see docker-compose.yml), so the driver below is identical in
 * both environments and no code path is exercised only in production.
 *
 * The driver derives its endpoint from the connection string's host, so
 * pointing at the proxy is a host-based override rather than a second driver.
 * `db.localtest.me` is a public wildcard domain that resolves to 127.0.0.1 —
 * needed because the driver requires a hostname it can build a URL from, and
 * because the proxy image expects that name.
 */
const LOCAL_PROXY_HOST = "db.localtest.me"
const LOCAL_PROXY_PORT = 4444

if (new URL(env.DATABASE_URL).hostname === LOCAL_PROXY_HOST) {
  neonConfig.fetchEndpoint = (host) => `http://${host}:${LOCAL_PROXY_PORT}/sql`
}

// Neon's HTTP driver, not a pool: a Vercel serverless invocation cannot hold
// connections open between requests, and a pool per invocation exhausts the
// database's connection limit under load.
const sql = neon(env.DATABASE_URL)

export const db = drizzle(sql, { schema })
export type Db = typeof db
