# Foundation & Telegram Auth Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A deployed-shaped Next.js app where a user signs in by tapping Start in a Telegram bot, lands on a protected `/drive` page, and can sign out.

**Architecture:** Neon Postgres via Drizzle holds all truth. A custom Better Auth plugin mints a single-use nonce, the user carries it to the bot via a `t.me` deep link, the bot webhook binds their Telegram id to that nonce, and a polled status endpoint exchanges the bound nonce for a session cookie. Telegram is contacted only through one thin Bot API client.

**Tech Stack:** Next.js 16.3.4 (App Router, Turbopack) · React 19.2.8 · antd 6.6.2 · Tailwind v4 · better-auth 1.7.3 · drizzle-orm 0.45.2 · drizzle-kit 0.31.10 · @neondatabase/serverless 1.1.0 · vitest 5.0.0 · pnpm 10.25.0

**Spec:** `docs/superpowers/specs/2026-09-07-telegram-drive-design.md`

## Global Constraints

- Package manager is **pnpm**. Never run `npm install` in this repo.
- Chunk size for all future upload work is **4 MiB = 4194304 bytes**. Vercel caps request bodies at ~4.5 MB; `getFile` caps downloads at 20 MB.
- Telegram rate limits: **~1 message/second per chat**, **20 messages/minute per group/channel**, ~30/second per bot. Honour `retry_after` on HTTP 429.
- `chunk.fileId` is a **rebuildable cache**. The durable pointer is `(chatId, messageId)`. `file_id` is not documented as permanent.
- **Telegram never holds truth.** Names, hierarchy, ownership, and sharing come only from Postgres. The Bot API cannot read channel history.
- The browser must **never** receive a URL containing `TELEGRAM_BOT_TOKEN` (this rules out redirecting to `api.telegram.org/file/bot<token>/…`).
- The webhook handler **must** verify the `X-Telegram-Bot-Api-Secret-Token` header. This is the highest-severity control in the system.
- `verification` rows for login use the identifier prefix `telegram-login:` and a **5-minute** TTL, single-use.
- antd 6 note: `Button` `size` accepts `large | medium | small` — **`medium`**, not antd 5's `middle`.
- Next.js 16 generates route prop types globally: use `PageProps<"/route">` / `LayoutProps<"/">`, never hand-written param types.
- Secrets live in `.env.local` only (already gitignored via `.env*`). Never commit a real value.

---

### Task 1: Test harness, database client, and drive schema

Establishes vitest, the Neon/Drizzle connection, and the two foundation tables from the spec. `upload_session`, `chunk`, and `share_link` are deliberately **not** created here — they belong to later plans.

**Files:**
- Create: `vitest.config.ts`
- Create: `lib/env.ts`
- Create: `lib/db/index.ts`
- Create: `lib/db/schema/drive.ts`
- Create: `lib/db/schema/index.ts`
- Create: `drizzle.config.ts`
- Create: `lib/db/schema/drive.test.ts`
- Modify: `package.json` (add `test`, `db:generate`, `db:migrate` scripts)

**Interfaces:**
- Consumes: nothing.
- Produces:
  - `lib/env.ts` → `export const env: { DATABASE_URL: string; BETTER_AUTH_SECRET: string; BETTER_AUTH_URL: string; TELEGRAM_BOT_TOKEN: string; TELEGRAM_BOT_USERNAME: string; TELEGRAM_WEBHOOK_SECRET: string }`
  - `lib/db/index.ts` → `export const db` (drizzle Neon HTTP instance)
  - `lib/db/schema/drive.ts` → `export const node`, `export const storageChannel`
  - `lib/db/schema/index.ts` → re-exports everything in `schema/`

- [ ] **Step 1: Add zod as a direct dependency**

`zod` is currently only a transitive dep of better-auth. We import it directly, so it must be declared.

```bash
pnpm add zod
```

- [ ] **Step 2: Write `vitest.config.ts`**

```ts
import { defineConfig } from "vitest/config"

export default defineConfig({
  test: {
    environment: "node",
    include: ["lib/**/*.test.ts", "app/**/*.test.ts"],
    setupFiles: ["./vitest.setup.ts"],
  },
})
```

- [ ] **Step 3: Write `vitest.setup.ts`**

Tests must never depend on a developer's real `.env.local`. This gives every test deterministic fake secrets.

```ts
process.env.DATABASE_URL ??= "postgresql://test:test@localhost/test"
process.env.BETTER_AUTH_SECRET ??= "test-secret-at-least-32-characters-long"
process.env.BETTER_AUTH_URL ??= "http://localhost:3000"
process.env.TELEGRAM_BOT_TOKEN ??= "123456:TEST-TOKEN"
process.env.TELEGRAM_BOT_USERNAME ??= "vdrive_test_bot"
process.env.TELEGRAM_WEBHOOK_SECRET ??= "test-webhook-secret"
```

- [ ] **Step 4: Add scripts to `package.json`**

Add to the `"scripts"` object:

```json
"test": "vitest run",
"test:watch": "vitest",
"db:generate": "drizzle-kit generate",
"db:migrate": "drizzle-kit migrate",
"auth:generate": "npx auth@latest generate --output lib/db/schema/auth.ts"
```

- [ ] **Step 5: Write the failing test**

Create `lib/db/schema/drive.test.ts`:

```ts
import { describe, expect, it } from "vitest"
import { getTableConfig } from "drizzle-orm/pg-core"
import { node, storageChannel } from "./drive"

describe("node table", () => {
  const config = getTableConfig(node)

  it("is named node", () => {
    expect(config.name).toBe("node")
  })

  it("has the columns the spec requires", () => {
    const names = config.columns.map((c) => c.name).sort()
    expect(names).toEqual(
      [
        "created_at",
        "deleted_at",
        "encryption",
        "id",
        "kind",
        "mime_type",
        "name",
        "owner_id",
        "parent_id",
        "sha256",
        "size",
        "status",
        "updated_at",
      ].sort(),
    )
  })

  it("keeps size as bigint so files over 2GB are representable", () => {
    const size = config.columns.find((c) => c.name === "size")
    expect(size?.getSQLType()).toBe("bigint")
  })

  it("reserves a nullable encryption column so client-side encryption needs no migration", () => {
    const encryption = config.columns.find((c) => c.name === "encryption")
    expect(encryption?.notNull).toBe(false)
    expect(encryption?.getSQLType()).toBe("jsonb")
  })
})

describe("storage_channel table", () => {
  it("exists so chunk sharding is a config change, not a migration", () => {
    const config = getTableConfig(storageChannel)
    expect(config.name).toBe("storage_channel")
    const names = config.columns.map((c) => c.name).sort()
    expect(names).toEqual(["chat_id", "created_at", "id", "is_active", "last_used_at", "title"].sort())
  })
})
```

- [ ] **Step 6: Run test to verify it fails**

Run: `pnpm test lib/db/schema/drive.test.ts`
Expected: FAIL — `Failed to resolve import "./drive"`.

- [ ] **Step 7: Write `lib/env.ts`**

```ts
import { z } from "zod"

const schema = z.object({
  DATABASE_URL: z.string().min(1),
  BETTER_AUTH_SECRET: z.string().min(32, "BETTER_AUTH_SECRET must be at least 32 characters"),
  BETTER_AUTH_URL: z.string().url(),
  TELEGRAM_BOT_TOKEN: z.string().min(1),
  TELEGRAM_BOT_USERNAME: z.string().min(1),
  TELEGRAM_WEBHOOK_SECRET: z.string().min(16, "TELEGRAM_WEBHOOK_SECRET must be at least 16 characters"),
})

export const env = schema.parse({
  DATABASE_URL: process.env.DATABASE_URL,
  BETTER_AUTH_SECRET: process.env.BETTER_AUTH_SECRET,
  BETTER_AUTH_URL: process.env.BETTER_AUTH_URL,
  TELEGRAM_BOT_TOKEN: process.env.TELEGRAM_BOT_TOKEN,
  TELEGRAM_BOT_USERNAME: process.env.TELEGRAM_BOT_USERNAME,
  TELEGRAM_WEBHOOK_SECRET: process.env.TELEGRAM_WEBHOOK_SECRET,
})
```

