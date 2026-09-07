# Upload & Metadata Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Upload a file of any practical size from the browser into a Telegram
private channel as 4 MiB chunks, with every byte of metadata — name, size,
MIME type, SHA-256, and the durable `(chatId, messageId)` pointer for each
chunk — recorded in Postgres, and show that metadata back in the drive UI.

**Architecture:** Three route handlers form the upload protocol
(`init` → `chunk` × N → `complete`). The browser slices the `File`, hashes it
incrementally while slicing, and posts one chunk at a time; each `chunk` call
picks an active storage channel and issues exactly one `sendDocument`. The node
stays `pending` and therefore invisible until `complete` verifies every index is
present. Interrupted uploads resume because received indices are derived from
the `chunk` rows rather than tracked separately.

**Tech Stack:** Next.js 16 route handlers (nodejs runtime) · Drizzle +
Neon HTTP · Telegram Bot API `sendDocument` (multipart) · `@noble/hashes`
for streaming SHA-256 in the browser · antd 6 `Upload` / `Table` · vitest

**Spec:** `docs/superpowers/specs/2026-09-07-telegram-drive-design.md`
(sections "Data model" and "Upload")

## Global Constraints

Copied verbatim from the spec. Every task's requirements implicitly include
this section.

- **Telegram never holds truth.** Names, hierarchy, ownership, and sharing are
  answered only from Postgres. Never read the tree back from Telegram — the Bot
  API cannot read channel history.
- **Chunk size is exactly 4 MiB (4194304 bytes).** Under Vercel's ~4.5 MB
  request cap and well under the 20 MB `getFile` download ceiling, so one
  constant serves both directions.
- Telegram limits: upload ≤ 50 MB per file, `getFile` download ≤ 20 MB,
  ~1 message/sec per chat, ~30/sec per bot. HTTP 429 carries `retry_after`.
- **Concurrency is 1 in-flight chunk per destination chat.** Honor
  `retry_after` with exponential backoff; never retry blindly.
- `fileId` is a **cache only** — rebuildable via `copyMessage`. The durable
  pointer is `(chatId, messageId)`. `fileUniqueId` is stable.
- **Never expose `api.telegram.org/file/bot<TOKEN>/…` to a browser** and never
  interpolate a Telegram URL into an error message — both leak the bot token.
- A file is `pending` until every chunk is stored, and `pending` files are
  never listable.
- antd ships no `"use client"` directives — every file using antd needs
  `"use client"`. antd 6 renamed props: `Space direction`→`orientation`,
  `Alert message`→`title`, `Space split`→`separator`; `Button size` is
  `large|medium|small`.
- Use generated route types (`PageProps<"/drive">`, `LayoutProps<"/">`), never
  hand-written params types.
- Package manager is **pnpm**. TDD: failing test first, then implementation.
  Commit at the end of every task.
- Run `antd info <C>` → `antd demo <C> <name>` before writing antd markup, and
  `antd lint ./app` on anything you touched.

## Prerequisite (human, blocking for Task 10 only)

`TELEGRAM_STORAGE_CHAT_ID` is currently `-4428198117`, which Telegram reports
as "chat not found" — it is a basic-group id, not the `-100…` private-channel
id the spec requires. Tasks 1–9 are fully unit-testable without it. **Task 10
cannot start until a real channel exists.** Steps for the human:

1. Telegram → New Channel → Private.
2. Channel → Administrators → add `@v1DriveBot` with **Post Messages**.
3. Get the id: post any message in the channel, forward it to `@JsonDumpBot`,
   and read `forward_from_chat.id` (it looks like `-1001234567890`).
4. Put it in `.env.local` as `TELEGRAM_STORAGE_CHAT_ID`.
5. `pnpm telegram:setup https://<ngrok-host>` — it calls `getChat` and seeds
   the `storage_channel` row.

## File Structure

**Created:**

| File | Responsibility |
|---|---|
| `lib/upload/rules.ts` | Chunk-size constants, chunk math, node-name validation. Pure; no I/O. |
| `lib/upload/contracts.ts` | Zod request/response schemas shared by routes and the browser client. |
| `lib/upload/channel.ts` | Round-robin pick of an active storage channel. |
| `lib/upload/browser-uploader.ts` | Browser-side: slice, hash, post, resume, back off. |
| `lib/telegram/chunk-caption.ts` | Builds the offline-recovery caption stamped on each chunk. |
| `lib/drive/list.ts` | `listChildren` — the only query the drive UI reads. |
| `lib/format.ts` | `formatBytes` for the UI. |
| `app/api/upload/init/route.ts` | Create-or-resume node + session. |
| `app/api/upload/chunk/route.ts` | One chunk in, one `sendDocument` out. |
| `app/api/upload/complete/route.ts` | Verify completeness, flip node to `ready`. |
| `app/drive/upload-panel.tsx` | antd `Upload` wired to the browser uploader. |
| `app/drive/file-table.tsx` | antd `Table` rendering the stored metadata. |

**Modified:**

| File | Change |
|---|---|
| `lib/db/schema/drive.ts` | Add `chunk` and `uploadSession` tables. |
| `lib/telegram/client.ts` | Extract `telegramUrl`/`unwrapEnvelope`; add `sendDocument` (multipart). |
| `lib/auth/session.ts` | Add `getApiSession(request)` — 401-style counterpart to `requireSession`. |
| `app/drive/page.tsx` | Load children, pass to the shell. |
| `app/drive/drive-shell.tsx` | Compose upload panel + file table. |
| `package.json` | Add `@noble/hashes`. |

---

### Task 1: `chunk` and `upload_session` tables

**Files:**
- Modify: `lib/db/schema/drive.ts`
- Test: `lib/db/schema/drive.test.ts`
- Generated: `drizzle/0002_*.sql`

**Interfaces:**
- Consumes: `node`, `storageChannel` from `lib/db/schema/drive.ts`.
- Produces: `chunk` and `uploadSession` Drizzle tables, re-exported by
  `lib/db/schema/index.ts` (already `export * from "./drive"`, no edit needed).

- [ ] **Step 1: Write the failing tests**

Append to `lib/db/schema/drive.test.ts`, and extend the existing import to
`import { chunk, node, storageChannel, uploadSession } from "./drive"`:

```ts
describe("chunk table", () => {
  const config = getTableConfig(chunk)

  it("stores the durable pointer plus the rebuildable file_id cache", () => {
    const names = config.columns.map((c) => c.name).sort()
    expect(names).toEqual(
      [
        "chat_id",
        "chunk_index",
        "created_at",
        "file_id",
        "file_unique_id",
        "id",
        "message_id",
        "node_id",
        "sha256",
        "size_bytes",
      ].sort(),
    )
  })

  it("requires chat_id and message_id, because that pair is the only durable pointer", () => {
    const chatId = config.columns.find((c) => c.name === "chat_id")
    const messageId = config.columns.find((c) => c.name === "message_id")
    expect(chatId?.notNull).toBe(true)
    expect(messageId?.notNull).toBe(true)
  })

  it("leaves file_id nullable, since it is a cache Telegram may invalidate", () => {
    expect(config.columns.find((c) => c.name === "file_id")?.notNull).toBe(false)
  })

  it("forbids two rows for the same chunk of the same node", () => {
    const unique = config.indexes.find((i) => i.config.name === "chunk_node_index")
    expect(unique?.config.unique).toBe(true)
    expect(unique?.config.columns.map((c) => (c as { name: string }).name)).toEqual([
      "node_id",
      "chunk_index",
    ])
  })
})

describe("upload_session table", () => {
  const config = getTableConfig(uploadSession)

  it("tracks only what resume needs, since received indices come from chunk rows", () => {
    const names = config.columns.map((c) => c.name).sort()
    expect(names).toEqual(
      [
        "chunk_size",
        "created_at",
        "expires_at",
        "id",
        "node_id",
        "owner_id",
        "status",
        "total_chunks",
      ].sort(),
    )
  })

  it("starts active", () => {
    const status = config.columns.find((c) => c.name === "status")
    expect(status?.default).toBe("active")
  })
})
```

- [ ] **Step 2: Run the tests and confirm they fail**

Run: `pnpm vitest run lib/db/schema/drive.test.ts`
Expected: FAIL — `chunk` / `uploadSession` are not exported from `./drive`.

- [ ] **Step 3: Add the tables**

Append to `lib/db/schema/drive.ts`, and add `integer` to the existing
`drizzle-orm/pg-core` import list:

```ts
/**
 * One Telegram message per chunk. `chatId` + `messageId` is the *durable*
 * pointer: `fileId` expires from Telegram's cache and is rebuilt with
 * `copyMessage`, so it is nullable and must never be the only way back to the
 * bytes. `sha256` is per-chunk so a download can verify each piece
 * independently rather than only the whole file.
 *
 * The column is `chunk_index` rather than `index` so no reader has to wonder
 * whether a bare `index` means the ordinal or a database index.
 */
export const chunk = pgTable(
  "chunk",
  {
    id: uuid("id").primaryKey().defaultRandom(),
    nodeId: uuid("node_id")
      .notNull()
      .references(() => node.id, { onDelete: "cascade" }),
    index: integer("chunk_index").notNull(),
    sizeBytes: integer("size_bytes").notNull(),
    chatId: text("chat_id").notNull(),
    messageId: bigint("message_id", { mode: "number" }).notNull(),
    fileUniqueId: text("file_unique_id").notNull(),
    // Cache only — rebuildable via copyMessage, which returns a fresh file_id.
    fileId: text("file_id"),
    sha256: text("sha256").notNull(),
    createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
  },
  (t) => [uniqueIndex("chunk_node_index").on(t.nodeId, t.index)],
)

/**
 * An in-flight upload. Deliberately does *not* record which indices arrived —
 * that is a `select chunk_index from chunk where node_id = ...`, so there is no
 * second source of truth to fall out of sync.
 */
export const uploadSession = pgTable("upload_session", {
  id: uuid("id").primaryKey().defaultRandom(),
  nodeId: uuid("node_id")
    .notNull()
    .references(() => node.id, { onDelete: "cascade" }),
  // Denormalised from node so the chunk endpoint can authorise with one read.
  ownerId: text("owner_id").notNull(),
  chunkSize: integer("chunk_size").notNull(),
  totalChunks: integer("total_chunks").notNull(),
  status: text("status", { enum: ["active", "completed", "aborted"] })
    .notNull()
    .default("active"),
  expiresAt: timestamp("expires_at", { withTimezone: true }).notNull(),
  createdAt: timestamp("created_at", { withTimezone: true }).notNull().defaultNow(),
})
```

- [ ] **Step 4: Run the tests and confirm they pass**

Run: `pnpm vitest run lib/db/schema/drive.test.ts`
Expected: PASS.

- [ ] **Step 5: Generate and apply the migration**

```bash
pnpm db:generate
pnpm db:migrate
```

Read the generated `drizzle/0002_*.sql` before applying. It must contain
`create table "chunk"`, `create table "upload_session"`, the two `node_id`
foreign keys with `on delete cascade`, and
`create unique index "chunk_node_index"`. It must **not** drop or alter `node`
or `storage_channel`.

- [ ] **Step 6: Commit**

```bash
git add lib/db/schema/drive.ts lib/db/schema/drive.test.ts drizzle
git commit -m "Add chunk and upload_session tables"
```

---

### Task 2: Chunk math, name rules, and request contracts

**Files:**
- Create: `lib/upload/rules.ts`, `lib/upload/rules.test.ts`
- Create: `lib/upload/contracts.ts`
- Test: `lib/upload/rules.test.ts`

**Interfaces:**
- Consumes: nothing.
- Produces:
  - `CHUNK_SIZE: 4194304`, `MAX_TOTAL_CHUNKS: 1024`, `MAX_FILE_SIZE: number`,
    `UPLOAD_SESSION_TTL_MS: number`
  - `totalChunksFor(size: number): number`
  - `expectedChunkLength(size: number, index: number): number`
  - `nodeNameSchema` (a zod string schema)
  - `uploadInitSchema`, `uploadCompleteSchema`, and the types
    `UploadInitRequest`, `UploadInitResponse`, `UploadCompleteRequest`,
    `UploadChunkResponse`

- [ ] **Step 1: Write the failing test**

Create `lib/upload/rules.test.ts`:

