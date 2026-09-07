# Previews, downloads, and background uploads — Design

**Date:** 2026-09-07
**Status:** Approved for implementation planning
**Parent spec:** `2026-09-07-telegram-drive-design.md`

Turns `/drive` from a table into a Google Photos-style media grid, and
moves upload out of the page into a background queue that survives
navigation. Delivers the parent spec's **Download** slice as a
prerequisite, because a grid cannot show a tile until bytes can come
back out of Telegram.

## Decisions

| Decision | Choice |
|---|---|
| Preview bytes | Generated in the browser at upload time, ≤ 100 KB JPEG, stored as one Telegram message |
| Preview coverage | Images (`createImageBitmap`) and video (canvas frame grab); everything else gets a placeholder tile |
| Undecodable media | Normal outcome, not an error — becomes a placeholder tile |
| Upload backgrounding | Survives client-side navigation; a reload stops it and resumes by re-dropping the file |
| Upload concurrency | Strictly one file at a time |
| Main page | One grid with mixed tiles; `FileTable` retained behind a grid/list toggle |
| Non-previewable files | Shown as placeholder tiles with a working download button, never filtered out |
| Download transport | Serial chunk proxy + in-memory Blob assembly |
| Deferred | File System Access streaming, Service Worker downloads, second preview size, view-preference persistence |

The alternative to browser-generated previews was proxying originals
into every tile. Rejected: a page of 4 MB photos would pull tens of
megabytes through Telegram on every load, and multi-chunk files would
have to be fully reassembled in JavaScript before they could render at
all. Telegram's own thumbnails were also rejected — they require
sending media as photo/video rather than as documents, which would let
Telegram re-encode bytes and break the byte-identical guarantee the
upload slice verified.

## Verified constraints

Checked in this repo and in the installed docs, not from memory:

- Private folders (`app/_components/`) opt a folder and all subfolders
  out of routing —
  `node_modules/next/dist/docs/01-app/01-getting-started/02-project-structure.md`.
- antd 6 ships `Segmented` with `value` / `onChange` / `options` /
  `block` (`antd info Segmented`).
- `sendDocument` already sets `disable_content_type_detection` so
  Telegram cannot transcode stored bytes
  (`lib/telegram/client.ts:79`).
- `uploadFile` already accepts an `AbortSignal` and already uploads
  chunks serially (`lib/upload/browser-uploader.ts:88`).
- `/api/upload/init` already returns `receivedIndices`, so re-dropping
  an interrupted file resumes (`lib/upload/contracts.ts:17`).
- `listChildren` is the only query the drive UI reads
  (`lib/drive/list.ts:21`).

**Resolved (was an open question).** Verified against the Bot API
method schema:

- `copyMessage` returns **`MessageId`**, not `Message` — so it cannot
  yield a fresh `file_id`. `forwardMessage` returns the full
  **`Message`** and can. The `chunk.fileId` comment in
  `lib/db/schema/drive.ts` is wrong and this slice corrects it.
- More importantly, **`file_id` is not the thing that expires.** It is
  the download link: *"It is guaranteed that the link will be valid for
  at least 1 hour. When the link expires, a new one can be requested by
  calling getFile again."* So `file_path` is never persisted, and the
  documented recovery for the common case is simply another `getFile` —
  no message forwarding at all.
- `getFile` caps downloads at **20 MB**, comfortably above both a 4 MiB
  chunk and a 100 KB preview.

The forward-based refresh therefore survives only as the cold fallback
for a `file_id` Telegram no longer recognizes: `forwardMessage` the
durable `(chat_id, message_id)` into the same storage chat, read the
fresh `file_id` off the returned `Message`, persist it, delete the
forwarded copy, and retry once. This is why `(chat_id, message_id)`
must stay the durable pointer.

## Data model

One new table. `node` is left alone: it describes the tree, and preview
storage is not tree data.