- [ ] **Step 8: Write `lib/db/schema/drive.ts`**

`node` holds files *and* folders because every drive operation is a tree operation.

```ts
import {
  bigint,
  boolean,
  index,
  jsonb,
  pgTable,
  text,
  timestamp,
  uniqueIndex,
  uuid,
} from "drizzle-orm/pg-core"
import { sql } from "drizzle-orm"

export const node = pgTable(
  "node",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    ownerId: text("owner_id").notNull(),
    // Self-reference; null means the owner's root. Typed via AnyPgColumn-free
    // form because the FK is added in the migration, not inferred here.
    parentId: uuid("parent_id"),
    kind: text("kind", { enum: ["file", "folder"] }).notNull(),
    name: text("name").notNull(),
    mimeType: text("mime_type"),
    // bigint with mode "number" tops out at 2^53; files are far smaller than
    // that, and it avoids BigInt serialisation friction in route handlers.
    size: bigint("size", { mode: "number" }).notNull().default(0),
    sha256: text("sha256"),
    // A file stays "pending" until every chunk is stored, so half-uploaded
    // files are never listable.
    status: text("status", { enum: ["pending", "ready"] }).notNull().default("pending"),
    // Reserved for client-side encryption (spec approach C). Nullable so
    // enabling it later needs no migration.
    encryption: jsonb("encryption"),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
    updatedAt: timestamp("updated_at", { withTimezone: true }).notNull().defaultNow(),
    deletedAt: timestamp("deleted_at", { withTimezone: true }),
  },
  (t) => [
    // Two live siblings may not share a name; trashed rows are exempt.
    uniqueIndex("node_owner_parent_name_live")
      .on(t.ownerId, t.parentId, t.name)
      .where(sql`${t.deletedAt} is null`),
    index("node_owner_parent").on(t.ownerId, t.parentId),
  ],
)

export const storageChannel = pgTable("storage_channel", {
  id: uuid("id").primaryKey().defaultRandom(),
  // Telegram chat ids for channels are large and negative; text avoids any
  // precision question entirely.
  chatId: text("chat_id").notNull().unique(),
  title: text("title"),
  isActive: boolean("is_active").notNull().default(true),
  lastUsedAt: timestamp("last_used_at", { withTimezone: true }),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
})
```

- [ ] **Step 9: Write `lib/db/schema/index.ts`**

```ts
export * from "./drive"
```

- [ ] **Step 10: Run test to verify it passes**

Run: `pnpm test lib/db/schema/drive.test.ts`
Expected: PASS — 5 tests.

- [ ] **Step 11: Write `lib/db/index.ts`**

Neon's HTTP driver is used because Vercel serverless invocations cannot hold a connection pool.

```ts
import { neon } from "@neondatabase/serverless"
import { drizzle } from "drizzle-orm/neon-http"
import { env } from "@/lib/env"
import * as schema from "./schema"

const sql = neon(env.DATABASE_URL)

export const db = drizzle(sql, { schema })
export type Db = typeof db
```

- [ ] **Step 12: Write `drizzle.config.ts`**

```ts
import "dotenv/config"
import { defineConfig } from "drizzle-kit"

export default defineConfig({
  schema: "./lib/db/schema/index.ts",
  out: "./drizzle",
  dialect: "postgresql",
  dbCredentials: { url: process.env.DATABASE_URL! },
})
```

- [ ] **Step 13: Install dotenv so drizzle-kit reads `.env.local`**

drizzle-kit runs outside Next.js, so it does not get Next's automatic env loading.

```bash
pnpm add -D dotenv
```

Then change the first line of `drizzle.config.ts` to load the right file:

```ts
import { config } from "dotenv"
config({ path: ".env.local" })
```

(replacing `import "dotenv/config"`).

- [ ] **Step 14: Generate and apply the migration**

```bash
pnpm db:generate
pnpm db:migrate
```

Expected: a new file under `drizzle/`, and `node` + `storage_channel` created in Neon. If `db:migrate` reports no `DATABASE_URL`, confirm `.env.local` exists and contains it.

- [ ] **Step 15: Commit**

```bash
git add vitest.config.ts vitest.setup.ts drizzle.config.ts lib/env.ts lib/db package.json pnpm-lock.yaml drizzle
git commit -m "feat: add vitest, Neon/Drizzle client, and node/storage_channel schema"
```

---

### Task 2: Telegram Bot API client

One choke point for every Telegram call, so rate-limit handling exists in exactly one place.

**Files:**
- Create: `lib/telegram/client.ts`
- Create: `lib/telegram/client.test.ts`

**Interfaces:**
- Consumes: `env` from `lib/env.ts`.
- Produces:
  - `export class TelegramError extends Error { readonly description: string; readonly errorCode: number; readonly retryAfter?: number }`
  - `export async function callTelegram<T>(method: string, payload?: unknown): Promise<T>`
  - `export async function sendMessage(chatId: string | number, text: string): Promise<{ message_id: number }>`
  - `export async function setWebhook(url: string, secretToken: string): Promise<boolean>`

- [ ] **Step 1: Write the failing test**

Create `lib/telegram/client.test.ts`:

```ts
import { afterEach, describe, expect, it, vi } from "vitest"
import { callTelegram, sendMessage, TelegramError } from "./client"

function mockFetchOnce(body: unknown, status = 200) {
  return vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(
    new Response(JSON.stringify(body), {
      status,
      headers: { "content-type": "application/json" },
    }),
  )
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe("callTelegram", () => {
  it("posts to the method URL and unwraps the result envelope", async () => {
    const fetchSpy = mockFetchOnce({ ok: true, result: { message_id: 7 } })

    const result = await callTelegram<{ message_id: number }>("sendMessage", { chat_id: 1, text: "hi" })

    expect(result).toEqual({ message_id: 7 })
    const [url, init] = fetchSpy.mock.calls[0]
    expect(String(url)).toBe("https://api.telegram.org/bot123456:TEST-TOKEN/sendMessage")
    expect(init?.method).toBe("POST")
    expect(JSON.parse(String(init?.body))).toEqual({ chat_id: 1, text: "hi" })
  })

  it("never leaks the bot token in the thrown error", async () => {
    mockFetchOnce({ ok: false, error_code: 400, description: "Bad Request: chat not found" }, 400)

    const error = await callTelegram("sendMessage", { chat_id: 1 }).catch((e) => e)

    expect(error).toBeInstanceOf(TelegramError)
    expect(error.message).not.toContain("TEST-TOKEN")
    expect(error.description).toBe("Bad Request: chat not found")
    expect(error.errorCode).toBe(400)
  })

  it("surfaces retry_after on 429 so callers can back off correctly", async () => {
    mockFetchOnce(
      { ok: false, error_code: 429, description: "Too Many Requests: retry after 12", parameters: { retry_after: 12 } },
      429,
    )

    const error = await callTelegram("sendMessage", { chat_id: 1 }).catch((e) => e)

    expect(error).toBeInstanceOf(TelegramError)
    expect(error.retryAfter).toBe(12)
  })
})

describe("sendMessage", () => {
  it("passes the chat id and text through", async () => {
    const fetchSpy = mockFetchOnce({ ok: true, result: { message_id: 3 } })

    await sendMessage("-1001234567890", "signed in")

    expect(JSON.parse(String(fetchSpy.mock.calls[0][1]?.body))).toEqual({
      chat_id: "-1001234567890",
      text: "signed in",
    })
  })
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `pnpm test lib/telegram/client.test.ts`
Expected: FAIL — `Failed to resolve import "./client"`.

- [ ] **Step 3: Write `lib/telegram/client.ts`**

```ts
import { env } from "@/lib/env"