```ts
import { describe, expect, it } from "vitest"
import {
  CHUNK_SIZE,
  MAX_FILE_SIZE,
  expectedChunkLength,
  nodeNameSchema,
  totalChunksFor,
} from "./rules"

describe("CHUNK_SIZE", () => {
  it("is exactly 4 MiB, the one size that fits Vercel's request cap and getFile's ceiling", () => {
    expect(CHUNK_SIZE).toBe(4194304)
  })
})

describe("totalChunksFor", () => {
  it("needs no chunks for an empty file", () => {
    expect(totalChunksFor(0)).toBe(0)
  })

  it("needs one chunk for anything up to the chunk size", () => {
    expect(totalChunksFor(1)).toBe(1)
    expect(totalChunksFor(CHUNK_SIZE)).toBe(1)
  })

  it("needs two chunks one byte past the boundary", () => {
    expect(totalChunksFor(CHUNK_SIZE + 1)).toBe(2)
  })

  it("refuses a file past the ceiling instead of minting an unusable session", () => {
    expect(() => totalChunksFor(MAX_FILE_SIZE + 1)).toThrow(/too large/i)
  })
})

describe("expectedChunkLength", () => {
  it("is a full chunk for every index but the last", () => {
    expect(expectedChunkLength(CHUNK_SIZE * 2 + 10, 0)).toBe(CHUNK_SIZE)
    expect(expectedChunkLength(CHUNK_SIZE * 2 + 10, 1)).toBe(CHUNK_SIZE)
  })

  it("is the remainder for the last index", () => {
    expect(expectedChunkLength(CHUNK_SIZE * 2 + 10, 2)).toBe(10)
  })

  it("is a full chunk when the size divides evenly", () => {
    expect(expectedChunkLength(CHUNK_SIZE * 2, 1)).toBe(CHUNK_SIZE)
  })

  it("rejects an index past the end", () => {
    expect(() => expectedChunkLength(10, 1)).toThrow(/out of range/i)
    expect(() => expectedChunkLength(10, -1)).toThrow(/out of range/i)
  })
})

describe("nodeNameSchema", () => {
  it("accepts an ordinary filename", () => {
    expect(nodeNameSchema.parse("Quarterly Report.pdf")).toBe("Quarterly Report.pdf")
  })

  it("trims surrounding whitespace", () => {
    expect(nodeNameSchema.parse("  report.pdf  ")).toBe("report.pdf")
  })

  it.each(["../../etc/passwd", "a/b.txt", "a\\b.txt", "bad\x00name", ".", "..", "", "   "])(
    "rejects %j, which could escape the node's parent or break the unique index",
    (name) => {
      expect(nodeNameSchema.safeParse(name).success).toBe(false)
    },
  )

  it("rejects a name longer than 255 characters", () => {
    expect(nodeNameSchema.safeParse("x".repeat(256)).success).toBe(false)
  })
})
```

- [ ] **Step 2: Run it and confirm it fails**

Run: `pnpm vitest run lib/upload/rules.test.ts`
Expected: FAIL — `Failed to resolve import "./rules"`.

- [ ] **Step 3: Write `lib/upload/rules.ts`**

```ts
import { z } from "zod"

/**
 * 4 MiB. This single number has to satisfy three ceilings at once: Vercel's
 * ~4.5 MB request body cap on the way in, Telegram's 20 MB `getFile` limit on
 * the way out, and Telegram's 50 MB `sendDocument` limit. Changing it changes
 * the meaning of every existing `chunk` row, so it is not configurable.
 */
export const CHUNK_SIZE = 4 * 1024 * 1024

/**
 * A ceiling on chunk count, not on ambition. One message per second per
 * destination chat is Telegram's guidance, so 1024 chunks is already a
 * ~17-minute upload; beyond that the honest answer is more storage channels,
 * not a bigger session. Raising it is a one-line change once `storage_channel`
 * has more rows.
 */
export const MAX_TOTAL_CHUNKS = 1024
export const MAX_FILE_SIZE = CHUNK_SIZE * MAX_TOTAL_CHUNKS

/** Long enough to survive an overnight pause; short enough to be swept. */
export const UPLOAD_SESSION_TTL_MS = 24 * 60 * 60 * 1000

export function totalChunksFor(size: number): number {
  if (!Number.isInteger(size) || size < 0) {
    throw new RangeError(`size must be a non-negative integer, got ${size}`)
  }
  if (size > MAX_FILE_SIZE) {
    throw new RangeError(`file is too large: ${size} bytes exceeds ${MAX_FILE_SIZE}`)
  }
  // An empty file needs zero chunks, not one empty chunk — Telegram rejects a
  // zero-byte document, so `complete` finalises it with no chunks at all.
  return Math.ceil(size / CHUNK_SIZE)
}

export function expectedChunkLength(size: number, index: number): number {
  const total = totalChunksFor(size)
  if (!Number.isInteger(index) || index < 0 || index >= total) {
    throw new RangeError(`chunk index ${index} out of range for ${total} chunks`)
  }
  return Math.min(CHUNK_SIZE, size - index * CHUNK_SIZE)
}

// Path separators would let a name imply a hierarchy the node tree does not
// have; control characters and the dot names break the unique-sibling index in
// ways that are hard to see in a UI.
const FORBIDDEN_IN_NAME = /[/\\\x00-\x1f\x7f]/

export const nodeNameSchema = z
  .string()
  .trim()
  .min(1, "name is required")
  .max(255, "name may be at most 255 characters")
  .refine((name) => !FORBIDDEN_IN_NAME.test(name), {
    message: "name may not contain slashes or control characters",
  })
  .refine((name) => name !== "." && name !== "..", {
    message: "name may not be . or ..",
  })
```

- [ ] **Step 4: Run it and confirm it passes**

Run: `pnpm vitest run lib/upload/rules.test.ts`
Expected: PASS.

- [ ] **Step 5: Write `lib/upload/contracts.ts`**

No test of its own — it is declarations, exercised by the route tests in
Tasks 5–7.

```ts
import { z } from "zod"
import { MAX_FILE_SIZE, nodeNameSchema } from "./rules"

export const uploadInitSchema = z.object({
  name: nodeNameSchema,
  size: z.number().int().min(0).max(MAX_FILE_SIZE),
  mimeType: z.string().max(255).nullish(),
  parentId: z.uuid().nullish(),
})
export type UploadInitRequest = z.infer<typeof uploadInitSchema>

export type UploadInitResponse = {
  sessionId: string
  nodeId: string
  chunkSize: number
  totalChunks: number
  /** Indices already stored, so an interrupted upload skips them. */
  receivedIndices: number[]
}

export const uploadCompleteSchema = z.object({
  sessionId: z.uuid(),
  // Lowercase hex, 32 bytes. The client computes it while slicing.
  sha256: z.string().regex(/^[0-9a-f]{64}$/, "sha256 must be 64 lowercase hex characters"),
})
export type UploadCompleteRequest = z.infer<typeof uploadCompleteSchema>

export type UploadChunkResponse = {
  index: number
  sizeBytes: number
  /** True when the index was already present and no Telegram call was made. */
  deduplicated: boolean
}
```

- [ ] **Step 6: Typecheck and commit**

```bash
npx tsc --noEmit
git add lib/upload
git commit -m "Add upload chunk math, name rules, and request contracts"
```

---

### Task 3: `sendDocument` and the chunk caption

**Files:**
- Modify: `lib/telegram/client.ts`
- Create: `lib/telegram/chunk-caption.ts`, `lib/telegram/chunk-caption.test.ts`
- Test: `lib/telegram/client.test.ts`, `lib/telegram/chunk-caption.test.ts`

**Interfaces:**
- Consumes: `env` from `@/lib/env`.
- Produces:
  - `sendDocument(args: { chatId: string; filename: string; bytes: ArrayBuffer; caption?: string }): Promise<TelegramDocumentMessage>`
  - `type TelegramDocumentMessage = { message_id: number; document: { file_id: string; file_unique_id: string; file_size?: number } }`
  - `chunkCaption(meta: { nodeId: string; index: number; totalChunks: number; name: string; size: number }): string`
  - `CAPTION_MAX_LENGTH: 1024`

- [ ] **Step 1: Write the failing caption test**

Create `lib/telegram/chunk-caption.test.ts`:

```ts
import { describe, expect, it } from "vitest"
import { CAPTION_MAX_LENGTH, chunkCaption } from "./chunk-caption"

const base = {
  nodeId: "11111111-2222-3333-4444-555555555555",
  index: 3,
  totalChunks: 12,
  name: "report.pdf",
  size: 48_000_000,
}

describe("chunkCaption", () => {
  it("stamps enough identity to rebuild the file offline", () => {
    const parsed = JSON.parse(chunkCaption(base))
    expect(parsed).toEqual({
      v: 1,
      node: base.nodeId,
      i: 3,
      n: 12,
      size: 48_000_000,
      name: "report.pdf",
    })
  })

  it("drops the name rather than exceeding Telegram's caption limit", () => {
    const caption = chunkCaption({ ...base, name: "x".repeat(2000) })
    expect(caption.length).toBeLessThanOrEqual(CAPTION_MAX_LENGTH)
    const parsed = JSON.parse(caption)
    expect(parsed.name).toBeUndefined()
    // The pointer back to Postgres survives; only the convenience field goes.
    expect(parsed.node).toBe(base.nodeId)
  })
})
```

- [ ] **Step 2: Run it and confirm it fails**

Run: `pnpm vitest run lib/telegram/chunk-caption.test.ts`
Expected: FAIL — cannot resolve `./chunk-caption`.

- [ ] **Step 3: Write `lib/telegram/chunk-caption.ts`**

```ts
/** Telegram's caption ceiling. */
export const CAPTION_MAX_LENGTH = 1024

export type ChunkMeta = {
  nodeId: string
  index: number
  totalChunks: number
  name: string
  size: number
}

/**
 * A one-line JSON stamp on each chunk message.
 *
 * Nothing at runtime reads this — the spec's invariant is that Postgres holds
 * all truth, and the Bot API cannot read channel history anyway. It exists so a
 * human staring at the channel after losing the database can reconstruct which
 * bytes belong to which file, in what order.
 */
export function chunkCaption(meta: ChunkMeta): string {
  const core = {
    v: 1,
    node: meta.nodeId,
    i: meta.index,
    n: meta.totalChunks,
    size: meta.size,
  }
  const full = JSON.stringify({ ...core, name: meta.name })
  // The name is the only unbounded field, so it is the only one worth dropping.
  return full.length <= CAPTION_MAX_LENGTH ? full : JSON.stringify(core)
}
```

- [ ] **Step 4: Run it and confirm it passes**

Run: `pnpm vitest run lib/telegram/chunk-caption.test.ts`
Expected: PASS.

- [ ] **Step 5: Write the failing `sendDocument` test**

Append to `lib/telegram/client.test.ts`, extending the existing import to
include `sendDocument`:

```ts
describe("sendDocument", () => {
  it("posts multipart form data and lets fetch set the boundary", async () => {
    const fetchSpy = mockFetchOnce({
      ok: true,
      result: { message_id: 91, document: { file_id: "F", file_unique_id: "U", file_size: 4 } },
    })

    const result = await sendDocument({
      chatId: "-1001234567890",
      filename: "abc.0.bin",
      bytes: new Uint8Array([1, 2, 3, 4]).buffer,
      caption: '{"v":1}',
    })

    expect(result.message_id).toBe(91)
    expect(result.document.file_unique_id).toBe("U")

    const init = fetchSpy.mock.calls[0][1]
    // A manually set content-type would omit the multipart boundary and
    // Telegram would reject the body.
    expect(init?.headers).toBeUndefined()

    const form = init?.body as FormData
    expect(form).toBeInstanceOf(FormData)
    expect(form.get("chat_id")).toBe("-1001234567890")
    expect(form.get("caption")).toBe('{"v":1}')
    // Opaque bytes: Telegram must not sniff a type and re-encode them.
    expect(form.get("disable_content_type_detection")).toBe("true")
    expect(form.get("disable_notification")).toBe("true")
    const document = form.get("document") as File
    expect(document.name).toBe("abc.0.bin")
    expect(document.size).toBe(4)
  })

  it("throws a TelegramError that carries retry_after and hides the token", async () => {
    mockFetchOnce(
      { ok: false, error_code: 429, description: "Too Many Requests", parameters: { retry_after: 7 } },
      429,
    )

    const error = (await sendDocument({
      chatId: "-1001234567890",
      filename: "abc.0.bin",
      bytes: new ArrayBuffer(4),
    }).catch((e) => e)) as TelegramError

    expect(error).toBeInstanceOf(TelegramError)
    expect(error.retryAfter).toBe(7)
    expect(error.message).not.toContain("TEST-TOKEN")
  })
})
```