```
preview
  id              uuid pk
  node_id         uuid not null unique -> node(id) on delete cascade
  chat_id         text not null
  message_id      bigint not null
  file_unique_id  text not null
  file_id         text                  -- cache only, rebuildable
  size_bytes      integer not null
  width           integer not null
  height          integer not null
  created_at      timestamptz not null default now()
```

Same shape and same reasoning as `chunk`: `chat_id` + `message_id` is
the durable pointer, `file_id` is a rebuildable cache and must never be
the only way back to the bytes.

`unique(node_id)` makes the upload route an upsert, so a retried
preview send is free rather than a duplicate row.

**Rejected: a sentinel `chunk` row** (e.g. `chunk_index = -1`).
`/api/upload/complete` asserts that every index `0..n-1` is present and
`/api/upload/init` returns `receivedIndices` from the same table; a
sentinel row would corrupt both.

**Rejected: nullable columns on `node`.** Six nullable columns for a
1:1 side concern, and no room for a second preview size later without
another migration.

## Preview generation

`app/_components/preview.ts` — `generatePreview(file): Promise<Blob | null>`.

1. Dispatch on MIME family. `image/*` decodes with
   `createImageBitmap`. `video/*` loads the file into a muted,
   `preload="metadata"` `<video>`, seeks to `min(1s, duration/2)`,
   waits for `seeked`, and draws the element to a canvas. Anything else
   returns `null` immediately.
2. Draw to a canvas capped at 512 px on the long edge, preserving
   aspect ratio.
3. Encode JPEG at quality 0.8; if the blob exceeds 100 KB, re-encode
   at 0.6, then 0.4. Return `null` if it is still over — better no
   preview than a preview that fails the route's cap.
4. Return `null` on any decode error, seek timeout (cap at ~5 s), or
   zero-dimension result.

`null` is a first-class result meaning "this file gets a placeholder
tile". It covers three cases identically and deliberately: not media,
media the browser cannot decode (HEIC, exotic codecs), and files
uploaded before this feature existed.

Video frame-grabbing needs the element attached to a document to seek
reliably in some browsers; if so, attach it off-screen and always
revoke the object URL in a `finally`.

## Routes

### `POST /api/upload/preview?node=<uuid>`

Raw JPEG body. Rejects a body over 100 KB, a node the session does not
own, a node that is not `kind = 'file'`, and a node whose status is not
`ready`. Picks a channel with the existing `pickStorageChannel`, issues
one `sendDocument` with `disable_content_type_detection`, then upserts
the `preview` row on `node_id`.

Width and height travel as query params (`w`, `h`) — the server cannot
learn them from an opaque body it never decodes, and it must not decode
untrusted image data.

**Called after `/api/upload/complete` returns, never before.** A
preview that fails to generate or fails to send must never be able to
make a file un-uploadable. The queue treats a preview failure as a
logged non-event: the file is uploaded and the tile is a placeholder.

### `GET /api/files/[id]/preview`

Owner-authorized. Resolves the `preview` row, fetches the bytes, and
responds with `content-type: image/jpeg` and
`cache-control: private, max-age=3600`. 404 when there is no preview
row — the grid never requests one for an entry whose listing said
`preview` was `null`, so a 404 here means stale client state, not a
normal path.

### `GET /api/files/[id]/chunk/[i]`

Owner-authorized. Validates `i` against the node's expected chunk
count, fetches the chunk bytes, and verifies them against the stored
per-chunk `sha256` before responding. A mismatch is a 502, not a
silent pass-through: the whole reason `chunk.sha256` exists is so a
download can verify each piece independently.

The browser must never see `api.telegram.org/file/bot<TOKEN>/…` — that
URL embeds the bot token. All bytes proxy through these handlers. This
is inherited from the parent spec and is not negotiable.

### `lib/telegram/fetch-bytes.ts`

The one place bytes come out of Telegram, shared by both GET routes:
`getFile` with the stored `file_id`, download from the returned
`file_path`, return an `ArrayBuffer`. `file_path` is never persisted —
the link expires after about an hour and the documented recovery is
another `getFile`, so caching it would only add a stale path to debug.