const API_ROOT = "https://api.telegram.org"

type TelegramEnvelope<T> = {
  ok: boolean
  result?: T
  description?: string
  error_code?: number
  parameters?: { retry_after?: number; migrate_to_chat_id?: number }
}

export class TelegramError extends Error {
  readonly description: string
  readonly errorCode: number
  readonly retryAfter?: number

  constructor(method: string, envelope: TelegramEnvelope<unknown>) {
    // The method name is safe to include; the URL is not, because it embeds
    // the bot token.
    super(`Telegram ${method} failed: ${envelope.description ?? "unknown error"}`)
    this.name = "TelegramError"
    this.description = envelope.description ?? "unknown error"
    this.errorCode = envelope.error_code ?? 0
    this.retryAfter = envelope.parameters?.retry_after
  }
}

export async function callTelegram<T>(method: string, payload?: unknown): Promise<T> {
  const response = await fetch(`${API_ROOT}/bot${env.TELEGRAM_BOT_TOKEN}/${method}`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload ?? {}),
    cache: "no-store",
  })

  const envelope = (await response.json()) as TelegramEnvelope<T>

  if (!envelope.ok || envelope.result === undefined) {
    throw new TelegramError(method, envelope)
  }

  return envelope.result
}

export function sendMessage(chatId: string | number, text: string) {
  return callTelegram<{ message_id: number }>("sendMessage", { chat_id: chatId, text })
}