- [ ] **Step 6: Run it and confirm it fails**

Run: `pnpm vitest run lib/telegram/client.test.ts`
Expected: FAIL — `sendDocument` is not exported.

- [ ] **Step 7: Refactor `client.ts` and add `sendDocument`**

Replace the body of `callTelegram` so URL construction and envelope unwrapping
are shared, then add `sendDocument`:

```ts
function telegramUrl(method: string): string {
  return `${API_ROOT}/bot${env.TELEGRAM_BOT_TOKEN}/${method}`
}

function unwrapEnvelope<T>(method: string, envelope: TelegramEnvelope<T>): T {
  if (!envelope.ok || envelope.result === undefined) {
    throw new TelegramError(method, envelope)
  }
  return envelope.result
}

export async function callTelegram<T>(method: string, payload?: unknown): Promise<T> {
  const response = await fetch(telegramUrl(method), {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload ?? {}),
    cache: "no-store",
  })
  return unwrapEnvelope(method, (await response.json()) as TelegramEnvelope<T>)
}

export type TelegramDocumentMessage = {
  message_id: number
  document: { file_id: string; file_unique_id: string; file_size?: number }
}

/**
 * Uploads one chunk as an opaque document. Multipart rather than JSON, which
 * is why this cannot go through `callTelegram`: `fetch` must be left to
 * generate the multipart boundary itself, so no content-type header is set
 * here.
 */
export async function sendDocument(args: {
  chatId: string
  filename: string
  bytes: ArrayBuffer
  caption?: string
}): Promise<TelegramDocumentMessage> {
  const form = new FormData()
  form.set("chat_id", args.chatId)
  // The storage channel is a database, not a feed — never ping the operator.
  form.set("disable_notification", "true")
  // Chunks are slices of arbitrary bytes. Letting Telegram detect a type
  // invites it to transcode them, which would corrupt the file.
  form.set("disable_content_type_detection", "true")
  if (args.caption) form.set("caption", args.caption)
  form.set("document", new Blob([args.bytes], { type: "application/octet-stream" }), args.filename)

  const response = await fetch(telegramUrl("sendDocument"), {
    method: "POST",
    body: form,
    cache: "no-store",
  })
  return unwrapEnvelope(
    "sendDocument",
    (await response.json()) as TelegramEnvelope<TelegramDocumentMessage>,
  )
}
```

- [ ] **Step 8: Run the full suite and typecheck**

```bash
pnpm test
npx tsc --noEmit
```
Expected: all green, including the pre-existing `callTelegram` tests — the
refactor must not change their behaviour.

- [ ] **Step 9: Commit**

```bash
git add lib/telegram
git commit -m "Add multipart sendDocument and the offline-recovery chunk caption"
```

---

### Task 4: Storage-channel picker

**Files:**
- Create: `lib/upload/channel.ts`, `lib/upload/channel.test.ts`
- Test: `lib/upload/channel.test.ts`

**Interfaces:**
- Consumes: `storageChannel` from `@/lib/db/schema`, `db` and `Db` from
  `@/lib/db`.
- Produces:
  - `pickStorageChannel(database?: Db): Promise<string>` — returns a `chatId`
  - `class NoStorageChannelError extends Error`

- [ ] **Step 1: Write the failing test**

Create `lib/upload/channel.test.ts`:

```ts
import { describe, expect, it, vi } from "vitest"
import type { Db } from "@/lib/db"
import { NoStorageChannelError, pickStorageChannel } from "./channel"

/**
 * A stub standing in for the Drizzle update builder. The real round-robin is
 * one SQL statement, so what is worth testing here is the contract around it:
 * the returned chat id, the fact that claiming also stamps the row, and the
 * failure when nothing is active. The SQL itself is checked for real in Step 5.
 */
function stubDb(returning: { chatId: string }[]) {
  const chain = {
    set: vi.fn(() => chain),
    where: vi.fn(() => chain),
    returning: vi.fn(async () => returning),
  }
  const select = vi.fn(() => ({
    from: () => ({ where: () => ({ orderBy: () => ({ limit: () => ({}) }) }) }),
  }))
  return { db: { update: vi.fn(() => chain), select } as unknown as Db, chain }
}

describe("pickStorageChannel", () => {
  it("returns the chat id of the channel it claimed", async () => {
    const { db } = stubDb([{ chatId: "-1001234567890" }])

    await expect(pickStorageChannel(db)).resolves.toBe("-1001234567890")
  })

  it("stamps last_used_at as part of claiming, so the claim and the bookkeeping cannot diverge", async () => {
    const { db, chain } = stubDb([{ chatId: "-1001234567890" }])

    await pickStorageChannel(db)

    expect(chain.set).toHaveBeenCalledWith(expect.objectContaining({ lastUsedAt: expect.any(Date) }))
  })

  it("fails loudly when no active channel exists instead of uploading nowhere", async () => {
    const { db } = stubDb([])

    await expect(pickStorageChannel(db)).rejects.toBeInstanceOf(NoStorageChannelError)
  })
})
```

- [ ] **Step 2: Run it and confirm it fails**

Run: `pnpm vitest run lib/upload/channel.test.ts`
Expected: FAIL — cannot resolve `./channel`.

- [ ] **Step 3: Write `lib/upload/channel.ts`**

```ts
import { eq, sql } from "drizzle-orm"
import { db, type Db } from "@/lib/db"
import { storageChannel } from "@/lib/db/schema"

export class NoStorageChannelError extends Error {
  constructor() {
    super(
      "No active storage channel. Add a private channel with the bot as admin and run `pnpm telegram:setup <url>`.",
    )
    this.name = "NoStorageChannelError"
  }
}

/**
 * Claims the least-recently-used active channel and stamps it in the same
 * statement, so the claim *is* the bookkeeping — two concurrent uploads cannot
 * both read "channel A is oldest" and then both write to it. Neon's HTTP
 * driver runs each statement in its own transaction, which is exactly the
 * scope this needs.
 *
 * Today there is one row and this is effectively a no-op. It exists now
 * because Telegram's per-chat rate limit is the upload bottleneck, so raising
 * throughput has to be an insert rather than a migration.
 */
export async function pickStorageChannel(database: Db = db): Promise<string> {
  const oldestActive = database
    .select({ id: storageChannel.id })
    .from(storageChannel)
    .where(eq(storageChannel.isActive, true))
    // Postgres sorts NULLs last on ASC, which would send a never-used channel
    // to the back of the queue — the opposite of what round-robin wants.
    .orderBy(sql`${storageChannel.lastUsedAt} asc nulls first`)
    .limit(1)

  const claimed = await database
    .update(storageChannel)
    .set({ lastUsedAt: new Date() })
    .where(eq(storageChannel.id, sql`(${oldestActive})`))
    .returning({ chatId: storageChannel.chatId })

  const chatId = claimed[0]?.chatId
  if (!chatId) throw new NoStorageChannelError()
  return chatId
}
```

- [ ] **Step 4: Run it and confirm it passes**

Run: `pnpm vitest run lib/upload/channel.test.ts`
Expected: PASS.

- [ ] **Step 5: Verify the real SQL against Neon**

The stub cannot prove the generated SQL is valid, so check it once for real.
Write `scratch-channel.mjs` in the repo root:

```js
import { config } from "dotenv"
config({ path: ".env.local" })
const { pickStorageChannel } = await import("./lib/upload/channel.ts")
console.log(await pickStorageChannel().catch((e) => e.message))
```

Run: `node --experimental-strip-types scratch-channel.mjs`

Expected: either a `-100…` chat id, or the `NoStorageChannelError` message if
the channel is not seeded yet. **A Postgres syntax error means the `sql`
fragment is wrong — fix it before moving on.** Delete `scratch-channel.mjs`
afterwards. (If the installed Node rejects `--experimental-strip-types`,
temporarily add a `pnpm vitest run` test that calls the real `pickStorageChannel`
instead, then remove it.)

- [ ] **Step 6: Commit**

```bash
git add lib/upload/channel.ts lib/upload/channel.test.ts
git commit -m "Add round-robin storage channel picker"
```

---

### Task 5: `POST /api/upload/init`

**Files:**
- Modify: `lib/auth/session.ts`
- Create: `app/api/upload/init/repository.ts`, `app/api/upload/init/route.ts`,
  `app/api/upload/init/route.test.ts`
- Test: `app/api/upload/init/route.test.ts`

**Interfaces:**
- Consumes: `uploadInitSchema`, `UploadInitResponse`, `CHUNK_SIZE`,
  `totalChunksFor`, `UPLOAD_SESSION_TTL_MS` (Task 2); `node`, `uploadSession`,
  `chunk` (Task 1).
- Produces:
  - `getApiSession(request: Request): Promise<Session | null>` in
    `lib/auth/session.ts`
  - repository functions `findLiveSibling`, `findParent`, `findActiveSession`,
    `listChunkIndices`, `createNodeAndSession`, `replaceSession`
  - `POST` handler answering `UploadInitResponse`

- [ ] **Step 1: Add `getApiSession`**

Append to `lib/auth/session.ts`:

```ts
/**
 * Route-handler counterpart to `requireSession`. A route handler must answer
 * 401 rather than redirect — a `fetch` caller cannot follow a redirect to a
 * login page in any useful way.
 */
export async function getApiSession(request: Request): Promise<Session | null> {
  return auth.api.getSession({ headers: request.headers })
}
```

- [ ] **Step 2: Write the failing route test**

Create `app/api/upload/init/route.test.ts`:

```ts
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { CHUNK_SIZE } from "@/lib/upload/rules"

const getApiSession = vi.fn()
const findLiveSibling = vi.fn()
const findParent = vi.fn()
const findActiveSession = vi.fn()
const listChunkIndices = vi.fn()
const createNodeAndSession = vi.fn()
const replaceSession = vi.fn()

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({
  findLiveSibling,
  findParent,
  findActiveSession,
  listChunkIndices,
  createNodeAndSession,
  replaceSession,
}))

const { POST } = await import("./route")

function initRequest(body: unknown) {
  return new Request("http://localhost:3000/api/upload/init", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  })
}

const validBody = {
  name: "report.pdf",
  size: CHUNK_SIZE * 2 + 10,
  mimeType: "application/pdf",
  parentId: null,
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  findLiveSibling.mockResolvedValue(null)
  findParent.mockResolvedValue(null)
  createNodeAndSession.mockImplementation(async (input) => ({
    nodeId: input.nodeId,
    sessionId: input.sessionId,
  }))
  listChunkIndices.mockResolvedValue([])
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/upload/init", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(401)
    expect(createNodeAndSession).not.toHaveBeenCalled()
  })

  it("creates a pending node and a session with the derived chunk count", async () => {
    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(200)
    const payload = await response.json()
    expect(payload.chunkSize).toBe(CHUNK_SIZE)
    expect(payload.totalChunks).toBe(3)
    expect(payload.receivedIndices).toEqual([])
    expect(createNodeAndSession).toHaveBeenCalledWith(
      expect.objectContaining({
        ownerId: "user-1",
        name: "report.pdf",
        size: CHUNK_SIZE * 2 + 10,
        totalChunks: 3,
      }),
    )
  })

  it("rejects a name that could escape its parent", async () => {
    const response = await POST(initRequest({ ...validBody, name: "../secrets" }))

    expect(response.status).toBe(400)
    expect(createNodeAndSession).not.toHaveBeenCalled()
  })

  it("refuses to overwrite a file that is already ready", async () => {
    findLiveSibling.mockResolvedValue({ id: "node-9", status: "ready", size: 1 })

    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(409)
    expect((await response.json()).error).toBe("name-taken")
  })

  it("resumes a pending upload and reports which indices already landed", async () => {
    findLiveSibling.mockResolvedValue({ id: "node-9", status: "pending", size: CHUNK_SIZE * 2 + 10 })
    findActiveSession.mockResolvedValue({ id: "session-9", totalChunks: 3 })
    listChunkIndices.mockResolvedValue([0, 2])

    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(200)
    const payload = await response.json()
    expect(payload.nodeId).toBe("node-9")
    expect(payload.sessionId).toBe("session-9")
    expect(payload.receivedIndices).toEqual([0, 2])
    expect(createNodeAndSession).not.toHaveBeenCalled()
  })

  it("mints a fresh session for a pending node whose session expired, keeping the chunks", async () => {
    findLiveSibling.mockResolvedValue({ id: "node-9", status: "pending", size: CHUNK_SIZE * 2 + 10 })
    findActiveSession.mockResolvedValue(null)
    listChunkIndices.mockResolvedValue([0])
    replaceSession.mockResolvedValue({ sessionId: "session-new" })

    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(200)
    const payload = await response.json()
    expect(payload.sessionId).toBe("session-new")
    expect(payload.receivedIndices).toEqual([0])
  })

  it("discards stale chunks when the retry is a different file under the same name", async () => {
    findLiveSibling.mockResolvedValue({ id: "node-9", status: "pending", size: 999 })
    findActiveSession.mockResolvedValue(null)
    replaceSession.mockResolvedValue({ sessionId: "session-new" })

    const response = await POST(initRequest(validBody))

    expect(response.status).toBe(200)
    expect(replaceSession).toHaveBeenCalledWith(
      expect.objectContaining({ nodeId: "node-9", discardChunks: true }),
    )
    expect((await response.json()).receivedIndices).toEqual([])
  })

  it("rejects a parent that is not a folder the caller owns", async () => {
    findParent.mockResolvedValue(null)

    const response = await POST(
      initRequest({ ...validBody, parentId: "11111111-2222-3333-4444-555555555555" }),
    )

    expect(response.status).toBe(404)
    expect((await response.json()).error).toBe("parent-not-found")
  })
})
```