If `getFile` itself rejects the `file_id`, fall back to the durable
pointer exactly once: `forwardMessage` `(chat_id, message_id)` into the
same chat, take the fresh `file_id` off the returned `Message`, persist
it, `deleteMessage` the forwarded copy, and retry. The caller supplies
a `persistFileId` callback so this module stays free of table
knowledge — `chunk` and `preview` both use it.

Never log the download URL: it embeds the bot token.

## Background upload manager

Lives in `app/_components/`, mounted in `app/layout.tsx` inside
`<AntdRegistry>`, wrapping `{children}`. That placement is what makes
uploads survive navigation: React keeps the provider mounted while the
page below it swaps.

### `upload-queue-provider.tsx`

Owns the queue and runs it. One item:

```ts
type UploadItem = {
  id: string            // client-generated, not the node id
  file: File
  name: string
  size: number
  parentId: string | null
  status: "queued" | "uploading" | "previewing" | "done" | "error" | "canceled"
  uploadedBytes: number
  errorCode?: string
  nodeId?: string
}
```

Context exposes `enqueue(files, parentId)`, `cancel(id)`,
`retry(id)`, `clearFinished()`, and the item list.

The worker is **strictly serial** — one file at a time — for the same
reason `uploadFile` uploads chunks serially: one storage channel, one
message per second. Parallel files would only earn 429s.

Per item: `uploadFile` with an `AbortController` (cancel), then
`generatePreview`, then `POST /api/upload/preview` if the preview is
non-null. Errors map through the existing message table, moved out of
`upload-panel.tsx` so the tray and the panel cannot drift apart.

`router.refresh()` on completion, **debounced to a single trailing
call**. The listing is a server-component read, so only the server can
produce a new row — but firing a refresh per file would mean fifty
refreshes for a fifty-file drop.

A `beforeunload` handler warns while the queue is active. It does not
lose data: stored chunks stay in the database and re-dropping the same
file resumes from `receivedIndices`.

### `upload-tray.tsx`