export function setWebhook(url: string, secretToken: string) {
  return callTelegram<boolean>("setWebhook", {
    url,
    secret_token: secretToken,
    allowed_updates: ["message"],
  })
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `pnpm test lib/telegram/client.test.ts`
Expected: PASS — 4 tests.

- [ ] **Step 5: Commit**

```bash
git add lib/telegram/client.ts lib/telegram/client.test.ts
git commit -m "feat: add Telegram Bot API client with retry_after handling"
```

---

### Task 3: Webhook authentication and `/start` parsing

Pure functions, tested exhaustively, because a mistake here lets anyone forge a login as any Telegram user.

**Files:**
- Create: `lib/telegram/webhook-auth.ts`
- Create: `lib/telegram/webhook-auth.test.ts`

**Interfaces:**
- Consumes: `env` from `lib/env.ts`.
- Produces:
  - `export function isValidWebhookSecret(header: string | null): boolean`
  - `export function parseStartPayload(text: string | undefined): string | null`
  - `export type TelegramFrom = { id: number; username?: string; first_name?: string }`
  - `export function extractFrom(update: unknown): TelegramFrom | null`

- [ ] **Step 1: Write the failing test**

Create `lib/telegram/webhook-auth.test.ts`:

```ts
import { describe, expect, it } from "vitest"
import { extractFrom, isValidWebhookSecret, parseStartPayload } from "./webhook-auth"

describe("isValidWebhookSecret", () => {
  it("accepts the configured secret", () => {
    expect(isValidWebhookSecret("test-webhook-secret")).toBe(true)
  })

  it("rejects a missing header", () => {
    expect(isValidWebhookSecret(null)).toBe(false)
  })

  it("rejects an empty header", () => {
    expect(isValidWebhookSecret("")).toBe(false)
  })

  it("rejects a wrong secret of the same length", () => {
    expect(isValidWebhookSecret("test-webhook-secreT")).toBe(false)
  })

  it("rejects a prefix of the real secret", () => {
    expect(isValidWebhookSecret("test-webhook")).toBe(false)
  })
})

describe("parseStartPayload", () => {
  it("extracts the nonce from a start command", () => {
    expect(parseStartPayload("/start abc123")).toBe("abc123")
  })

  it("tolerates the bot-suffixed form Telegram uses in groups", () => {
    expect(parseStartPayload("/start@vdrive_test_bot abc123")).toBe("abc123")
  })

  it("tolerates extra whitespace", () => {
    expect(parseStartPayload("  /start   abc123  ")).toBe("abc123")
  })

  it("returns null for a bare start with no payload", () => {
    expect(parseStartPayload("/start")).toBeNull()
  })

  it("returns null for any other message", () => {
    expect(parseStartPayload("hello")).toBeNull()
  })

  it("returns null for undefined text", () => {
    expect(parseStartPayload(undefined)).toBeNull()
  })

  it("rejects a payload with characters outside the nonce alphabet", () => {
    expect(parseStartPayload("/start abc/../etc")).toBeNull()
  })
})

describe("extractFrom", () => {
  it("pulls the sender out of a message update", () => {
    expect(
      extractFrom({ message: { from: { id: 42, username: "vikas", first_name: "Vikas" }, text: "/start x" } }),
    ).toEqual({ id: 42, username: "vikas", first_name: "Vikas" })
  })

  it("returns null when the update has no message sender", () => {
    expect(extractFrom({ edited_message: {} })).toBeNull()
  })

  it("returns null for a non-object update", () => {
    expect(extractFrom("nope")).toBeNull()
  })

  it("returns null when the sender id is not a number", () => {
    expect(extractFrom({ message: { from: { id: "42" } } })).toBeNull()
  })
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `pnpm test lib/telegram/webhook-auth.test.ts`
Expected: FAIL — `Failed to resolve import "./webhook-auth"`.

- [ ] **Step 3: Write `lib/telegram/webhook-auth.ts`**

```ts
import { env } from "@/lib/env"

// Nonces are base64url, so this is the only alphabet a legitimate /start
// payload can use. Anything else is discarded before it reaches the database.
const NONCE_PATTERN = /^[A-Za-z0-9_-]{16,128}$/

/**
 * Constant-time comparison. A length-dependent early return would leak the
 * secret's length, so compare over a fixed number of iterations.
 */
function timingSafeEqual(a: string, b: string): boolean {
  const length = Math.max(a.length, b.length)
  let mismatch = a.length === b.length ? 0 : 1
  for (let i = 0; i < length; i++) {
    mismatch |= a.charCodeAt(i) ^ b.charCodeAt(i)
  }
  return mismatch === 0
}

export function isValidWebhookSecret(header: string | null): boolean {
  if (!header) return false
  return timingSafeEqual(header, env.TELEGRAM_WEBHOOK_SECRET)
}

export function parseStartPayload(text: string | undefined): string | null {
  if (!text) return null
  const match = text.trim().match(/^\/start(?:@\S+)?\s+(\S+)$/)
  if (!match) return null
  const payload = match[1]
  return NONCE_PATTERN.test(payload) ? payload : null
}

export type TelegramFrom = {
  id: number
  username?: string
  first_name?: string
}

export function extractFrom(update: unknown): TelegramFrom | null {
  if (typeof update !== "object" || update === null) return null
  const message = (update as { message?: unknown }).message
  if (typeof message !== "object" || message === null) return null
  const from = (message as { from?: unknown }).from
  if (typeof from !== "object" || from === null) return null
  const { id, username, first_name } = from as Record<string, unknown>
  if (typeof id !== "number") return null
  return {
    id,
    username: typeof username === "string" ? username : undefined,
    first_name: typeof first_name === "string" ? first_name : undefined,
  }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `pnpm test lib/telegram/webhook-auth.test.ts`
Expected: PASS — 16 tests.

- [ ] **Step 5: Commit**

```bash
git add lib/telegram/webhook-auth.ts lib/telegram/webhook-auth.test.ts
git commit -m "feat: add webhook secret verification and /start payload parsing"
```

---

### Task 4: Better Auth instance, generated schema, and route handler

**Files:**
- Create: `lib/auth/index.ts`
- Create: `lib/auth/client.ts`
- Create: `app/api/auth/[...all]/route.ts`
- Create: `lib/db/schema/auth.ts` (generated by the Better Auth CLI — do not hand-write)
- Modify: `lib/db/schema/index.ts`
- Create: `lib/auth/auth.test.ts`

**Interfaces:**
- Consumes: `db` from `lib/db/index.ts`, `env` from `lib/env.ts`.
- Produces:
  - `lib/auth/index.ts` → `export const auth`, `export type Session = typeof auth.$Infer.Session`
  - `lib/auth/client.ts` → `export const authClient`, `export const { useSession, signOut }`

- [ ] **Step 1: Write the failing test**

Create `lib/auth/auth.test.ts`:

```ts
import { describe, expect, it } from "vitest"
import { auth } from "./index"

describe("auth instance", () => {
  it("answers the health endpoint", async () => {
    const response = await auth.handler(new Request("http://localhost:3000/api/auth/ok"))
    expect(response.status).toBe(200)
    await expect(response.json()).resolves.toMatchObject({ ok: true })
  })

  it("declares telegramId as an additional user field so it can be queried", () => {
    expect(auth.options.user?.additionalFields?.telegramId).toMatchObject({
      type: "string",
      required: false,
    })
  })

  it("disables email and password sign-in — Telegram is the only method", () => {
    expect(auth.options.emailAndPassword?.enabled).toBeFalsy()
  })
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `pnpm test lib/auth/auth.test.ts`
Expected: FAIL — `Failed to resolve import "./index"`.

- [ ] **Step 3: Write `lib/auth/index.ts`**

Telegram supplies no email address, so a stable synthetic one is generated per Telegram id. Better Auth requires `email` for user creation; nothing is ever sent to it.

```ts
import { betterAuth } from "better-auth"
import { drizzleAdapter } from "better-auth/adapters/drizzle"
import { nextCookies } from "better-auth/next-js"
import { db } from "@/lib/db"
import { env } from "@/lib/env"

export const auth = betterAuth({
  appName: "v-drive",
  baseURL: env.BETTER_AUTH_URL,
  secret: env.BETTER_AUTH_SECRET,
  database: drizzleAdapter(db, { provider: "pg" }),
  // Telegram is the only sign-in method (spec: "Telegram only").
  emailAndPassword: { enabled: false },
  user: {
    additionalFields: {
      telegramId: { type: "string", required: false, input: false },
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
  // nextCookies must be last so it can observe cookies set by other plugins.
  plugins: [nextCookies()],
})

export type Session = typeof auth.$Infer.Session
```

- [ ] **Step 4: Generate the Better Auth tables**

```bash
pnpm auth:generate
```

Expected: `lib/db/schema/auth.ts` containing `user`, `session`, `account`, `verification` Drizzle tables including the two additional user fields. Do not edit it by hand — re-run this command whenever auth config changes.

- [ ] **Step 5: Re-export the generated schema**

Change `lib/db/schema/index.ts` to:

```ts
export * from "./auth"
export * from "./drive"
```

- [ ] **Step 6: Apply the auth migration**

```bash
pnpm db:generate
pnpm db:migrate
```

Expected: `user`, `session`, `account`, and `verification` created in Neon.

- [ ] **Step 7: Run test to verify it passes**

Run: `pnpm test lib/auth/auth.test.ts`
Expected: PASS — 3 tests. The health check reaches the fake `DATABASE_URL` from `vitest.setup.ts` but `/ok` does not query the database, so it succeeds.

- [ ] **Step 8: Write `app/api/auth/[...all]/route.ts`**

```ts
import { toNextJsHandler } from "better-auth/next-js"
import { auth } from "@/lib/auth"

export const { GET, POST } = toNextJsHandler(auth)
```

- [ ] **Step 9: Write `lib/auth/client.ts`**

```ts
"use client"

import { createAuthClient } from "better-auth/react"

export const authClient = createAuthClient()

export const { useSession, signOut } = authClient
```

- [ ] **Step 10: Verify the running app serves the health endpoint**

```bash
pnpm dev
```

In another terminal: `curl http://localhost:3000/api/auth/ok`
Expected: `{"ok":true}`. Stop the dev server afterwards.

- [ ] **Step 11: Commit**

```bash
git add lib/auth app/api/auth lib/db/schema drizzle
git commit -m "feat: add Better Auth instance, generated schema, and route handler"
```

---

### Task 5: Telegram login plugin — `start` endpoint

**Files:**
- Create: `lib/auth/telegram-plugin.ts`
- Create: `lib/auth/telegram-plugin.test.ts`
- Modify: `lib/auth/index.ts` (register the plugin)

**Interfaces:**
- Consumes: `createAuthEndpoint` from `better-auth/api`, `setSessionCookie` from `better-auth/cookies`.
- Produces:
  - `export const LOGIN_IDENTIFIER_PREFIX = "telegram-login:"`
  - `export const NONCE_TTL_MS = 5 * 60 * 1000`
  - `export type TelegramLoginOptions = { botUsername: string }`
  - `export function telegramLogin(options: TelegramLoginOptions): BetterAuthPlugin`
  - Endpoint `POST /telegram/start` → `{ nonce: string; url: string; expiresAt: string }`
  - Client-callable as `auth.api.telegramStart({ body: {} })`

- [ ] **Step 1: Write the failing test**

Create `lib/auth/telegram-plugin.test.ts`. `memoryAdapter` keeps these tests database-free.

```ts
import { describe, expect, it } from "vitest"
import { betterAuth } from "better-auth"
import { memoryAdapter } from "better-auth/adapters/memory"
import { LOGIN_IDENTIFIER_PREFIX, telegramLogin } from "./telegram-plugin"

function makeAuth() {
  return betterAuth({
    baseURL: "http://localhost:3000",
    secret: "test-secret-at-least-32-characters-long",
    database: memoryAdapter({}),
    emailAndPassword: { enabled: false },
    user: {
      additionalFields: {
        telegramId: { type: "string", required: false, input: false },
        telegramUsername: { type: "string", required: false, input: false },
      },
    },
    plugins: [telegramLogin({ botUsername: "vdrive_test_bot" })],
  })
}

describe("telegram/start", () => {
  it("returns a deep link pointing at the configured bot", async () => {
    const auth = makeAuth()

    const result = await auth.api.telegramStart({ body: {} })

    expect(result.url).toBe(`https://t.me/vdrive_test_bot?start=${result.nonce}`)
  })

  it("mints a nonce with at least 128 bits of entropy in the base64url alphabet", async () => {
    const auth = makeAuth()

    const { nonce } = await auth.api.telegramStart({ body: {} })

    expect(nonce).toMatch(/^[A-Za-z0-9_-]+$/)
    expect(nonce.length).toBeGreaterThanOrEqual(22)
  })

  it("never returns the same nonce twice", async () => {
    const auth = makeAuth()

    const first = await auth.api.telegramStart({ body: {} })
    const second = await auth.api.telegramStart({ body: {} })

    expect(first.nonce).not.toBe(second.nonce)
  })

  it("stores a pending verification row the webhook can find", async () => {
    const auth = makeAuth()

    const { nonce } = await auth.api.telegramStart({ body: {} })

    const ctx = await auth.$context
    const row = await ctx.internalAdapter.findVerificationValue(`${LOGIN_IDENTIFIER_PREFIX}${nonce}`)
    expect(row).not.toBeNull()
    expect(JSON.parse(row!.value)).toEqual({ status: "pending" })
  })

  it("expires the nonce five minutes out", async () => {
    const auth = makeAuth()

    const before = Date.now()
    const { nonce, expiresAt } = await auth.api.telegramStart({ body: {} })

    const ctx = await auth.$context
    const row = await ctx.internalAdapter.findVerificationValue(`${LOGIN_IDENTIFIER_PREFIX}${nonce}`)
    const ttl = new Date(row!.expiresAt).getTime() - before
    expect(ttl).toBeGreaterThan(4 * 60 * 1000)
    expect(ttl).toBeLessThanOrEqual(5 * 60 * 1000 + 1000)
    expect(new Date(expiresAt).getTime()).toBeGreaterThan(before)
  })
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `pnpm test lib/auth/telegram-plugin.test.ts`
Expected: FAIL — `Failed to resolve import "./telegram-plugin"`.

- [ ] **Step 3: Write `lib/auth/telegram-plugin.ts`**

```ts
import { createAuthEndpoint } from "better-auth/api"
import type { BetterAuthPlugin } from "better-auth"
import { z } from "zod"

export const LOGIN_IDENTIFIER_PREFIX = "telegram-login:"
export const NONCE_TTL_MS = 5 * 60 * 1000

export type TelegramLoginOptions = {
  /** Bot username without the leading @, used to build the t.me deep link. */
  botUsername: string
}

/** Pending, then bound by the webhook once a Telegram user proves identity. */
export type LoginState =
  | { status: "pending" }
  | { status: "bound"; telegramId: string; username?: string; firstName?: string }

/** 24 bytes -> 32 base64url chars, comfortably above the 128-bit floor. */
function mintNonce(): string {
  const bytes = new Uint8Array(24)
  crypto.getRandomValues(bytes)
  return btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "")
}

export function telegramLogin(options: TelegramLoginOptions) {
  return {
    id: "telegram-login",

    endpoints: {
      telegramStart: createAuthEndpoint(
        "/telegram/start",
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
    },

    // The login endpoints are unauthenticated, so they get their own budget.
    rateLimit: [
      { pathMatcher: (path) => path === "/telegram/start", window: 60, max: 10 },
      { pathMatcher: (path) => path === "/telegram/status", window: 60, max: 120 },
    ],
  } satisfies BetterAuthPlugin
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `pnpm test lib/auth/telegram-plugin.test.ts`
Expected: PASS — 5 tests.

- [ ] **Step 5: Register the plugin in `lib/auth/index.ts`**

Add the imports and put the plugin before `nextCookies()`:

```ts
import { telegramLogin } from "./telegram-plugin"
```

```ts
  plugins: [telegramLogin({ botUsername: env.TELEGRAM_BOT_USERNAME }), nextCookies()],
```

- [ ] **Step 6: Run the whole suite**

Run: `pnpm test`
Expected: PASS — all tests from Tasks 1-5.

- [ ] **Step 7: Commit**

```bash
git add lib/auth
git commit -m "feat: add telegram/start endpoint minting single-use login nonces"
```

---

### Task 6: Telegram login plugin — `bind` and `status`

`bind` is server-only (never reachable over HTTP) and is what the webhook route calls. `status` is what the browser polls.

**Files:**
- Modify: `lib/auth/telegram-plugin.ts`
- Modify: `lib/auth/telegram-plugin.test.ts`

**Interfaces:**
- Consumes: `LOGIN_IDENTIFIER_PREFIX`, `LoginState` from Task 5.
- Produces:
  - Endpoint `telegramBind` (server-only) → `auth.api.telegramBind({ body: { nonce, telegramId, username?, firstName? } })` → `{ bound: boolean }`
  - Endpoint `GET /telegram/status?nonce=` → `auth.api.telegramStatus({ query: { nonce } })` → `{ status: "pending" | "ok" | "expired" }`

- [ ] **Step 1: Write the failing tests**

Append to `lib/auth/telegram-plugin.test.ts`:

```ts
describe("telegram/bind", () => {
  it("binds a Telegram id to a pending nonce", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })

    const result = await auth.api.telegramBind({
      body: { nonce, telegramId: "42", username: "vikas", firstName: "Vikas" },
    })

    expect(result).toEqual({ bound: true })
  })

  it("refuses an unknown nonce, so a guessed nonce cannot create a login", async () => {
    const auth = makeAuth()

    const result = await auth.api.telegramBind({
      body: { nonce: "aaaaaaaaaaaaaaaaaaaaaa", telegramId: "42" },
    })

    expect(result).toEqual({ bound: false })
  })

  it("refuses to rebind an already bound nonce", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "42" } })

    const result = await auth.api.telegramBind({ body: { nonce, telegramId: "99" } })

    expect(result).toEqual({ bound: false })
  })
})