- [ ] **Step 3: Run it and confirm it fails**

Run: `pnpm vitest run app/api/upload/init/route.test.ts`
Expected: FAIL — cannot resolve `./route` / `./repository`.

- [ ] **Step 4: Write `app/api/upload/init/repository.ts`**

Database calls live behind this module so the route test can mock them without
a live Postgres. Route logic is what the test is for; SQL correctness is proven
in Task 10.

```ts
import { and, asc, eq, isNull } from "drizzle-orm"
import { db } from "@/lib/db"
import { chunk, node, uploadSession } from "@/lib/db/schema"
import { UPLOAD_SESSION_TTL_MS } from "@/lib/upload/rules"

export type LiveSibling = { id: string; status: "pending" | "ready"; size: number }

function parentMatches(parentId: string | null) {
  return parentId === null ? isNull(node.parentId) : eq(node.parentId, parentId)
}

export async function findLiveSibling(
  ownerId: string,
  parentId: string | null,
  name: string,
): Promise<LiveSibling | null> {
  const rows = await db
    .select({ id: node.id, status: node.status, size: node.size })
    .from(node)
    .where(
      and(
        eq(node.ownerId, ownerId),
        parentMatches(parentId),
        eq(node.name, name),
        isNull(node.deletedAt),
      ),
    )
    .limit(1)
  return rows[0] ?? null
}

export async function findParent(ownerId: string, parentId: string): Promise<{ id: string } | null> {
  const rows = await db
    .select({ id: node.id })
    .from(node)
    .where(
      and(
        eq(node.id, parentId),
        eq(node.ownerId, ownerId),
        eq(node.kind, "folder"),
        isNull(node.deletedAt),
      ),
    )
    .limit(1)
  return rows[0] ?? null
}

export async function findActiveSession(
  nodeId: string,
): Promise<{ id: string; totalChunks: number } | null> {
  const rows = await db
    .select({
      id: uploadSession.id,
      totalChunks: uploadSession.totalChunks,
      expiresAt: uploadSession.expiresAt,
    })
    .from(uploadSession)
    .where(and(eq(uploadSession.nodeId, nodeId), eq(uploadSession.status, "active")))
    .limit(1)
  const row = rows[0]
  if (!row || row.expiresAt.getTime() <= Date.now()) return null
  return { id: row.id, totalChunks: row.totalChunks }
}

export async function listChunkIndices(nodeId: string): Promise<number[]> {
  const rows = await db
    .select({ index: chunk.index })
    .from(chunk)
    .where(eq(chunk.nodeId, nodeId))
    .orderBy(asc(chunk.index))
  return rows.map((r) => r.index)
}

export type CreateInput = {
  nodeId: string
  sessionId: string
  ownerId: string
  parentId: string | null
  name: string
  size: number
  mimeType: string | null
  chunkSize: number
  totalChunks: number
}

export async function createNodeAndSession(
  input: CreateInput,
): Promise<{ nodeId: string; sessionId: string }> {
  // Ids are generated up front so both inserts can go in one `batch`, which
  // Neon's HTTP driver runs as a single transaction. An interactive
  // transaction is not available over HTTP.
  await db.batch([
    db.insert(node).values({
      id: input.nodeId,
      ownerId: input.ownerId,
      parentId: input.parentId,
      kind: "file",
      name: input.name,
      mimeType: input.mimeType,
      size: input.size,
      status: "pending",
    }),
    db.insert(uploadSession).values({
      id: input.sessionId,
      nodeId: input.nodeId,
      ownerId: input.ownerId,
      chunkSize: input.chunkSize,
      totalChunks: input.totalChunks,
      expiresAt: new Date(Date.now() + UPLOAD_SESSION_TTL_MS),
    }),
  ])
  return { nodeId: input.nodeId, sessionId: input.sessionId }
}

export type ReplaceInput = {
  nodeId: string
  sessionId: string
  ownerId: string
  size: number
  mimeType: string | null
  chunkSize: number
  totalChunks: number
  /** True when the pending node described a different file and its chunks are junk. */
  discardChunks: boolean
}

export async function replaceSession(input: ReplaceInput): Promise<{ sessionId: string }> {
  const statements = [
    db
      .update(uploadSession)
      .set({ status: "aborted" })
      .where(and(eq(uploadSession.nodeId, input.nodeId), eq(uploadSession.status, "active"))),
    db
      .update(node)
      .set({ size: input.size, mimeType: input.mimeType, updatedAt: new Date() })
      .where(eq(node.id, input.nodeId)),
    db.insert(uploadSession).values({
      id: input.sessionId,
      nodeId: input.nodeId,
      ownerId: input.ownerId,
      chunkSize: input.chunkSize,
      totalChunks: input.totalChunks,
      expiresAt: new Date(Date.now() + UPLOAD_SESSION_TTL_MS),
    }),
  ]
  if (input.discardChunks) {
    statements.unshift(db.delete(chunk).where(eq(chunk.nodeId, input.nodeId)))
  }
  // `db.batch` is typed as a non-empty tuple; the array is never empty here.
  await db.batch(statements as [(typeof statements)[number], ...typeof statements])
  return { sessionId: input.sessionId }
}
```

- [ ] **Step 5: Write `app/api/upload/init/route.ts`**

```ts
import { getApiSession } from "@/lib/auth/session"
import { uploadInitSchema, type UploadInitResponse } from "@/lib/upload/contracts"
import { CHUNK_SIZE, totalChunksFor } from "@/lib/upload/rules"
import {
  createNodeAndSession,
  findActiveSession,
  findLiveSibling,
  findParent,
  listChunkIndices,
  replaceSession,
} from "./repository"

export const runtime = "nodejs"

/**
 * Creates — or resumes — an upload. Resume is not a nicety here: the unique
 * index on (ownerId, parentId, name) where deletedAt is null means a leftover
 * `pending` node would otherwise block the same filename forever, so a retry
 * has to adopt it.
 */
export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })
  const ownerId = session.user.id

  let raw: unknown
  try {
    raw = await request.json()
  } catch {
    return Response.json({ error: "invalid-json" }, { status: 400 })
  }

  const parsed = uploadInitSchema.safeParse(raw)
  if (!parsed.success) {
    return Response.json({ error: "invalid-request", issues: parsed.error.issues }, { status: 400 })
  }

  const { name, size } = parsed.data
  const mimeType = parsed.data.mimeType ?? null
  const parentId = parsed.data.parentId ?? null
  const totalChunks = totalChunksFor(size)

  if (parentId !== null && !(await findParent(ownerId, parentId))) {
    return Response.json({ error: "parent-not-found" }, { status: 404 })
  }

  const sibling = await findLiveSibling(ownerId, parentId, name)

  if (sibling?.status === "ready") {
    return Response.json({ error: "name-taken" }, { status: 409 })
  }

  if (sibling) {
    // Same name, still pending: adopt it. Chunks already stored stay valid
    // only if the retry describes the same file.
    const sameFile = sibling.size === size
    const active = sameFile ? await findActiveSession(sibling.id) : null

    if (active) {
      return Response.json({
        sessionId: active.id,
        nodeId: sibling.id,
        chunkSize: CHUNK_SIZE,
        totalChunks: active.totalChunks,
        receivedIndices: await listChunkIndices(sibling.id),
      } satisfies UploadInitResponse)
    }

    const { sessionId } = await replaceSession({
      nodeId: sibling.id,
      sessionId: crypto.randomUUID(),
      ownerId,
      size,
      mimeType,
      chunkSize: CHUNK_SIZE,
      totalChunks,
      discardChunks: !sameFile,
    })

    return Response.json({
      sessionId,
      nodeId: sibling.id,
      chunkSize: CHUNK_SIZE,
      totalChunks,
      receivedIndices: sameFile ? await listChunkIndices(sibling.id) : [],
    } satisfies UploadInitResponse)
  }

  const created = await createNodeAndSession({
    nodeId: crypto.randomUUID(),
    sessionId: crypto.randomUUID(),
    ownerId,
    parentId,
    name,
    size,
    mimeType,
    chunkSize: CHUNK_SIZE,
    totalChunks,
  })

  return Response.json({
    sessionId: created.sessionId,
    nodeId: created.nodeId,
    chunkSize: CHUNK_SIZE,
    totalChunks,
    receivedIndices: [],
  } satisfies UploadInitResponse)
}
```

- [ ] **Step 6: Run the test and confirm it passes**

Run: `pnpm vitest run app/api/upload/init/route.test.ts`
Expected: PASS (8 tests).

- [ ] **Step 7: Typecheck and commit**

```bash
npx tsc --noEmit
git add lib/auth/session.ts app/api/upload/init
git commit -m "Add upload init endpoint with resume support"
```

---

### Task 6: `POST /api/upload/chunk`

**Files:**
- Create: `app/api/upload/chunk/repository.ts`, `app/api/upload/chunk/route.ts`,
  `app/api/upload/chunk/route.test.ts`
- Test: `app/api/upload/chunk/route.test.ts`

**Interfaces:**
- Consumes: `getApiSession` (Task 5), `expectedChunkLength` and
  `UploadChunkResponse` (Task 2), `pickStorageChannel` (Task 4),
  `sendDocument` + `chunkCaption` + `TelegramError` (Task 3).
- Produces: repository functions `loadSessionContext`, `findChunk`,
  `insertChunk`; `POST` handler answering `UploadChunkResponse`.

- [ ] **Step 1: Write the failing test**

Create `app/api/upload/chunk/route.test.ts`:

```ts
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { CHUNK_SIZE } from "@/lib/upload/rules"
import { TelegramError } from "@/lib/telegram/client"

const getApiSession = vi.fn()
const loadSessionContext = vi.fn()
const findChunk = vi.fn()
const insertChunk = vi.fn()
const pickStorageChannel = vi.fn()
const sendDocument = vi.fn()

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({ loadSessionContext, findChunk, insertChunk }))
vi.mock("@/lib/upload/channel", () => ({ pickStorageChannel }))
vi.mock("@/lib/telegram/client", async () => {
  const actual = await vi.importActual<typeof import("@/lib/telegram/client")>("@/lib/telegram/client")
  return { ...actual, sendDocument }
})

const { POST } = await import("./route")

const SESSION_ID = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"

function chunkRequest(bytes: ArrayBuffer, params = `session=${SESSION_ID}&index=1`) {
  return new Request(`http://localhost:3000/api/upload/chunk?${params}`, {
    method: "POST",
    headers: { "content-type": "application/octet-stream" },
    body: bytes,
  })
}

