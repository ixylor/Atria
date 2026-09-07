# v-drive — Design

**Date:** 2026-09-07
**Status:** Approved for implementation planning

A Google Drive-like file manager for multiple users. Postgres holds all
truth; Telegram holds opaque chunk bytes and serves as the restore tier.

## Decisions

| Decision | Choice |
|---|---|
| Audience | Multi-user product; strangers sign up |
| Hosting | Vercel (serverless) |
| Telegram access | Bot API only, bot-owned storage |
| Sign-in | Telegram bot deep-link + one-time nonce; no other method |
| Database | Neon Postgres + Drizzle |
| Sharing (v1) | Public unguessable link, files only |
| Encryption | Deferred; schema leaves a nullable column |

MTProto user sessions are rejected: holding session strings for strangers
means holding credentials that grant full access to their Telegram
accounts, including all private chats.

## Verified platform constraints

Confirmed against Telegram documentation, not from memory:

- Bot API upload: **50 MB** per file. Download via `getFile`: **20 MB**.
  A self-hosted Bot API server lifts these to 2000 MB / unlimited, but
  is unavailable on Vercel.
- "In a single chat, avoid sending more than one message per second."
- "In a group, bots are not be able to send more than 20 messages per
  minute." Channels are assumed to inherit this.
- Bulk ceiling ~30 messages/second per bot — the tight limit is
  **per chat**, which is why the schema supports sharding.
- `file_unique_id` is documented as stable over time; `file_id` is
  **not** documented as permanent.
- The Bot API has **no `getMessage`** method.
- Vercel functions cap request bodies at approximately 4.5 MB.

**Throughput consequence:** at 4 MiB chunks into one chat, sustained
upload is ~80 MB/min (~1.3 MB/s). This is the defining performance
characteristic of the product, not an incidental detail. The UI must
set expectations, and uploads must be resumable.

**Telegram ToS:** using Telegram as general cloud storage is not
sanctioned, and bots doing bulk file storage may be limited or banned.
Telegram is therefore treated as a restore tier, never the only copy
of anything the product cannot rebuild.

## Architecture

```
Browser (Next.js 16 · React 19 · antd 6)
  /login              deep-link sign-in
  /drive/[[...path]]   file browser
  /s/[token]           public share view (no auth)

Route handlers (Vercel serverless)
  /api/auth/[...all]           Better Auth + Telegram plugin
  /api/telegram/webhook        bot updates; consumes login nonces
  /api/upload/init             create node + upload_session
  /api/upload/chunk            <=4 MiB in, one sendDocument out
  /api/upload/complete         finalize
  /api/files/[id]/chunk/[i]    one-chunk proxy (session or share token)
  /api/files/[id]/download     whole file, single-chunk files only

Neon Postgres (Drizzle)        all truth
Telegram private channel(s)    opaque chunk bytes
```

**Invariant: Telegram never holds truth.** Names, hierarchy, ownership,
and sharing are answered only from Postgres. Chunks carry enough
identity to rebuild the tree offline, but the tree is never read from
Telegram — the Bot API cannot read channel history, so this is a
correctness requirement rather than a preference.

## Data model

Better Auth generates `user`, `session`, `account`, and `verification`
via `npx auth@latest generate`. `user` gains `additionalFields`:
`telegramId` (unique), `telegramUsername`, `photoUrl`.

**`node`** — files and folders in one table, because every operation on
a drive is a tree operation.

- `id`, `ownerId`, `parentId` (self-FK, null = root)
- `kind` (`file` | `folder`), `name`, `mimeType`, `size`, `sha256`
- `status` (`pending` | `ready`) — a file is invisible until complete
- `createdAt`, `updatedAt`, `deletedAt` (trash)
- `encryption` (nullable jsonb) — reserved, keeps client-side
  encryption available without a migration
- Unique `(ownerId, parentId, name)` where `deletedAt is null`

**`chunk`**

- `nodeId`, `index`, `sizeBytes`
- `chatId`, `messageId` — **the durable pointer**
- `fileUniqueId` (stable), `fileId` (**cache only**, rebuildable via
  `copyMessage`, which returns a fresh `file_id`)
- Unique `(nodeId, index)`

**`storage_channel`** — `chatId`, `isActive`, `lastUsedAt`. Seeded with
one row. Sharding across channels later is inserts plus a round-robin
pick, not a migration.

**`upload_session`** — `nodeId`, `chunkSize`, `totalChunks`, `status`,
`expiresAt`. Received indices are derived from `chunk`, so resume needs
no extra bookkeeping.