describe("telegram/status", () => {
  it("reports pending before the user taps Start", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })

    const result = await auth.api.telegramStatus({ query: { nonce } })

    expect(result.status).toBe("pending")
  })

  it("reports expired for an unknown nonce without revealing anything else", async () => {
    const auth = makeAuth()

    const result = await auth.api.telegramStatus({ query: { nonce: "aaaaaaaaaaaaaaaaaaaaaa" } })

    expect(result).toEqual({ status: "expired" })
  })

  it("creates a user with the Telegram id once bound", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "42", username: "vikas", firstName: "Vikas" } })

    const result = await auth.api.telegramStatus({ query: { nonce } })

    expect(result.status).toBe("ok")
    const ctx = await auth.$context
    const owner = await ctx.internalAdapter.findAccountOwnerByKey({ providerId: "telegram", accountId: "42" })
    expect(owner?.user).toMatchObject({ telegramId: "42", telegramUsername: "vikas", name: "Vikas" })
  })

  it("reuses the existing user on a second login instead of duplicating", async () => {
    const auth = makeAuth()

    const first = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce: first.nonce, telegramId: "42" } })
    await auth.api.telegramStatus({ query: { nonce: first.nonce } })

    const second = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce: second.nonce, telegramId: "42" } })
    await auth.api.telegramStatus({ query: { nonce: second.nonce } })

    const ctx = await auth.$context
    const users = await ctx.internalAdapter.listUsers()
    expect(users.filter((u) => (u as { telegramId?: string }).telegramId === "42")).toHaveLength(1)
  })

  it("consumes the nonce, so replaying it cannot mint a second session", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "42" } })

    await auth.api.telegramStatus({ query: { nonce } })
    const replay = await auth.api.telegramStatus({ query: { nonce } })

    expect(replay).toEqual({ status: "expired" })
  })

  it("never returns the Telegram id to the caller", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "42" } })

    const result = await auth.api.telegramStatus({ query: { nonce } })

    expect(JSON.stringify(result)).not.toContain("42")
  })
})
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `pnpm test lib/auth/telegram-plugin.test.ts`
Expected: FAIL — `auth.api.telegramBind is not a function`.

- [ ] **Step 3: Add the endpoints to `lib/auth/telegram-plugin.ts`**

Add these imports at the top:

```ts
import { setSessionCookie } from "better-auth/cookies"
import { APIError } from "better-auth/api"
```

Add both endpoints inside the `endpoints` object, after `telegramStart`:

```ts
      /**
       * Server-only: called by the Telegram webhook route after it has
       * verified the request came from Telegram. Never exposed over HTTP,
       * because a caller who could reach it could log in as anyone.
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

          const owner = await ctx.context.internalAdapter.findAccountOwnerByKey({
            providerId: "telegram",
            accountId: state.telegramId,
          })

          let user = owner?.user
          if (!user) {
            // Telegram supplies no email. A stable synthetic address satisfies
            // Better Auth's required field; nothing is ever sent to it.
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
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `pnpm test lib/auth/telegram-plugin.test.ts`
Expected: PASS — 15 tests. If `createOAuthUser`'s return shape differs, inspect it with
`node -e "console.log(Object.keys(require('better-auth')))"` and check
`node_modules/.pnpm/@better-auth+core*/node_modules/@better-auth/core/dist/types/context.d.mts` around the `InternalAdapter` interface, then adjust the destructuring — not the test.

- [ ] **Step 5: Commit**

```bash
git add lib/auth
git commit -m "feat: add telegram bind and status endpoints issuing sessions"
```

---

### Task 7: Webhook route

**Files:**
- Create: `app/api/telegram/webhook/route.ts`
- Create: `app/api/telegram/webhook/route.test.ts`

**Interfaces:**
- Consumes: `isValidWebhookSecret`, `parseStartPayload`, `extractFrom` (Task 3); `sendMessage` (Task 2); `auth.api.telegramBind` (Task 6).
- Produces: `export async function POST(request: Request): Promise<Response>`

- [ ] **Step 1: Write the failing test**

Create `app/api/telegram/webhook/route.test.ts`:

```ts
import { afterEach, describe, expect, it, vi } from "vitest"

vi.mock("@/lib/telegram/client", () => ({
  sendMessage: vi.fn().mockResolvedValue({ message_id: 1 }),
}))

vi.mock("@/lib/auth", () => ({
  auth: { api: { telegramBind: vi.fn().mockResolvedValue({ bound: true }) } },
}))

const { sendMessage } = await import("@/lib/telegram/client")
const { auth } = await import("@/lib/auth")
const { POST } = await import("./route")

function webhookRequest(update: unknown, secret: string | null = "test-webhook-secret") {
  const headers: Record<string, string> = { "content-type": "application/json" }
  if (secret !== null) headers["x-telegram-bot-api-secret-token"] = secret
  return new Request("http://localhost:3000/api/telegram/webhook", {
    method: "POST",
    headers,
    body: JSON.stringify(update),
  })
}

afterEach(() => {
  vi.clearAllMocks()
})