const context = {
  sessionId: SESSION_ID,
  nodeId: "node-1",
  ownerId: "user-1",
  name: "report.pdf",
  size: CHUNK_SIZE * 2 + 10,
  totalChunks: 3,
  status: "active" as const,
  expiresAt: new Date(Date.now() + 60_000),
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  loadSessionContext.mockResolvedValue(context)
  findChunk.mockResolvedValue(null)
  pickStorageChannel.mockResolvedValue("-1001234567890")
  sendDocument.mockResolvedValue({
    message_id: 4242,
    document: { file_id: "F", file_unique_id: "U", file_size: CHUNK_SIZE },
  })
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/upload/chunk", () => {
  it("refuses an anonymous caller before touching Telegram", async () => {
    getApiSession.mockResolvedValue(null)

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(401)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("stores the chunk and records the durable (chatId, messageId) pointer", async () => {
    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(200)
    expect(await response.json()).toMatchObject({
      index: 1,
      sizeBytes: CHUNK_SIZE,
      deduplicated: false,
    })
    expect(insertChunk).toHaveBeenCalledWith(
      expect.objectContaining({
        nodeId: "node-1",
        index: 1,
        chatId: "-1001234567890",
        messageId: 4242,
        fileUniqueId: "U",
        fileId: "F",
        sizeBytes: CHUNK_SIZE,
      }),
    )
  })

  it("hides another user's session rather than admitting it exists", async () => {
    loadSessionContext.mockResolvedValue({ ...context, ownerId: "someone-else" })

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(404)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("rejects a chunk whose length is not what the index requires", async () => {
    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE - 1)))

    expect(response.status).toBe(400)
    expect((await response.json()).error).toBe("chunk-size-mismatch")
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("accepts the short final chunk", async () => {
    const response = await POST(chunkRequest(new ArrayBuffer(10), `session=${SESSION_ID}&index=2`))

    expect(response.status).toBe(200)
    expect(sendDocument).toHaveBeenCalled()
  })

  it("rejects an index past the end of the file", async () => {
    const response = await POST(chunkRequest(new ArrayBuffer(10), `session=${SESSION_ID}&index=3`))

    expect(response.status).toBe(400)
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("refuses an expired session", async () => {
    loadSessionContext.mockResolvedValue({ ...context, expiresAt: new Date(Date.now() - 1) })

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(409)
    expect((await response.json()).error).toBe("session-expired")
  })

  it("is idempotent: a re-sent chunk costs no Telegram call", async () => {
    findChunk.mockResolvedValue({ id: "chunk-1", sizeBytes: CHUNK_SIZE })

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(200)
    expect((await response.json()).deduplicated).toBe(true)
    expect(sendDocument).not.toHaveBeenCalled()
    expect(insertChunk).not.toHaveBeenCalled()
  })

  it("rejects a chunk whose bytes do not match the digest the client claimed", async () => {
    const request = new Request(
      `http://localhost:3000/api/upload/chunk?session=${SESSION_ID}&index=2`,
      { method: "POST", headers: { "x-chunk-sha256": "0".repeat(64) }, body: new ArrayBuffer(10) },
    )

    const response = await POST(request)

    expect(response.status).toBe(400)
    expect((await response.json()).error).toBe("chunk-corrupt")
    expect(sendDocument).not.toHaveBeenCalled()
  })

  it("passes Telegram's retry_after straight through as Retry-After", async () => {
    sendDocument.mockRejectedValue(
      new TelegramError("sendDocument", {
        ok: false,
        error_code: 429,
        description: "Too Many Requests",
        parameters: { retry_after: 9 },
      }),
    )

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(429)
    expect(response.headers.get("retry-after")).toBe("9")
    expect(insertChunk).not.toHaveBeenCalled()
  })

  it("reports a non-rate-limit Telegram failure as a gateway error, without the bot token", async () => {
    sendDocument.mockRejectedValue(
      new TelegramError("sendDocument", {
        ok: false,
        error_code: 400,
        description: "Bad Request: chat not found",
      }),
    )

    const response = await POST(chunkRequest(new ArrayBuffer(CHUNK_SIZE)))

    expect(response.status).toBe(502)
    expect(JSON.stringify(await response.json())).not.toContain("TEST-TOKEN")
  })
})
```

- [ ] **Step 2: Run it and confirm it fails**

Run: `pnpm vitest run app/api/upload/chunk/route.test.ts`
Expected: FAIL — cannot resolve `./route`.

- [ ] **Step 3: Write `app/api/upload/chunk/repository.ts`**

```ts
import { and, eq } from "drizzle-orm"
import { db } from "@/lib/db"
import { chunk, node, uploadSession } from "@/lib/db/schema"

export type SessionContext = {
  sessionId: string
  nodeId: string
  ownerId: string
  name: string
  size: number
  totalChunks: number
  status: "active" | "completed" | "aborted"
  expiresAt: Date
}

/**
 * One join, because this is the hot path: it runs once per 4 MiB, and every
 * extra round trip to Neon is paid on every chunk.
 */
export async function loadSessionContext(sessionId: string): Promise<SessionContext | null> {
  const rows = await db
    .select({
      sessionId: uploadSession.id,
      nodeId: uploadSession.nodeId,
      ownerId: uploadSession.ownerId,
      totalChunks: uploadSession.totalChunks,
      status: uploadSession.status,
      expiresAt: uploadSession.expiresAt,
      name: node.name,
      size: node.size,
    })
    .from(uploadSession)
    .innerJoin(node, eq(node.id, uploadSession.nodeId))
    .where(eq(uploadSession.id, sessionId))
    .limit(1)
  return rows[0] ?? null
}

export async function findChunk(
  nodeId: string,
  index: number,
): Promise<{ id: string; sizeBytes: number } | null> {
  const rows = await db
    .select({ id: chunk.id, sizeBytes: chunk.sizeBytes })
    .from(chunk)
    .where(and(eq(chunk.nodeId, nodeId), eq(chunk.index, index)))
    .limit(1)
  return rows[0] ?? null
}

export type InsertChunkInput = {
  nodeId: string
  index: number
  sizeBytes: number
  chatId: string
  messageId: number
  fileUniqueId: string
  fileId: string | null
  sha256: string
}

export async function insertChunk(input: InsertChunkInput): Promise<void> {
  // A concurrent duplicate has already sent its own copy to Telegram; losing
  // the race means an inert extra message in the channel, not a corrupt file.
  await db.insert(chunk).values(input).onConflictDoNothing()
}
```

- [ ] **Step 4: Write `app/api/upload/chunk/route.ts`**

```ts
import { createHash } from "node:crypto"
import { getApiSession } from "@/lib/auth/session"
import { chunkCaption } from "@/lib/telegram/chunk-caption"
import { sendDocument, TelegramError } from "@/lib/telegram/client"
import { pickStorageChannel } from "@/lib/upload/channel"
import type { UploadChunkResponse } from "@/lib/upload/contracts"
import { expectedChunkLength } from "@/lib/upload/rules"
import { findChunk, insertChunk, loadSessionContext } from "./repository"

// Node runtime: this handler hashes with node:crypto and forwards a multipart
// body to Telegram.
export const runtime = "nodejs"
export const dynamic = "force-dynamic"

export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const url = new URL(request.url)
  const sessionId = url.searchParams.get("session")
  const rawIndex = url.searchParams.get("index")
  if (!sessionId || rawIndex === null) {
    return Response.json({ error: "session-and-index-required" }, { status: 400 })
  }
  const index = Number(rawIndex)

  const context = await loadSessionContext(sessionId)
  // An unknown session and someone else's session get the same answer, so this
  // endpoint cannot be used to probe for session ids.
  if (!context || context.ownerId !== session.user.id) {
    return Response.json({ error: "session-not-found" }, { status: 404 })
  }
  if (context.status !== "active" || context.expiresAt.getTime() <= Date.now()) {
    return Response.json({ error: "session-expired" }, { status: 409 })
  }

  let expected: number
  try {
    expected = expectedChunkLength(context.size, index)
  } catch {
    return Response.json({ error: "index-out-of-range" }, { status: 400 })
  }

  const bytes = await request.arrayBuffer()
  if (bytes.byteLength !== expected) {
    return Response.json(
      { error: "chunk-size-mismatch", expected, received: bytes.byteLength },
      { status: 400 },
    )
  }

  const sha256 = createHash("sha256").update(Buffer.from(bytes)).digest("hex")
  const claimed = request.headers.get("x-chunk-sha256")
  // Catching corruption here is much cheaper than discovering it when the
  // whole-file hash fails at `complete`, after every chunk has been sent.
  if (claimed && claimed.toLowerCase() !== sha256) {
    return Response.json({ error: "chunk-corrupt" }, { status: 400 })
  }

  const existing = await findChunk(context.nodeId, index)
  if (existing) {
    return Response.json({
      index,
      sizeBytes: existing.sizeBytes,
      deduplicated: true,
    } satisfies UploadChunkResponse)
  }

  const chatId = await pickStorageChannel()

  let message
  try {
    message = await sendDocument({
      chatId,
      // Opaque filename: the channel is storage, and the real name lives in
      // Postgres and in the caption.
      filename: `${context.nodeId}.${index}.bin`,
      bytes,
      caption: chunkCaption({
        nodeId: context.nodeId,
        index,
        totalChunks: context.totalChunks,
        name: context.name,
        size: context.size,
      }),
    })
  } catch (error) {
    const telegramError = error as TelegramError
    if (telegramError.retryAfter !== undefined) {
      return Response.json(
        { error: "rate-limited", retryAfter: telegramError.retryAfter },
        { status: 429, headers: { "retry-after": String(telegramError.retryAfter) } },
      )
    }
    console.error("[upload/chunk] sendDocument failed", telegramError.description ?? error)
    return Response.json({ error: "storage-unavailable" }, { status: 502 })
  }

  await insertChunk({
    nodeId: context.nodeId,
    index,
    sizeBytes: bytes.byteLength,
    chatId,
    messageId: message.message_id,
    fileUniqueId: message.document.file_unique_id,
    fileId: message.document.file_id ?? null,
    sha256,
  })

  return Response.json({
    index,
    sizeBytes: bytes.byteLength,
    deduplicated: false,
  } satisfies UploadChunkResponse)
}
```

- [ ] **Step 5: Run the test and confirm it passes**

Run: `pnpm vitest run app/api/upload/chunk/route.test.ts`
Expected: PASS (11 tests).

- [ ] **Step 6: Typecheck and commit**

```bash
npx tsc --noEmit
git add app/api/upload/chunk
git commit -m "Add upload chunk endpoint backed by sendDocument"
```

---

### Task 7: `POST /api/upload/complete`

**Files:**
- Create: `app/api/upload/complete/repository.ts`,
  `app/api/upload/complete/route.ts`,
  `app/api/upload/complete/route.test.ts`
- Test: `app/api/upload/complete/route.test.ts`

**Interfaces:**
- Consumes: `uploadCompleteSchema` (Task 2), `getApiSession` (Task 5).
- Produces: repository functions `loadSessionContext`, `summariseChunks`,
  `finalise`; `POST` handler answering `{ nodeId: string; status: "ready" }`.
- Note: this module declares its own `loadSessionContext` rather than importing
  Task 6's. The two endpoints need different columns, and sharing one query
  would couple the hot path to this one.

- [ ] **Step 1: Write the failing test**

Create `app/api/upload/complete/route.test.ts`:

```ts
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { CHUNK_SIZE } from "@/lib/upload/rules"

const getApiSession = vi.fn()
const loadSessionContext = vi.fn()
const summariseChunks = vi.fn()
const finalise = vi.fn()

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({ loadSessionContext, summariseChunks, finalise }))

const { POST } = await import("./route")

const SESSION_ID = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
const SHA = "a".repeat(64)

function completeRequest(body: unknown = { sessionId: SESSION_ID, sha256: SHA }) {
  return new Request("http://localhost:3000/api/upload/complete", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  })
}

const context = {
  sessionId: SESSION_ID,
  nodeId: "node-1",
  ownerId: "user-1",
  size: CHUNK_SIZE * 2 + 10,
  totalChunks: 3,
  status: "active" as const,
  nodeStatus: "pending" as const,
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  loadSessionContext.mockResolvedValue(context)
  summariseChunks.mockResolvedValue({ indices: [0, 1, 2], totalBytes: CHUNK_SIZE * 2 + 10 })
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/upload/complete", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(completeRequest())).status).toBe(401)
    expect(finalise).not.toHaveBeenCalled()
  })

  it("flips the node to ready and records the whole-file hash", async () => {
    const response = await POST(completeRequest())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ nodeId: "node-1", status: "ready" })
    expect(finalise).toHaveBeenCalledWith({
      nodeId: "node-1",
      sessionId: SESSION_ID,
      sha256: SHA,
      size: CHUNK_SIZE * 2 + 10,
    })
  })

  it("names the missing indices instead of a bare failure, so the client can resend them", async () => {
    summariseChunks.mockResolvedValue({ indices: [0, 2], totalBytes: CHUNK_SIZE + 10 })

    const response = await POST(completeRequest())

    expect(response.status).toBe(409)
    expect(await response.json()).toMatchObject({ error: "missing-chunks", missing: [1] })
    expect(finalise).not.toHaveBeenCalled()
  })

  it("refuses to finalise when the stored bytes do not add up to the declared size", async () => {
    summariseChunks.mockResolvedValue({ indices: [0, 1, 2], totalBytes: 5 })

    const response = await POST(completeRequest())

    expect(response.status).toBe(409)
    expect((await response.json()).error).toBe("size-mismatch")
    expect(finalise).not.toHaveBeenCalled()
  })

  it("finalises an empty file with no chunks at all", async () => {
    loadSessionContext.mockResolvedValue({ ...context, size: 0, totalChunks: 0 })
    summariseChunks.mockResolvedValue({ indices: [], totalBytes: 0 })

    expect((await POST(completeRequest())).status).toBe(200)
    expect(finalise).toHaveBeenCalled()
  })

  it("is idempotent for a session that already completed", async () => {
    loadSessionContext.mockResolvedValue({ ...context, status: "completed", nodeStatus: "ready" })

    const response = await POST(completeRequest())

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ nodeId: "node-1", status: "ready" })
    expect(finalise).not.toHaveBeenCalled()
  })

  it("hides another user's session", async () => {
    loadSessionContext.mockResolvedValue({ ...context, ownerId: "someone-else" })

    expect((await POST(completeRequest())).status).toBe(404)
  })

  it("rejects a hash that is not 64 hex characters", async () => {
    const response = await POST(completeRequest({ sessionId: SESSION_ID, sha256: "nope" }))

    expect(response.status).toBe(400)
    expect(finalise).not.toHaveBeenCalled()
  })
})
```

- [ ] **Step 2: Run it and confirm it fails**

Run: `pnpm vitest run app/api/upload/complete/route.test.ts`
Expected: FAIL — cannot resolve `./route`.

- [ ] **Step 3: Write `app/api/upload/complete/repository.ts`**

```ts
import { asc, eq } from "drizzle-orm"
import { db } from "@/lib/db"
import { chunk, node, uploadSession } from "@/lib/db/schema"

