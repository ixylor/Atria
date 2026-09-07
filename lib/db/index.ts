import { neon } from "@neondatabase/serverless"
import { drizzle } from "drizzle-orm/neon-http"
import { env } from "@/lib/env"
import * as schema from "./schema"

// Neon's HTTP driver, not a pool: a Vercel serverless invocation cannot hold
// connections open between requests, and a pool per invocation exhausts the
// database's connection limit under load.
const sql = neon(env.DATABASE_URL)

export const db = drizzle(sql, { schema })
export type Db = typeof db