Floating card, bottom-right, fixed position. Renders `null` when the
queue is empty. Collapsible to a one-line summary ("Uploading 3 of
12"); expanded shows a row per file with name, progress, and cancel,
plus retry on a failed row. Presentation only — reads context, calls
context, holds no transport logic.

### `app/drive/upload-panel.tsx`

Shrinks to a dropzone that calls `enqueue()`. All transport, progress,
and error state leaves it.

## Grid

### `listChildren`

Gains a `left join` on `preview`, returning
`preview: { width: number; height: number } | null` on each
`DriveEntry`. One extra join on a query that already exists — no
second query, no N+1. `null` is the whole tile-kind signal.

### `app/drive/media-grid.tsx`

CSS grid of square tiles, Tailwind v4 per the repo's existing styling.
Three tile kinds:

- **Media tile** — `<img src="/api/files/{id}/preview" loading="lazy">`
  with `object-fit: cover`. `loading="lazy"` is load-bearing: a folder
  of 200 photos would otherwise issue 200 Telegram round-trips on
  mount. Name on hover; video tiles carry a play badge.
- **Placeholder tile** — type icon from the MIME family, name, size,
  and a download button. This is the answer for files that cannot be
  previewed: shown, never hidden, always actionable.
- **Folder tile** — same grid, visually distinct, so the tree does not
  vanish when the view becomes visual.

### View toggle

antd `Segmented` in the drive header switches grid/list. `FileTable` is
retained as the list view — it is the only place SHA-256, exact MIME
type, and sortable columns are visible, and it was built and verified
in the upload slice. Choice is local state; persistence is a preference
feature, not this slice.

## Download

`lib/download/browser-downloader.ts` — `downloadFile(node, options)`:

1. Compute the chunk count with the shared `totalChunksFor(node.size)`.
   `CHUNK_SIZE` is fixed and not configurable, so no manifest endpoint
   is needed and there is no second source of truth for chunk count.
2. Fetch `/api/files/[id]/chunk/[i]` for `i` in order, serially (same
   rate-limit reason as upload).
3. Hash the bytes as they arrive and check the final digest against
   `node.sha256`, which the listing already supplies. Per-chunk
   verification happens server-side in the chunk route; the client's
   job is the end-to-end check that the reassembly itself was correct.
4. Assemble a `Blob`, hand it to a temporary object-URL anchor, revoke
   the URL.

Above 100 MB, confirm with the user first: Blob assembly holds the
whole file in memory. The File System Access streaming path and the
Service Worker path both remain deferred, exactly as the parent spec
deferred them.

## Error handling

| Failure | Behavior |
|---|---|
| Preview generation returns `null` | Placeholder tile. Not surfaced as an error. |
| `POST /api/upload/preview` fails | Logged; item still reaches `done`. File is uploaded, tile is a placeholder. |
| `GET .../preview` 404 | Broken-image state on the tile only. |
| Chunk SHA-256 mismatch (server) | 502 with a `chunk-corrupt` code. |
| Whole-file SHA-256 mismatch after reassembly | Discard the Blob, report a corrupt download rather than saving bad bytes. |
| `getFile` rejects the `file_id` | One forward-based refresh and retry, then a 502. |
| Download link expired mid-request | Not a special case — `file_path` is fetched fresh on every request. |
| No active storage channel | Existing 503 path, unchanged. |
| Upload canceled mid-file | Item marked `canceled`; stored chunks remain and resume on re-drop. |

## Testing

Vitest is already configured and every route in the upload slice has a
`route.test.ts` beside it; the new routes follow that.

- `app/api/upload/preview/route.test.ts` — ownership, the 100 KB cap,
  non-ready nodes, upsert idempotency.
- `app/api/files/[id]/preview/route.test.ts` — ownership, missing-row
  404, cache header.
- `app/api/files/[id]/chunk/[i]/route.test.ts` — ownership, index
  bounds, SHA-256 mismatch → 502.
- `lib/telegram/fetch-bytes.test.ts` — the refresh-and-retry-once path,
  and that no log line contains the bot token.
- Queue reducer tests — status transitions, cancel, retry, and that the
  refresh is debounced to one call for a multi-file batch.
- `preview.ts` — the pure parts only: `previewKindFor(mimeType)` and
  `fitWithin(width, height, max)`.
- `media-grid.test.tsx` — tile kind selection from `preview` and
  `kind`, via `renderToStaticMarkup`.

**Constraint on the last two, worth stating plainly:** Vitest here runs
`environment: "node"` with no jsdom, and component tests render through
`renderToStaticMarkup` (`app/drive/file-table.test.tsx`). There is no
`HTMLCanvasElement`, no `createImageBitmap`, and no click simulation.
So canvas encoding and tray interaction are **verified manually in the
browser**, not unit-tested; mocking a canvas would assert only that the
mock was called. The compensating design choice is to push every
decision that *can* be pure into a pure function — kind dispatch,
dimension fitting, the queue reducer — and leave the untestable layer
as thin glue. Adding jsdom is a deliberate, separate decision, not
something this slice should smuggle in.

## Build order

Each stage is separately verifiable.

1. **`fetch-bytes` + chunk proxy + download client.** Ends with: an
   uploaded file can be downloaded back, byte-identical, verified by
   hash. Unblocks everything visual.
2. **`preview` table + upload/serve preview routes.** Ends with: a
   preview pushed by hand is served over HTTP.
3. **Preview generation + queue provider + tray.** Ends with: dropping
   files uploads them in the background with previews, and navigation
   does not interrupt it.
4. **Grid + view toggle.** Ends with: `/drive` is a media grid with
   working placeholder tiles.

Stage 2 depends only on stage 1's `fetch-bytes`. Stage 3 is
independent of stages 1 and 2 except for the preview route it calls,
which is why it sits third rather than first.

## Out of scope

Second preview size · re-generating previews for files uploaded before
this slice · File System Access streaming downloads · Service Worker
downloads · in-grid lightbox / full-size viewer · video playback ·
persisted view preference · resuming uploads automatically across a
page reload · server-side preview generation · sharing (still the
parent spec's next slice).