export type CompleteContext = {
  sessionId: string
  nodeId: string
  ownerId: string
  size: number
  totalChunks: number
  status: "active" | "completed" | "aborted"
  nodeStatus: "pending" | "ready"
}

export async function loadSessionContext(sessionId: string): Promise<CompleteContext | null> {
  const rows = await db
    .select({
      sessionId: uploadSession.id,
      nodeId: uploadSession.nodeId,
      ownerId: uploadSession.ownerId,
      totalChunks: uploadSession.totalChunks,
      status: uploadSession.status,
      size: node.size,
      nodeStatus: node.status,
    })
    .from(uploadSession)
    .innerJoin(node, eq(node.id, uploadSession.nodeId))
    .where(eq(uploadSession.id, sessionId))
    .limit(1)
  return rows[0] ?? null
}

export async function summariseChunks(
  nodeId: string,
): Promise<{ indices: number[]; totalBytes: number }> {
  const rows = await db
    .select({ index: chunk.index, sizeBytes: chunk.sizeBytes })
    .from(chunk)
    .where(eq(chunk.nodeId, nodeId))
    .orderBy(asc(chunk.index))
  return {
    indices: rows.map((r) => r.index),
    totalBytes: rows.reduce((sum, r) => sum + r.sizeBytes, 0),
  }
}

export async function finalise(input: {
  nodeId: string
  sessionId: string
  sha256: string
  size: number
}): Promise<void> {
  await db.batch([
    db
      .update(node)
      .set({ status: "ready", sha256: input.sha256, size: input.size, updatedAt: new Date() })
      .where(eq(node.id, input.nodeId)),
    db
      .update(uploadSession)
      .set({ status: "completed" })
      .where(eq(uploadSession.id, input.sessionId)),
  ])
}
```

- [ ] **Step 4: Write `app/api/upload/complete/route.ts`**

```ts
import { getApiSession } from "@/lib/auth/session"
import { uploadCompleteSchema } from "@/lib/upload/contracts"
import { finalise, loadSessionContext, summariseChunks } from "./repository"

export const runtime = "nodejs"

/**
 * The gate that makes a file visible. Nothing else flips `status` to `ready`,
 * so a half-uploaded file can never appear in a listing.
 */
export async function POST(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  let raw: unknown
  try {
    raw = await request.json()
  } catch {
    return Response.json({ error: "invalid-json" }, { status: 400 })
  }

  const parsed = uploadCompleteSchema.safeParse(raw)
  if (!parsed.success) {
    return Response.json({ error: "invalid-request", issues: parsed.error.issues }, { status: 400 })
  }

  const context = await loadSessionContext(parsed.data.sessionId)
  if (!context || context.ownerId !== session.user.id) {
    return Response.json({ error: "session-not-found" }, { status: 404 })
  }

  // A client that retries `complete` after a dropped response must get the
  // same answer, not a conflict.
  if (context.status === "completed" && context.nodeStatus === "ready") {
    return Response.json({ nodeId: context.nodeId, status: "ready" })
  }
  if (context.status !== "active") {
    return Response.json({ error: "session-not-active" }, { status: 409 })
  }

  const { indices, totalBytes } = await summariseChunks(context.nodeId)
  const stored = new Set(indices)
  const missing = Array.from({ length: context.totalChunks }, (_, i) => i).filter(
    (i) => !stored.has(i),
  )
  if (missing.length > 0) {
    return Response.json({ error: "missing-chunks", missing }, { status: 409 })
  }

  // Every index present but the bytes not adding up means a chunk was stored
  // under the wrong index. Better to refuse than to publish a corrupt file.
  if (totalBytes !== context.size) {
    return Response.json(
      { error: "size-mismatch", expected: context.size, stored: totalBytes },
      { status: 409 },
    )
  }

  await finalise({
    nodeId: context.nodeId,
    sessionId: context.sessionId,
    sha256: parsed.data.sha256,
    size: context.size,
  })

  return Response.json({ nodeId: context.nodeId, status: "ready" })
}
```

- [ ] **Step 5: Run the test and confirm it passes**

Run: `pnpm vitest run app/api/upload/complete/route.test.ts`
Expected: PASS (8 tests).

- [ ] **Step 6: Typecheck and commit**

```bash
npx tsc --noEmit
git add app/api/upload/complete
git commit -m "Add upload complete endpoint that gates node visibility"
```

---

### Task 8: Browser uploader

**Files:**
- Modify: `package.json` (add `@noble/hashes`)
- Create: `lib/upload/browser-uploader.ts`, `lib/upload/browser-uploader.test.ts`
- Test: `lib/upload/browser-uploader.test.ts`

**Interfaces:**
- Consumes: the three endpoints from Tasks 5–7; `CHUNK_SIZE` and
  `UploadInitResponse` (Task 2).
- Produces:
  - `uploadFile(file: File, options?: { parentId?: string | null; onProgress?: (p: UploadProgress) => void; signal?: AbortSignal }): Promise<{ nodeId: string }>`
  - `type UploadProgress = { index: number; totalChunks: number; uploadedBytes: number; totalBytes: number }`
  - `class UploadFailedError extends Error { readonly code: string; readonly status: number }`

- [ ] **Step 1: Install the hashing dependency**

```bash
pnpm add @noble/hashes
```

WebCrypto's `crypto.subtle.digest` is one-shot: it needs the whole file in
memory at once, which defeats the point of chunking. `@noble/hashes` gives an
incremental `sha256.create().update(...).digest()`, so the hash is computed
from the same slices that are being uploaded. Import paths are
`@noble/hashes/sha2.js` and `@noble/hashes/utils.js` — v2 of the package
requires the `.js` suffix.

- [ ] **Step 2: Write the failing test**

Create `lib/upload/browser-uploader.test.ts`:

```ts
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"
import { sha256 } from "@noble/hashes/sha2.js"
import { bytesToHex } from "@noble/hashes/utils.js"
import { CHUNK_SIZE } from "./rules"
import { UploadFailedError, uploadFile } from "./browser-uploader"

/** A File standing in for a browser pick, built from deterministic bytes. */
function fakeFile(size: number, name = "report.pdf") {
  const bytes = new Uint8Array(size)
  for (let i = 0; i < size; i++) bytes[i] = i % 251
  return { file: new File([bytes], name, { type: "application/pdf" }), bytes }
}

type Call = { url: string; init: RequestInit }

function routeFetch(handlers: {
  init?: (body: Record<string, unknown>) => Response
  chunk?: (index: number, call: Call) => Response
  complete?: (body: Record<string, unknown>) => Response
}) {
  const calls: Call[] = []
  const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init = {}) => {
    const url = String(input)
    calls.push({ url, init })
    if (url.includes("/api/upload/init")) {
      const body = JSON.parse(String(init.body)) as Record<string, unknown>
      return (
        handlers.init?.(body) ??
        Response.json({
          sessionId: "session-1",
          nodeId: "node-1",
          chunkSize: CHUNK_SIZE,
          totalChunks: Math.ceil(Number(body.size) / CHUNK_SIZE),
          receivedIndices: [],
        })
      )
    }
    if (url.includes("/api/upload/chunk")) {
      const index = Number(new URL(url, "http://localhost").searchParams.get("index"))
      return (
        handlers.chunk?.(index, { url, init }) ??
        Response.json({ index, sizeBytes: 0, deduplicated: false })
      )
    }
    if (url.includes("/api/upload/complete")) {
      const body = JSON.parse(String(init.body)) as Record<string, unknown>
      return handlers.complete?.(body) ?? Response.json({ nodeId: "node-1", status: "ready" })
    }
    throw new Error(`unexpected fetch to ${url}`)
  })
  return { spy, calls }
}

beforeEach(() => {
  // shouldAdvanceTime lets the uploader's backoff sleep resolve without the
  // test having to pump timers between awaits.
  vi.useFakeTimers({ shouldAdvanceTime: true })
})

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

describe("uploadFile", () => {
  it("posts every chunk in order and finishes with the whole-file hash", async () => {
    const { file, bytes } = fakeFile(CHUNK_SIZE * 2 + 10)
    let completed: Record<string, unknown> | undefined
    const { calls } = routeFetch({
      complete: (body) => {
        completed = body
        return Response.json({ nodeId: "node-1", status: "ready" })
      },
    })

    const result = await uploadFile(file)

    expect(result.nodeId).toBe("node-1")
    const indices = calls
      .filter((c) => c.url.includes("/api/upload/chunk"))
      .map((c) => Number(new URL(c.url, "http://localhost").searchParams.get("index")))
    expect(indices).toEqual([0, 1, 2])
    expect(completed?.sha256).toBe(bytesToHex(sha256(bytes)))
  })

  it("sends a per-chunk digest so the server can reject corruption early", async () => {
    const { file, bytes } = fakeFile(CHUNK_SIZE + 5)
    const { calls } = routeFetch({})

    await uploadFile(file)

    const first = calls.find((c) => c.url.includes("index=0"))
    const header = new Headers(first?.init.headers)
    expect(header.get("x-chunk-sha256")).toBe(bytesToHex(sha256(bytes.slice(0, CHUNK_SIZE))))
  })

  it("skips indices the server already has but still hashes them", async () => {
    const { file, bytes } = fakeFile(CHUNK_SIZE * 2)
    let completed: Record<string, unknown> | undefined
    const { calls } = routeFetch({
      init: () =>
        Response.json({
          sessionId: "session-1",
          nodeId: "node-1",
          chunkSize: CHUNK_SIZE,
          totalChunks: 2,
          receivedIndices: [0],
        }),
      complete: (body) => {
        completed = body
        return Response.json({ nodeId: "node-1", status: "ready" })
      },
    })

    await uploadFile(file)

    const indices = calls
      .filter((c) => c.url.includes("/api/upload/chunk"))
      .map((c) => Number(new URL(c.url, "http://localhost").searchParams.get("index")))
    expect(indices).toEqual([1])
    // The hash still covers the whole file, including the skipped chunk.
    expect(completed?.sha256).toBe(bytesToHex(sha256(bytes)))
  })

  it("honours Retry-After on 429 rather than hammering Telegram", async () => {
    const { file } = fakeFile(CHUNK_SIZE)
    let attempts = 0
    routeFetch({
      chunk: (index) => {
        attempts += 1
        if (attempts === 1) {
          return Response.json(
            { error: "rate-limited" },
            { status: 429, headers: { "retry-after": "1" } },
          )
        }
        return Response.json({ index, sizeBytes: CHUNK_SIZE, deduplicated: false })
      },
    })

    await uploadFile(file)

    expect(attempts).toBe(2)
  })

  it("reports progress that reaches the full file size", async () => {
    const { file } = fakeFile(CHUNK_SIZE * 2 + 10)
    routeFetch({})
    const seen: number[] = []

    await uploadFile(file, { onProgress: (p) => seen.push(p.uploadedBytes) })

    expect(seen.at(-1)).toBe(CHUNK_SIZE * 2 + 10)
  })

  it("gives up with the server's error code instead of retrying a 4xx forever", async () => {
    const { file } = fakeFile(CHUNK_SIZE)
    let attempts = 0
    routeFetch({
      chunk: () => {
        attempts += 1
        return Response.json({ error: "chunk-size-mismatch" }, { status: 400 })
      },
    })

    const error = (await uploadFile(file).catch((e) => e)) as UploadFailedError

    expect(error).toBeInstanceOf(UploadFailedError)
    expect(error.code).toBe("chunk-size-mismatch")
    expect(attempts).toBe(1)
  })

  it("surfaces a name collision from init without uploading anything", async () => {
    const { file } = fakeFile(CHUNK_SIZE)
    const { calls } = routeFetch({ init: () => Response.json({ error: "name-taken" }, { status: 409 }) })

    const error = (await uploadFile(file).catch((e) => e)) as UploadFailedError

    expect(error.code).toBe("name-taken")
    expect(calls.some((c) => c.url.includes("/api/upload/chunk"))).toBe(false)
  })
})
```

- [ ] **Step 3: Run it and confirm it fails**

Run: `pnpm vitest run lib/upload/browser-uploader.test.ts`
Expected: FAIL — cannot resolve `./browser-uploader`.

`File` and `Blob.arrayBuffer()` are global in Node 20, so the default
`environment: "node"` is fine — do not add jsdom.

- [ ] **Step 4: Write `lib/upload/browser-uploader.ts`**

```ts
import { sha256 } from "@noble/hashes/sha2.js"
import { bytesToHex } from "@noble/hashes/utils.js"
import type { UploadInitResponse } from "./contracts"
import { CHUNK_SIZE } from "./rules"