describe("POST /api/telegram/webhook", () => {
  it("rejects a request with no secret header and does not bind", async () => {
    const response = await POST(webhookRequest({ message: { from: { id: 1 }, text: "/start abcdefghijklmnopqrstuv" } }, null))

    expect(response.status).toBe(401)
    expect(auth.api.telegramBind).not.toHaveBeenCalled()
  })

  it("rejects a wrong secret header and does not bind", async () => {
    const response = await POST(webhookRequest({ message: { from: { id: 1 }, text: "/start abcdefghijklmnopqrstuv" } }, "wrong"))

    expect(response.status).toBe(401)
    expect(auth.api.telegramBind).not.toHaveBeenCalled()
  })

  it("binds the sender to the nonce and confirms in chat", async () => {
    const response = await POST(
      webhookRequest({
        message: {
          chat: { id: 555 },
          from: { id: 42, username: "vikas", first_name: "Vikas" },
          text: "/start abcdefghijklmnopqrstuv",
        },
      }),
    )

    expect(response.status).toBe(200)
    expect(auth.api.telegramBind).toHaveBeenCalledWith({
      body: { nonce: "abcdefghijklmnopqrstuv", telegramId: "42", username: "vikas", firstName: "Vikas" },
    })
    expect(sendMessage).toHaveBeenCalledWith(555, expect.stringContaining("signed in"))
  })

  it("tells the user when the link is stale instead of failing silently", async () => {
    vi.mocked(auth.api.telegramBind).mockResolvedValueOnce({ bound: false })

    const response = await POST(
      webhookRequest({
        message: { chat: { id: 555 }, from: { id: 42 }, text: "/start abcdefghijklmnopqrstuv" },
      }),
    )

    expect(response.status).toBe(200)
    expect(sendMessage).toHaveBeenCalledWith(555, expect.stringContaining("expired"))
  })

  it("acknowledges a non-start message without binding", async () => {
    const response = await POST(webhookRequest({ message: { chat: { id: 555 }, from: { id: 42 }, text: "hello" } }))

    expect(response.status).toBe(200)
    expect(auth.api.telegramBind).not.toHaveBeenCalled()
  })

  it("returns 200 on malformed JSON so Telegram stops retrying", async () => {
    const response = await POST(
      new Request("http://localhost:3000/api/telegram/webhook", {
        method: "POST",
        headers: {
          "content-type": "application/json",
          "x-telegram-bot-api-secret-token": "test-webhook-secret",
        },
        body: "{not json",
      }),
    )

    expect(response.status).toBe(200)
    expect(auth.api.telegramBind).not.toHaveBeenCalled()
  })
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `pnpm test app/api/telegram/webhook/route.test.ts`
Expected: FAIL — `Failed to resolve import "./route"`.

- [ ] **Step 3: Write `app/api/telegram/webhook/route.ts`**

```ts
import { auth } from "@/lib/auth"
import { sendMessage } from "@/lib/telegram/client"
import { extractFrom, isValidWebhookSecret, parseStartPayload } from "@/lib/telegram/webhook-auth"

/**
 * Telegram retries any non-2xx response, so every outcome we cannot fix by
 * retrying answers 200. Only an unauthenticated request answers 401 — that one
 * is not Telegram, and it must never reach the bind endpoint.
 */
export async function POST(request: Request): Promise<Response> {
  if (!isValidWebhookSecret(request.headers.get("x-telegram-bot-api-secret-token"))) {
    return Response.json({ ok: false }, { status: 401 })
  }

  let update: unknown
  try {
    update = await request.json()
  } catch {
    return Response.json({ ok: true })
  }

  const from = extractFrom(update)
  const text = (update as { message?: { text?: string } }).message?.text
  const chatId = (update as { message?: { chat?: { id?: number } } }).message?.chat?.id
  const nonce = parseStartPayload(text)

  if (!from || !nonce || chatId === undefined) {
    return Response.json({ ok: true })
  }

  const { bound } = await auth.api.telegramBind({
    body: {
      nonce,
      telegramId: String(from.id),
      username: from.username,
      firstName: from.first_name,
    },
  })

  await sendMessage(
    chatId,
    bound
      ? "You are signed in to v-drive. Head back to your browser."
      : "That login link has expired. Start a new sign-in from v-drive and try again.",
  )

  return Response.json({ ok: true })
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `pnpm test app/api/telegram/webhook/route.test.ts`
Expected: PASS — 6 tests.

- [ ] **Step 5: Commit**

```bash
git add app/api/telegram
git commit -m "feat: add Telegram webhook route with mandatory secret verification"
```

---

### Task 8: Login page

**Files:**
- Create: `app/login/page.tsx`
- Create: `app/login/telegram-login.tsx`

**Interfaces:**
- Consumes: `authClient` from `lib/auth/client.ts`; the `telegram/start` and `telegram/status` endpoints.
- Produces: a route at `/login`.

- [ ] **Step 1: Write `app/login/page.tsx`**

A server component that bounces already-signed-in users away.

```tsx
import { headers } from "next/headers"
import { redirect } from "next/navigation"
import { auth } from "@/lib/auth"
import { TelegramLogin } from "./telegram-login"

export default async function LoginPage() {
  const session = await auth.api.getSession({ headers: await headers() })
  if (session) redirect("/drive")

  return (
    <main className="flex flex-1 items-center justify-center p-6">
      <TelegramLogin />
    </main>
  )
}
```

- [ ] **Step 2: Write `app/login/telegram-login.tsx`**

antd components are client components. `size="medium"` is the antd 6 spelling.

```tsx
"use client"

import { useCallback, useEffect, useRef, useState } from "react"
import { useRouter } from "next/navigation"
import { Alert, Button, Card, Space, Typography } from "antd"
import { authClient } from "@/lib/auth/client"

const POLL_INTERVAL_MS = 2000

type Phase = "idle" | "waiting" | "expired" | "error"

export function TelegramLogin() {
  const router = useRouter()
  const [phase, setPhase] = useState<Phase>("idle")
  const [deepLink, setDeepLink] = useState<string | null>(null)
  const timer = useRef<ReturnType<typeof setInterval> | null>(null)

  const stopPolling = useCallback(() => {
    if (timer.current) {
      clearInterval(timer.current)
      timer.current = null
    }
  }, [])

  useEffect(() => stopPolling, [stopPolling])

  const begin = useCallback(async () => {
    setPhase("waiting")
    try {
      const started = await authClient.$fetch<{ nonce: string; url: string }>("/telegram/start", {
        method: "POST",
      })
      const data = started.data
      if (!data) throw new Error("no data")

      setDeepLink(data.url)
      window.open(data.url, "_blank", "noopener,noreferrer")

      timer.current = setInterval(async () => {
        const polled = await authClient.$fetch<{ status: "pending" | "ok" | "expired" }>(
          `/telegram/status?nonce=${encodeURIComponent(data.nonce)}`,
          { method: "GET" },
        )
        const status = polled.data?.status
        if (status === "ok") {
          stopPolling()
          router.replace("/drive")
        } else if (status === "expired") {
          stopPolling()
          setPhase("expired")
        }
      }, POLL_INTERVAL_MS)
    } catch {
      stopPolling()
      setPhase("error")
    }
  }, [router, stopPolling])

  return (
    <Card style={{ maxWidth: 420, width: "100%" }}>
      <Space direction="vertical" size="middle" style={{ display: "flex" }}>
        <Typography.Title level={3} style={{ marginBottom: 0 }}>
          Sign in to v-drive
        </Typography.Title>
        <Typography.Text type="secondary">
          We use Telegram to identify you. No password, no email.
        </Typography.Text>

        {phase === "expired" && (
          <Alert type="warning" showIcon message="That link expired. Start again." />
        )}
        {phase === "error" && (
          <Alert type="error" showIcon message="Could not start sign-in. Try again." />
        )}

        <Button
          type="primary"
          size="large"
          block
          loading={phase === "waiting"}
          onClick={begin}
        >
          {phase === "waiting" ? "Waiting for Telegram…" : "Continue with Telegram"}
        </Button>

        {phase === "waiting" && deepLink && (
          <Typography.Text type="secondary">
            Telegram should have opened. If it did not,{" "}
            <Typography.Link href={deepLink} target="_blank" rel="noopener noreferrer">
              open the bot manually
            </Typography.Link>{" "}
            and tap Start.
          </Typography.Text>
        )}
      </Space>
    </Card>
  )
}
```

- [ ] **Step 3: Verify the page renders and the deep link is correct**

```bash
pnpm dev
```

Open `http://localhost:3000/login`, click the button, and confirm a new tab opens to `https://t.me/<your bot>?start=<32 chars>`. It will not complete sign-in until Task 10 registers the webhook.

- [ ] **Step 4: Verify the client helper name**

If `authClient.$fetch` is not a function, list what the client exposes:

```bash
node -e "const {createAuthClient}=require('better-auth/react');console.log(Object.keys(createAuthClient({baseURL:'http://x'})))"
```

Use the fetch helper that appears there (Better Auth exposes the underlying `@better-fetch` instance) and adjust both call sites in `telegram-login.tsx`.

- [ ] **Step 5: Commit**

```bash
git add app/login
git commit -m "feat: add Telegram deep-link login page"
```

---

### Task 9: Protected drive route and sign out

**Files:**
- Create: `app/drive/page.tsx`
- Create: `app/drive/sign-out-button.tsx`
- Create: `lib/auth/session.ts`
- Modify: `app/page.tsx`

**Interfaces:**
- Consumes: `auth` from `lib/auth`.
- Produces: `lib/auth/session.ts` → `export async function requireSession(): Promise<Session>` (redirects to `/login` when absent).

- [ ] **Step 1: Write `lib/auth/session.ts`**

Every protected route funnels through here, so the redirect rule lives in one place.

```ts
import { headers } from "next/headers"
import { redirect } from "next/navigation"
import { auth, type Session } from "@/lib/auth"

export async function requireSession(): Promise<Session> {
  const session = await auth.api.getSession({ headers: await headers() })
  if (!session) redirect("/login")
  return session
}
```

- [ ] **Step 2: Write `app/drive/sign-out-button.tsx`**

```tsx
"use client"

import { useRouter } from "next/navigation"
import { Button } from "antd"
import { authClient } from "@/lib/auth/client"

export function SignOutButton() {
  const router = useRouter()

  return (
    <Button
      onClick={async () => {
        await authClient.signOut()
        router.replace("/login")
      }}
    >
      Sign out
    </Button>
  )
}
```

- [ ] **Step 3: Write `app/drive/page.tsx`**

A deliberate placeholder: the file browser arrives with the upload plan.

```tsx
import { Card, Space, Typography } from "antd"
import { requireSession } from "@/lib/auth/session"
import { SignOutButton } from "./sign-out-button"

export default async function DrivePage() {
  const { user } = await requireSession()

  return (
    <main className="flex flex-1 flex-col gap-6 p-6">
      <Space align="center" style={{ justifyContent: "space-between", width: "100%" }}>
        <Typography.Title level={3} style={{ margin: 0 }}>
          {user.name}&rsquo;s drive
        </Typography.Title>
        <SignOutButton />
      </Space>

      <Card>
        <Typography.Text type="secondary">
          No files yet. Uploading arrives in the next slice.
        </Typography.Text>
      </Card>
    </main>
  )
}
```

- [ ] **Step 4: Replace the create-next-app landing page**

Replace the entire contents of `app/page.tsx`:

```tsx
import { redirect } from "next/navigation"
import { headers } from "next/headers"
import { auth } from "@/lib/auth"

export default async function Home() {
  const session = await auth.api.getSession({ headers: await headers() })
  redirect(session ? "/drive" : "/login")
}
```

- [ ] **Step 5: Verify protection works**

```bash
pnpm dev
```

Visit `http://localhost:3000/drive` in a private window. Expected: redirect to `/login`. Visit `/`: expected redirect to `/login` too.

- [ ] **Step 6: Commit**

```bash
git add app/drive app/page.tsx lib/auth/session.ts
git commit -m "feat: add protected drive route, sign out, and root redirect"
```

---

### Task 10: Bot registration, storage channel seeding, and end-to-end verification

The only task that needs real Telegram credentials. Everything before this is verifiable offline.

**Files:**
- Create: `scripts/setup-telegram.ts`
- Create: `.env.example`
- Modify: `package.json` (add `telegram:setup`)
- Modify: `README.md`

**Interfaces:**
- Consumes: `setWebhook`, `callTelegram` (Task 2); `db`, `storageChannel` (Task 1).
- Produces: a `pnpm telegram:setup <public-url>` command.

- [ ] **Step 1: Write `.env.example`**

```env
DATABASE_URL="postgresql://user:password@host/db?sslmode=require"

BETTER_AUTH_URL="http://localhost:3000"
# openssl rand -base64 32
BETTER_AUTH_SECRET=""

# From @BotFather
TELEGRAM_BOT_TOKEN=""
# Bot username without the leading @
TELEGRAM_BOT_USERNAME=""
# openssl rand -hex 32 — must match what setWebhook registered
TELEGRAM_WEBHOOK_SECRET=""
# Private channel id (negative, e.g. -1001234567890) the bot is admin of
TELEGRAM_STORAGE_CHAT_ID=""
```

- [ ] **Step 2: Write `scripts/setup-telegram.ts`**

```ts
import { config } from "dotenv"
config({ path: ".env.local" })

import { callTelegram, setWebhook } from "@/lib/telegram/client"
import { db } from "@/lib/db"
import { storageChannel } from "@/lib/db/schema"
import { env } from "@/lib/env"

async function main() {
  const publicUrl = process.argv[2]
  if (!publicUrl) {
    throw new Error("Usage: pnpm telegram:setup https://your-tunnel-or-domain")
  }

  const me = await callTelegram<{ username: string }>("getMe")
  if (me.username !== env.TELEGRAM_BOT_USERNAME) {
    throw new Error(
      `TELEGRAM_BOT_USERNAME is "${env.TELEGRAM_BOT_USERNAME}" but the token belongs to "${me.username}"`,
    )
  }

  const webhookUrl = new URL("/api/telegram/webhook", publicUrl).toString()
  await setWebhook(webhookUrl, env.TELEGRAM_WEBHOOK_SECRET)
  console.log(`Webhook registered: ${webhookUrl}`)

  const chatId = process.env.TELEGRAM_STORAGE_CHAT_ID
  if (chatId) {
    const chat = await callTelegram<{ title?: string }>("getChat", { chat_id: chatId })
    await db
      .insert(storageChannel)
      .values({ chatId, title: chat.title ?? null })
      .onConflictDoNothing({ target: storageChannel.chatId })
    console.log(`Storage channel seeded: ${chat.title ?? chatId}`)
  } else {
    console.log("TELEGRAM_STORAGE_CHAT_ID not set — skipping storage channel seeding")
  }
}

main().catch((error) => {
  console.error(error)
  process.exit(1)
})
```

- [ ] **Step 3: Add the script to `package.json`**

```json
"telegram:setup": "node --experimental-strip-types --conditions=dev-source scripts/setup-telegram.ts"
```

If the `@/` alias does not resolve under bare `node`, run it through vitest's resolver instead:
`"telegram:setup": "vitest run --testNamePattern=__never__ && node --experimental-strip-types scripts/setup-telegram.ts"` is *not* a fix — instead change the three `@/lib/...` imports in the script to relative paths (`../lib/...`), which needs no resolver at all. Prefer relative imports here.

- [ ] **Step 4: Create the bot and fill `.env.local`**

Manual, one time:
1. Message [@BotFather](https://t.me/botfather), send `/newbot`, and copy the token into `TELEGRAM_BOT_TOKEN`.
2. Put the bot's username (no `@`) in `TELEGRAM_BOT_USERNAME`.
3. `openssl rand -base64 32` → `BETTER_AUTH_SECRET`.
4. `openssl rand -hex 32` → `TELEGRAM_WEBHOOK_SECRET`.
5. Create a **private channel**, add the bot as an admin with "Post messages", and put the channel id in `TELEGRAM_STORAGE_CHAT_ID`. To find the id, post any message in the channel, forward it to [@userinfobot](https://t.me/userinfobot), or read it from `getUpdates`.

- [ ] **Step 5: Expose localhost and register the webhook**

Telegram only delivers webhooks to a public HTTPS URL.

```bash
# in one terminal
pnpm dev
# in another — any HTTPS tunnel works
npx untun@latest tunnel http://localhost:3000
# then, with the tunnel URL
pnpm telegram:setup https://<your-tunnel-host>
```

Expected: `Webhook registered: https://<host>/api/telegram/webhook` and `Storage channel seeded: …`.

- [ ] **Step 6: Walk the end-to-end login**

1. Open the tunnel URL — expect a redirect to `/login`.
2. Click **Continue with Telegram**. A Telegram tab opens on your bot.
3. Tap **Start**. The bot replies "You are signed in to v-drive."
4. The browser tab lands on `/drive` showing your Telegram first name.
5. Click **Sign out** — expect a redirect back to `/login`.
6. Visit `/drive` again — expect a redirect to `/login`.

- [ ] **Step 7: Verify the security control by hand**

With the dev server running:

```bash
curl -i -X POST http://localhost:3000/api/telegram/webhook \
  -H 'content-type: application/json' \
  -d '{"message":{"chat":{"id":1},"from":{"id":999},"text":"/start aaaaaaaaaaaaaaaaaaaaaa"}}'
```

Expected: `HTTP/1.1 401`. A 200 here means the secret check is broken — stop and fix it before continuing.

- [ ] **Step 8: Document setup in `README.md`**

Replace the create-next-app boilerplate with a "Getting started" section covering: `pnpm install`, copying `.env.example` to `.env.local`, `pnpm db:migrate`, the BotFather steps from Step 4, the tunnel plus `pnpm telegram:setup` from Step 5, and `pnpm dev`. Add a "Why chunks are 4 MiB" note pointing at the spec, so the next person does not "optimise" it upward and break `getFile`.

- [ ] **Step 9: Run the full suite and build**

```bash
pnpm test
pnpm lint
pnpm build
```

Expected: all tests pass, no lint errors, build succeeds.

- [ ] **Step 10: Commit**

```bash
git add scripts .env.example package.json README.md
git commit -m "feat: add Telegram setup script, env template, and setup docs"
```

---

## Self-Review

**Spec coverage.** Every authentication requirement in the spec maps to a task: the nonce mint and 5-minute TTL (Task 5), the mandatory webhook secret check (Tasks 3, 7, and hand-verified in 10 Step 7), single-use nonce consumption (Task 6), `status` returning only `pending`/`ok`/`expired` and never the Telegram id (Task 6), rate limits on both endpoints (Task 5), `nextCookies()` (Task 4), and find-or-create by `telegramId` (Task 6). Foundation coverage: `node` with its live-sibling unique index and reserved `encryption` column, plus `storage_channel` seeded with one row (Tasks 1 and 10).

**Deliberately deferred**, each to the plan that needs it: `chunk`, `upload_session`, and `share_link` tables; the 4 MiB chunk pipeline; the chunk-proxy download and client reassembly; share tokens and `resolveAccess`. The chunk-size and rate-limit constraints are nonetheless recorded in Global Constraints so the next plan inherits them rather than rediscovering them.

**Placeholder scan.** No TBDs. Every code step carries runnable code; every verification step carries the command and its expected output. The two "if this API differs" notes (Task 6 Step 4, Task 8 Step 4) name the exact file or command to check and instruct fixing the implementation rather than the test.

**Type consistency.** `LOGIN_IDENTIFIER_PREFIX` and `LoginState` are defined in Task 5 and used unchanged in Task 6. `telegramBind`'s body — `{ nonce, telegramId, username?, firstName? }` — matches the webhook's call site in Task 7 exactly, including `telegramId` being a **string** (`String(from.id)`) while Telegram sends a number. `isValidWebhookSecret`, `parseStartPayload`, and `extractFrom` keep the signatures declared in Task 3. `requireSession` returns the `Session` type exported by Task 4.

**Known risk carried into execution.** Better Auth 1.7.3's `internalAdapter.createOAuthUser` return shape was read from type declarations, not exercised. Task 6 Step 4 says what to do if it differs. This is the single most likely point of friction in the plan.