**`share_link`** — `nodeId`, `token` (unique), `createdBy`,
`expiresAt?`, `passwordHash?`, `revokedAt?`, `downloadCount`.

The login nonce reuses Better Auth's `verification` table rather than
adding a table.

## Authentication

A custom Better Auth plugin. Telegram login is not OAuth2 — it is a
payload signed with HMAC-SHA256 keyed by `SHA256(bot_token)` — so no
built-in provider applies.

1. `POST telegram/start` — mint a 32-byte base64url nonce into
   `verification` with a 5-minute TTL; return
   `https://t.me/<bot>?start=<nonce>`.
2. User taps Start. Telegram delivers `/start <nonce>` to the webhook.
3. `POST /api/telegram/webhook` — verify the header
   `X-Telegram-Bot-Api-Secret-Token` against the `secret_token` given to
   `setWebhook`, look up the nonce, and bind `message.from.id` to it.
   Reply in-chat to confirm.
4. `GET telegram/status?nonce=` — polled by the login page. On a bound
   nonce, find-or-create the user by `telegramId`, create an `account`
   row with provider `telegram`, issue a Better Auth session, and
   consume the nonce.

Security requirements:

- The webhook secret check is **mandatory**. Without it, anyone who
  discovers the webhook URL can forge a login as any Telegram id. This
  is the highest-severity control in the system.
- Nonces are single-use, 5-minute TTL, deleted on consumption.
- `telegram/status` returns only `pending` | `ok` — never the Telegram
  id, so the endpoint cannot be used to probe nonces for account data.
- Rate-limit `start` and `status`.
- `nextCookies()` plugin for server-component session reads.

## Upload

Client computes SHA-256 while chunking, then:

1. `POST /api/upload/init` — `{name, size, mimeType, parentId}` creates
   a `pending` node plus an `upload_session`; returns the session and
   any already-received indices so a retry resumes.
2. `POST /api/upload/chunk?session&index` — raw body up to 4 MiB
   (4194304 B, under Vercel's ~4.5 MB cap and well under the 20 MB
   `getFile` ceiling, so the same chunk size serves both directions).
   The handler picks an active channel and issues one `sendDocument`.
3. `POST /api/upload/complete` — assert every index is present, then
   flip the node to `ready` with its final size and hash.

Concurrency is **1 in-flight chunk per destination chat** to respect the
one-message-per-second guidance. Telegram 429 responses carry
`retry_after`; the client honors it with exponential backoff rather than
retrying blindly. Interrupted uploads resume from `chunk` rows.

## Download

The browser must never see `api.telegram.org/file/bot<TOKEN>/…` — that
URL embeds the bot token, so redirecting to it would leak full bot
control. All bytes proxy through route handlers.

Streaming an entire large file through one invocation risks the function
duration limit, so `/api/files/[id]/chunk/[i]` proxies exactly one chunk
per request and the client reassembles:

- Single-chunk files (≤ 4 MiB) use `/api/files/[id]/download` directly.
- Multi-chunk files stream to disk via the File System Access API
  (`showSaveFilePicker`) where available.
- Otherwise, fall back to in-memory Blob assembly with an explicit
  size warning.

A Service Worker that synthesizes a streaming response would give native
download UX in every browser; it is **deferred** to a later slice.

## Sharing (v1)

`POST /api/files/[id]/share` issues a 128-bit base64url token with
optional expiry and optional password.

`/s/[token]` is a public server component: it validates revocation,
expiry, and password, then renders name, size, and a download action
that reuses the same chunk-proxy endpoints authorized by the token.

All authorization funnels through a single
`resolveAccess(nodeId, session | shareToken)` so session access and link
access cannot diverge. `downloadCount` increments once per download,
not once per chunk.

**v1 shares files only.** Folder sharing requires recursive
authorization and is a separate slice.

Accepted limitation: anyone who already fetched bytes through a link
keeps them. Revocation prevents future reads only.

## Build order

Each slice ships independently and is separately verifiable.

1. **Foundation** — Drizzle, Neon, migrations, `node` and
   `storage_channel` schema.
2. **Auth** — Better Auth, the Telegram plugin, webhook, login page,
   route protection.
3. **Upload** — chunked upload, resumability, the drive browser.
4. **Download** — chunk proxy and client reassembly.
5. **Share** — tokens, public page, `resolveAccess`.

## Out of scope for v1

Client-side encryption · folder sharing · per-user permissions and
"shared with me" · thumbnails and previews · full-text search · trash
auto-purge · multi-channel sharding (schema-ready, not wired) ·
self-hosted Bot API server · Service Worker downloads.