export type UploadProgress = {
  index: number
  totalChunks: number
  uploadedBytes: number
  totalBytes: number
}

export class UploadFailedError extends Error {
  readonly code: string
  readonly status: number

  constructor(code: string, status: number, message?: string) {
    super(message ?? `upload failed: ${code}`)
    this.name = "UploadFailedError"
    this.code = code
    this.status = status
  }
}

/** Enough attempts to ride out a rate-limit window, few enough to fail visibly. */
const MAX_ATTEMPTS = 5

async function failure(response: Response): Promise<UploadFailedError> {
  const body = (await response.json().catch(() => ({}))) as { error?: string }
  return new UploadFailedError(body.error ?? `http-${response.status}`, response.status)
}

function sleep(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(resolve, ms)
    signal?.addEventListener(
      "abort",
      () => {
        clearTimeout(timer)
        reject(signal.reason ?? new Error("aborted"))
      },
      { once: true },
    )
  })
}

async function postChunk(
  sessionId: string,
  index: number,
  buffer: ArrayBuffer,
  digest: string,
  signal?: AbortSignal,
): Promise<void> {
  for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
    const response = await fetch(
      `/api/upload/chunk?session=${encodeURIComponent(sessionId)}&index=${index}`,
      {
        method: "POST",
        headers: { "content-type": "application/octet-stream", "x-chunk-sha256": digest },
        body: buffer,
        signal,
      },
    )
    if (response.ok) return

    const retryable = response.status === 429 || response.status >= 500
    if (!retryable || attempt === MAX_ATTEMPTS) throw await failure(response)

    // Telegram tells us exactly how long to wait; guessing is how a client
    // turns one 429 into a cascade of them.
    const retryAfter = Number(response.headers.get("retry-after"))
    const delay =
      Number.isFinite(retryAfter) && retryAfter > 0 ? retryAfter * 1000 : 2 ** attempt * 250
    await sleep(delay, signal)
  }
}

/**
 * Slices, hashes, and uploads one file.
 *
 * Strictly serial: Telegram's guidance is one message per second per chat, and
 * with a single storage channel parallel chunks would only earn 429s. The
 * whole-file hash is computed from the same slices that are uploaded, so a
 * multi-gigabyte file never has to be held in memory at once — and skipped
 * (already-received) chunks are still read and hashed, because the hash covers
 * the file rather than the transfer.
 */
export async function uploadFile(
  file: File,
  options: {
    parentId?: string | null
    onProgress?: (progress: UploadProgress) => void
    signal?: AbortSignal
  } = {},
): Promise<{ nodeId: string }> {
  const initResponse = await fetch("/api/upload/init", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      name: file.name,
      size: file.size,
      mimeType: file.type || null,
      parentId: options.parentId ?? null,
    }),
    signal: options.signal,
  })
  if (!initResponse.ok) throw await failure(initResponse)

  const session = (await initResponse.json()) as UploadInitResponse
  const already = new Set(session.receivedIndices)
  const hasher = sha256.create()
  let uploadedBytes = 0

  for (let index = 0; index < session.totalChunks; index++) {
    options.signal?.throwIfAborted()

    const start = index * CHUNK_SIZE
    const slice = file.slice(start, Math.min(start + CHUNK_SIZE, file.size))
    const buffer = await slice.arrayBuffer()
    const bytes = new Uint8Array(buffer)
    hasher.update(bytes)

    if (!already.has(index)) {
      await postChunk(session.sessionId, index, buffer, bytesToHex(sha256(bytes)), options.signal)
    }

    uploadedBytes += buffer.byteLength
    options.onProgress?.({
      index,
      totalChunks: session.totalChunks,
      uploadedBytes,
      totalBytes: file.size,
    })
  }

  // A zero-chunk (empty) file never enters the loop, so report progress once
  // here rather than leaving the caller stuck at 0%.
  if (session.totalChunks === 0) {
    options.onProgress?.({ index: 0, totalChunks: 0, uploadedBytes: 0, totalBytes: 0 })
  }

  const completeResponse = await fetch("/api/upload/complete", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ sessionId: session.sessionId, sha256: bytesToHex(hasher.digest()) }),
    signal: options.signal,
  })
  if (!completeResponse.ok) throw await failure(completeResponse)

  return { nodeId: session.nodeId }
}
```

- [ ] **Step 5: Run the test and confirm it passes**

Run: `pnpm vitest run lib/upload/browser-uploader.test.ts`
Expected: PASS (7 tests).

- [ ] **Step 6: Typecheck and commit**

```bash
npx tsc --noEmit
git add package.json pnpm-lock.yaml lib/upload/browser-uploader.ts lib/upload/browser-uploader.test.ts
git commit -m "Add serial chunking browser uploader with streaming SHA-256"
```

---

### Task 9: Drive listing and upload UI

**Files:**
- Create: `lib/format.ts`, `lib/format.test.ts`, `lib/drive/list.ts`
- Create: `app/drive/upload-panel.tsx`, `app/drive/file-table.tsx`
- Modify: `app/drive/page.tsx`, `app/drive/drive-shell.tsx`
- Test: `lib/format.test.ts`

**Interfaces:**
- Consumes: `uploadFile` / `UploadFailedError` (Task 8), `node` (Task 1),
  `requireSession`, `MAX_FILE_SIZE` (Task 2).
- Produces:
  - `type DriveEntry = { id: string; kind: "file" | "folder"; name: string; mimeType: string | null; size: number; sha256: string | null; updatedAt: string }`
  - `listChildren(ownerId: string, parentId: string | null): Promise<DriveEntry[]>`
  - `formatBytes(bytes: number): string`
  - `<UploadPanel parentId?={string | null} />`, `<FileTable entries={DriveEntry[]} />`

- [ ] **Step 1: Write the failing formatter test**

Create `lib/format.test.ts`:

```ts
import { describe, expect, it } from "vitest"
import { formatBytes } from "./format"

describe("formatBytes", () => {
  it.each([
    [0, "0 B"],
    [1, "1 B"],
    [1023, "1023 B"],
    [1024, "1.0 KB"],
    [1536, "1.5 KB"],
    [4 * 1024 * 1024, "4.0 MB"],
    [1024 ** 3 * 2.5, "2.5 GB"],
  ])("formats %i as %s", (bytes, expected) => {
    expect(formatBytes(bytes)).toBe(expected)
  })
})
```

- [ ] **Step 2: Run it and confirm it fails**

Run: `pnpm vitest run lib/format.test.ts`
Expected: FAIL — cannot resolve `./format`.

- [ ] **Step 3: Write `lib/format.ts`**

```ts
const UNITS = ["B", "KB", "MB", "GB", "TB"] as const

/** Binary steps with the decimal labels file managers actually show. */
export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  let value = bytes
  let unit = 0
  while (value >= 1024 && unit < UNITS.length - 1) {
    value /= 1024
    unit += 1
  }
  return `${value.toFixed(1)} ${UNITS[unit]}`
}
```

- [ ] **Step 4: Run it and confirm it passes**

Run: `pnpm vitest run lib/format.test.ts`
Expected: PASS.

- [ ] **Step 5: Write `lib/drive/list.ts`**

No unit test: it is a single query with no branching worth asserting against a
stub, and Task 10 exercises it against the real database.

```ts
import { and, asc, eq, isNull, or, sql } from "drizzle-orm"
import { db } from "@/lib/db"
import { node } from "@/lib/db/schema"

export type DriveEntry = {
  id: string
  kind: "file" | "folder"
  name: string
  mimeType: string | null
  size: number
  sha256: string | null
  /** ISO string, so a server component can hand it to a client component. */
  updatedAt: string
}

/**
 * The only query the drive UI reads. `status = 'ready'` is the whole reason
 * `pending` exists: a half-uploaded file is filtered out here rather than
 * rendered as a broken row.
 */
export async function listChildren(ownerId: string, parentId: string | null): Promise<DriveEntry[]> {
  const rows = await db
    .select({
      id: node.id,
      kind: node.kind,
      name: node.name,
      mimeType: node.mimeType,
      size: node.size,
      sha256: node.sha256,
      updatedAt: node.updatedAt,
    })
    .from(node)
    .where(
      and(
        eq(node.ownerId, ownerId),
        parentId === null ? isNull(node.parentId) : eq(node.parentId, parentId),
        isNull(node.deletedAt),
        or(eq(node.kind, "folder"), eq(node.status, "ready")),
      ),
    )
    .orderBy(sql`case when ${node.kind} = 'folder' then 0 else 1 end`, asc(node.name))

  return rows.map((row) => ({ ...row, updatedAt: row.updatedAt.toISOString() }))
}
```

- [ ] **Step 6: Check the antd 6 APIs before writing any markup**

```bash
antd info Upload --format json
antd demo Upload basic --format json
antd info Table --format json
```

Confirm in particular the `customRequest` option object's field names
(`file`, `onProgress`, `onSuccess`, `onError`) for the installed version — that
callback signature is the one thing this task depends on. Also check whether
`@ant-design/icons` is already a dependency; if not, either
`pnpm add @ant-design/icons` or drop the icon from the markup below. Do not
leave an unresolved import.

- [ ] **Step 7: Write `app/drive/upload-panel.tsx`**

```tsx
"use client"

import { useState } from "react"
import { useRouter } from "next/navigation"
import { InboxOutlined } from "@ant-design/icons"
import { Alert, Typography, Upload, type UploadProps } from "antd"
import { formatBytes } from "@/lib/format"
import { UploadFailedError, uploadFile } from "@/lib/upload/browser-uploader"
import { MAX_FILE_SIZE } from "@/lib/upload/rules"

const MESSAGES: Record<string, string> = {
  "name-taken": "A file with that name is already here. Rename it and try again.",
  "storage-unavailable": "Telegram storage is not reachable. Check the storage channel setup.",
  "session-expired": "That upload timed out. Drop the file again to resume where it stopped.",
}

/**
 * antd's Upload handles the picker, the drag target, and the per-file list;
 * `customRequest` replaces its single-POST transport with our chunked
 * protocol. Everything else here is error copy.
 */
export function UploadPanel({ parentId = null }: { parentId?: string | null }) {
  const router = useRouter()
  const [error, setError] = useState<string | null>(null)

  const customRequest: UploadProps["customRequest"] = ({ file, onProgress, onSuccess, onError }) => {
    setError(null)
    uploadFile(file as File, {
      parentId,
      onProgress: ({ uploadedBytes, totalBytes }) => {
        onProgress?.({ percent: totalBytes === 0 ? 100 : (uploadedBytes / totalBytes) * 100 })
      },
    })
      .then((result) => {
        onSuccess?.(result)
        // The listing is a server-component read, so only the server can
        // produce the new row.
        router.refresh()
      })
      .catch((cause: unknown) => {
        const code = cause instanceof UploadFailedError ? cause.code : "unknown"
        setError(MESSAGES[code] ?? `Upload failed (${code}).`)
        onError?.(cause instanceof Error ? cause : new Error(String(cause)))
      })
  }

  return (
    <>
      {error && <Alert type="error" title={error} closable onClose={() => setError(null)} />}
      <Upload.Dragger multiple customRequest={customRequest}>
        <p style={{ fontSize: 32, margin: 0 }}>
          <InboxOutlined />
        </p>
        <Typography.Paragraph style={{ marginBottom: 0 }}>
          Drop files here, or click to choose
        </Typography.Paragraph>
        <Typography.Text type="secondary">
          Up to {formatBytes(MAX_FILE_SIZE)} per file, stored as 4 MB chunks in Telegram
        </Typography.Text>
      </Upload.Dragger>
    </>
  )
}
```

- [ ] **Step 8: Write `app/drive/file-table.tsx`**

```tsx
"use client"

import { Table, Typography, type TableProps } from "antd"
import type { DriveEntry } from "@/lib/drive/list"
import { formatBytes } from "@/lib/format"

const columns: TableProps<DriveEntry>["columns"] = [
  {
    title: "Name",
    dataIndex: "name",
    key: "name",
    render: (name: string, entry) => (
      <Typography.Text strong={entry.kind === "folder"}>{name}</Typography.Text>
    ),
  },
  {
    title: "Size",
    dataIndex: "size",
    key: "size",
    align: "right",
    render: (size: number, entry) => (entry.kind === "folder" ? "—" : formatBytes(size)),
  },
  {
    title: "Type",
    dataIndex: "mimeType",
    key: "mimeType",
    render: (mimeType: string | null) => mimeType ?? "—",
  },
  {
    title: "Modified",
    dataIndex: "updatedAt",
    key: "updatedAt",
    render: (updatedAt: string) => new Date(updatedAt).toLocaleString(),
  },
  {
    title: "SHA-256",
    dataIndex: "sha256",
    key: "sha256",
    // The full digest is what is worth copying; the prefix is what fits.
    render: (sha256: string | null) =>
      sha256 ? (
        <Typography.Text code copyable={{ text: sha256 }}>
          {sha256.slice(0, 12)}
        </Typography.Text>
      ) : (
        "—"
      ),
  },
]

export function FileTable({ entries }: { entries: DriveEntry[] }) {
  return (
    <Table<DriveEntry>
      rowKey="id"
      columns={columns}
      dataSource={entries}
      pagination={false}
      locale={{ emptyText: "No files yet — upload one above." }}
    />
  )
}
```

- [ ] **Step 9: Wire the shell and the page**

Replace `app/drive/drive-shell.tsx`'s placeholder card:

```tsx
"use client"

import { Flex, Typography } from "antd"
import type { DriveEntry } from "@/lib/drive/list"
import { FileTable } from "./file-table"
import { SignOutButton } from "./sign-out-button"
import { UploadPanel } from "./upload-panel"

/**
 * antd ships no "use client" directives, so its components cannot be rendered
 * from a Server Component — React sees undefined element types. All antd usage
 * therefore lives in client components like this one, and the server component
 * only resolves the session and passes plain data down.
 */
export function DriveShell({ userName, entries }: { userName: string; entries: DriveEntry[] }) {
  return (
    <Flex vertical gap={24} flex={1} style={{ padding: 24 }}>
      <Flex align="center" justify="space-between">
        <Typography.Title level={3} style={{ margin: 0 }}>
          {userName}&rsquo;s drive
        </Typography.Title>
        <SignOutButton />
      </Flex>

      <UploadPanel />
      <FileTable entries={entries} />
    </Flex>
  )
}
```

And `app/drive/page.tsx`:

```tsx
import { requireSession } from "@/lib/auth/session"
import { listChildren } from "@/lib/drive/list"
import { DriveShell } from "./drive-shell"

export default async function DrivePage() {
  const { user } = await requireSession()
  const entries = await listChildren(user.id, null)

  return (
    <main className="flex flex-1 flex-col">
      <DriveShell userName={user.name} entries={entries} />
    </main>
  )
}
```

- [ ] **Step 10: Verify the whole tree**

```bash
pnpm test
npx tsc --noEmit
pnpm lint
antd lint ./app --format json
pnpm build
```
Expected: all green, and `antd lint` reporting no deprecated props on the new
files.

- [ ] **Step 11: Commit**

```bash
git add lib/format.ts lib/format.test.ts lib/drive app/drive package.json pnpm-lock.yaml
git commit -m "Show stored file metadata and wire the chunked upload UI"
```

---

### Task 10: Live verification against Telegram

Nothing here is unit-testable — the point is to prove the design against the
real Bot API. **Requires the Prerequisite section above to be done.**

- [ ] **Step 1: Confirm the storage channel resolves**

```bash
pnpm telegram:setup https://<ngrok-host>
```
Expected: `Bot verified`, `Webhook confirmed`, and
`Storage channel seeded: <channel title>`. A "chat not found" warning here
means the bot is not an admin of a `-100…` channel — fix that before going on.

- [ ] **Step 2: Confirm the channel picker returns that chat**

Re-run the check from Task 4 Step 5. Expected: the `-100…` id, not
`NoStorageChannelError`.

- [ ] **Step 3: Upload a single-chunk file**

`pnpm dev`, sign in, drop a file under 4 MiB on the dragger.

Expected: the file appears in the table with its real size, MIME type, and a
SHA-256 prefix; one new document message appears in the Telegram channel with a
JSON caption.

Then verify the metadata landed:

```bash
node -e "import('dotenv').then(async ({config}) => { config({path:'.env.local'}); const {neon} = await import('@neondatabase/serverless'); const sql = neon(process.env.DATABASE_URL); console.log(await sql('select name, size, mime_type, status, sha256 from node order by created_at desc limit 3')); console.log(await sql('select chunk_index, size_bytes, chat_id, message_id, file_unique_id from chunk order by created_at desc limit 5')); })"
```

And confirm the digest independently: `sha256sum <the file you uploaded>` must
equal the `sha256` column.

- [ ] **Step 4: Upload a multi-chunk file**

Use something between 8 and 20 MiB. Expected: N = `ceil(size / 4194304)`
messages in the channel, N `chunk` rows with contiguous `chunk_index` from 0,
`sum(size_bytes) = node.size`, node `status = 'ready'`, and again a matching
`sha256sum`.

- [ ] **Step 5: Prove resume works**

Start a multi-chunk upload and stop the dev server mid-flight. Confirm the node
is `pending` and therefore absent from the table. Restart, upload the same file
again, and watch the network tab: the already-stored indices must be skipped and
the upload must still finish `ready` with the correct hash.

- [ ] **Step 6: Prove the rate-limit path**

Upload a file large enough that Telegram answers 429 at least once (40+ MiB
through a single channel usually will). Expected: the client waits the
advertised `retry_after` and completes rather than failing. **If no 429 occurs,
say so — do not claim the path was exercised.**

- [ ] **Step 7: Record the results**

Append a short "Verified" section to this plan file with what was actually run,
the observed chunk counts, and anything that did not behave as designed.

```bash
git add docs/superpowers/plans/2026-09-07-upload-and-metadata.md
git commit -m "Record live upload verification results"
```

---

## Out of scope for this slice

Named explicitly so no task quietly grows to include them:

- **Download.** `/api/files/[id]/chunk/[i]`, client reassembly, the File System
  Access API path. Its own slice — uploads are verifiable without it via
  `sha256sum` plus the channel contents.
- **Search.** Deferred by the user. `node.name` has no text index yet.
- **Folders in the UI.** `parentId` is honoured end to end and `node.kind`
  supports folders, but there is no create-folder action and no navigation, so
  this slice uploads to the root.
- **Sharing.** `share_link`, `/s/[token]`, `resolveAccess`.
- **Trash.** `deletedAt` exists; nothing sets it.
- **Sweeping expired sessions and orphaned Telegram messages.** A losing
  concurrent insert, or a `pending` node whose chunks were discarded, leaves
  inert bytes in the channel. Harmless under the spec's invariant, but a
  cleanup job is real work that belongs in its own slice.
- **Client-side encryption.** `node.encryption` stays null.

---

## Verified (2026-09-07)

**Tasks 1–9 complete.** 127 tests pass, `tsc --noEmit` clean, `eslint` clean,
`antd lint ./app` clean (0 issues), `pnpm build` succeeds with
`/api/upload/init`, `/api/upload/chunk`, and `/api/upload/complete` all
registered.

Beyond the unit tests, two throwaway scaffolds ran real SQL against Neon,
because every route test mocks its repository and so no query in them had
ever executed:

- **Round-robin picker** (Task 4 Step 5): the generated statement is
  `update "storage_channel" set "last_used_at" = $1 where "id" = ((select
  "id" ... order by "last_used_at" asc nulls first limit $3)) returning
  "chat_id"`. Postgres accepts it; it returns no rows today because
  `storage_channel` is unseeded.
- **Protocol against Neon**: `init` created a real pending node plus session
  and derived `totalChunks: 2` for a 4 MiB + 7 byte file; a second `init` for
  the same name adopted that node rather than colliding on the unique index;
  `listChildren` correctly omitted the pending node; `complete` reported
  `{"error":"missing-chunks","missing":[0,1]}`. All rows cleaned up
  afterwards (verified: 0 leftover nodes, sessions, chunk rows).

**One defect found and fixed by that pass:** `pickStorageChannel` was called
outside the chunk handler's `try`, so a missing storage channel escaped as an
unhandled 500 instead of a status the client's retry logic can read. Now a
503 with `storage-unavailable`, plus a regression test.

### Still blocked — Task 10 Steps 1, 3, 4, 5, 6

Every step that needs bytes to actually reach Telegram is unverified. It
requires a private channel with the bot as admin and a `-100…` id; the
configured `TELEGRAM_STORAGE_CHAT_ID=-4428198117` is a basic-group id that
returns "chat not found". See the Prerequisite section.

Specifically **not** yet proven end to end: `sendDocument` against the live
Bot API, the durable `(chatId, messageId)` pointer round-tripping, whole-file
`sha256sum` agreement, resume across a real interruption, and the 429 /
`retry_after` path.

---

## Task 10 verified live (2026-09-07)

**Storage target is a stopgap.** No private channel existed, so
`storage_channel` was seeded with the operator's own bot DM
(`576961137`, reachable because they had already `/start`ed the bot).
`-4428198117` remains unreachable. Moving to a real `-100…` channel is an
insert plus deactivating this row; chunks already stored keep working,
because `(chatId, messageId)` stays valid.

Run against the live Bot API and Neon:

- **Single chunk** — 1024 B → one message, pointer `(576961137, 7)`,
  `file_unique_id AgAD5CUAAgc28VQ`, node `ready`, stored `sha256` equal to the
  locally computed digest.
- **Multi chunk** — 4 MiB + 1000 B → `totalChunks: 2`, messages 8 and 9,
  `size_bytes` 4194304 + 1000 = 4195304 = `node.size`, whole-file `sha256`
  matched.
- **Resume across an interruption** — index 0 uploaded, then abandoned.
  `complete` correctly refused with `{"missing":[1]}`; re-running `init` for
  the same name adopted the same `nodeId` and reported
  `receivedIndices: [0]`; index 1 then finished the file as `ready`.
- **Round trip integrity** — 300 KB beginning with a PNG magic number came
  back from `getFile` byte-identical, stored as
  `mime_type: application/octet-stream`. This is the proof that
  `disable_content_type_detection` prevents transcoding.
- **Browser path** — the operator uploaded a real 105,715 B JPEG through the
  antd UI with a genuine session. Independently re-downloaded from Telegram
  and reassembled: per-chunk hash and whole-file `sha256` both match. This
  covers the HTTP transport, session auth, and UI that the handler-level
  checks bypass.
- **Round robin** — `storage_channel.last_used_at` is stamped on each claim.

**Not exercised: the 429 / `retry_after` path** (Task 10 Step 6). Only a
handful of messages were sent, spaced by the time each 4 MiB upload takes, so
Telegram never rate-limited us. That path has unit coverage on both sides
(server returns `Retry-After`, client honours it) but has never run against a
real 429.

Final gate: 127 tests, `tsc` clean, `eslint` clean, `antd lint` 0 issues,
`pnpm build` green with all three upload routes registered.
