# Verification — Previews, downloads, and background uploads

Plan: `docs/superpowers/plans/2026-09-07-previews-downloads-and-background-uploads.md`
Spec: `docs/superpowers/specs/2026-09-07-previews-downloads-and-background-uploads-design.md`
Ledger: `.superpowers/sdd/2026-09-07-previews-downloads-and-background-uploads/progress.md`
Branch: `feat/previews-downloads-background-uploads`, 14 code tasks (1–14), this document is Task 15.

This slice delivers browser-generated preview thumbnails, a byte-serving
download proxy, a background upload queue that survives client-side
navigation, and a Google Photos-style media grid as the default `/drive`
view.

## Automated verification that WAS performed

All of the following were re-run directly in this session against the tip of
the branch (commit `4a8408f`, the same commit `task-14-report.md` verified)
and agreed with the task reports:

- **`pnpm test`** — `Test Files 28 passed (28)`, `Tests 238 passed (238)`.
  Matches `task-14-report.md`'s recorded final count exactly.
- **`npx tsc --noEmit`** — clean, no output. Recorded by every task report
  from Task 1 through Task 14; last confirmed in `task-14-report.md` Step 6b.
- **`pnpm lint`** — clean, no output. Recorded in the same reports; last
  confirmed in `task-14-report.md` Step 6c.
- **`antd lint ./app --format json`** — `{"issues": [], "skippedFiles": [],
  "partial": false, "summary": {"total": 0, "deprecated": 0, "a11y": 0,
  "usage": 0, "performance": 0, "skipped": 0}}`. Recorded in
  `task-14-report.md` Step 6d (and in Tasks 5 and 11, after Task 11's fix
  round made a controlled-`fileList` warning go clean — see Controller
  rulings below).
- **`pnpm build`** — quoted verbatim from `task-14-report.md` Step 6e, the
  last build this slice ran (this task's brief forbids re-running it):

  ```
  ▲ Next.js 16.3.4 (Turbopack)
  ✓ Running next.config.ts took 99ms
  ✓ Compiled successfully in 15.9s
  ✓ Finished TypeScript in 10.8s
  ✓ Generating static pages using 11 workers (9/9) in 947ms

  Route (app)
  ┌ ƒ /
  ├ ○ /_not-found
  ├ ƒ /api/auth/[...all]
  ├ ƒ /api/files/[id]/chunk/[index]
  ├ ƒ /api/files/[id]/preview
  ├ ƒ /api/telegram/webhook
  ├ ƒ /api/upload/chunk
  ├ ƒ /api/upload/complete
  ├ ƒ /api/upload/init
  ├ ƒ /api/upload/preview
  ├ ƒ /drive
  └ ƒ /login
  ```

  All routes this slice added or touched
  (`/api/files/[id]/chunk/[index]`, `/api/files/[id]/preview`,
  `/api/upload/preview`) are present in the manifest.

This session ran `pnpm test` once (see above) to confirm the headline
number before writing it down; it did not re-run `tsc`, `lint`, `antd lint`,
or `build` — those are quoted from `task-14-report.md`, which this task's
brief treats as authoritative and explicitly forbids re-running (`pnpm
build`) or duplicating without need.

## Test-count progression

Baseline before Task 1: **132 tests, 15 files** (`progress.md`, header line).
Each task's contribution, taken from that task's own report and cross-checked
against the ledger's `Progress` section:

| Task | What it added | Tests after | Files after | Source |
|---|---|---|---|---|
| 1 | Telegram read primitives (`getFile`, `downloadFileBytes`, `forwardMessage`, `deleteMessage`) | 137 | 15 | task-1-report.md |
| 2 | Shared byte reader (`fetchStoredBytes`) | 144 | 16 | task-2-report.md |
| 3 | Chunk download proxy route | 156 | 17 | task-3-report.md |
| 4 | Browser downloader (`downloadFile`, `saveBlob`) | 163 | 18 | task-4-report.md |
| 5 | Download button on the file table | 165 | 18 | task-5-report.md |
| 6 | `preview` table + preview constants | 171 | 18 | task-6-report.md |
| 7 | `POST /api/upload/preview` route | 184 | 19 | task-7-report.md |
| 8 | `GET /api/files/[id]/preview` route | 191 | 20 | task-8-report.md |
| 9 | Upload queue reducer + messages | 207 | 22 | task-9-report.md |
| 10 | Browser preview generation (`generatePreview`) | 215 | 23 | task-10-report.md |
| 11 | Queue provider, tray, slimmed upload panel | 218 | 24 | task-11-report.md |
| 12 | `preview` wired into `DriveEntry` / `lib/drive/list` | 222 | 25 | task-12-report.md |
| 13 | Media grid + tile-kind logic | 235 | 27 | task-13-report.md |
| 14 | Grid wired as the default `/drive` view | 238 | 28 | task-14-report.md |

Final count (238/28) was independently re-confirmed by this session's own
`pnpm test` run above.

## Database

Migration `drizzle/0003_massive_exiles.sql` (generated in Task 6) was
**generated and applied** to the live Neon database. Per `progress.md`'s
Task 6 entry, the controller **independently verified this by direct
query** against `information_schema` / `pg_constraint` — not by trusting a
migration tool's success message:

- Table `preview` exists with all 10 columns.
- `file_id` is nullable (`YES`); every other column is `NOT NULL`.
- Constraint `preview_node_id_unique` (unique) is present.
- Constraint `preview_node_id_node_id_fk` (foreign key) is present.
- `drizzle.__drizzle_migrations` holds 4 rows.
- The controller also read `0003_massive_exiles.sql` itself and confirmed
  it is create-only: its one `ALTER` adds the new table's own foreign key
  and touches no pre-existing table.

This is the only database-state claim in this document backed by a direct
query rather than a tool's exit code, and it is called out here for that
reason.

## NOT VERIFIED — requires a human with a browser

**This is the most important section in this document.** No agent in this
run — across all 15 tasks — had a browser, a live Telegram bot token, an
admin-configured storage channel, or an interactive session. Every manual
gate below was explicitly skipped rather than faked, per the ledger's Task 5
ruling: *"reporting an unrun check as passed is the one failure mode that
makes the whole verification record worthless."*

**None of the following were performed. None should be assumed to pass.**
They are consolidated here from `task-5-report.md` (Step 9), `task-11-report.md`
(Step 10), and `task-14-report.md` (Step 7) into one ordered checklist for a
human to work through.

### Stage 1 — downloads (from task-5-report.md)

1. Run `pnpm dev`, sign in.
2. Upload a small file (well under 4 MiB) and a file larger than 4 MiB (to
   exercise multi-chunk reassembly on the way back out).
3. Click "Download" on each from the file table.
4. Confirm the downloaded bytes are byte-identical to the originals —
   compare `sha256sum` / `Get-FileHash` on both the original and the
   downloaded file. **Proves:** the chunk proxy and in-memory reassembly do
   not corrupt bytes.
5. Open the browser's Network tab during both downloads and confirm no
   request goes to `api.telegram.org` directly. **Proves:** the bot token
   never reaches the browser and the app's own `/api/files/.../chunk/...`
   routes are the only path to stored bytes — the entire point of the
   proxy.
6. Optionally, upload/download a file large enough to trigger the
   `LARGE_DOWNLOAD_WARN_BYTES` (100 MB) confirmation modal and confirm it
   appears, and "Download anyway" proceeds. **Proves:** the one code path
   that unit tests (Node environment, no DOM) structurally cannot exercise.

### Stage 3 — background uploads (from task-11-report.md, 7 scenarios)

7. Drop three files at once — tray appears, files upload one at a time, in
   order. **Proves:** the queue serializes uploads as designed.
8. Mid-upload, navigate to `/` and back to `/drive` — the upload keeps
   going and the tray stays mounted/visible. **Proves:** the queue survives
   client-side navigation, the slice's core promise.
9. Cancel a queued file and a mid-upload (in-flight) file — both land as
   `canceled`, and the queue moves on to the next item. **Proves:** abort
   plumbing actually reaches the in-flight `fetch`.
10. Re-drop a canceled file — verify via the Network tab that
    already-uploaded chunk indices are not re-sent, rather than restarting
    from byte 0. **Proves:** `/api/upload/init`'s resume-by-re-drop
    contract actually works end to end, not just at the route-handler
    level.
11. Drop the same filename twice to force `name-taken` — the row shows the
    `name-taken` error copy and offers Retry. **Proves:** the error-message
    mapping (Task 9) reaches the tray correctly.
12. Drop a JPEG, a PNG, an MP4, and a PDF — confirm in the Network tab that
    `POST /api/upload/preview` fires for the first three and not the PDF,
    and that the `preview` table ends up with three rows with sane
    width/height. **Proves:** the one thing this document cannot otherwise
    claim — that canvas-generated previews actually reach storage with
    correct dimensions for real image and video files. No agent in this run
    uploaded a real photo, video, or PDF and inspected the resulting
    `preview` rows; there is no observed `width`/`height`/`size_bytes` triple
    to quote here, and none should be assumed.
13. Reload the tab mid-upload and confirm the browser shows its native
    "leave site?" warning. **Proves:** the `beforeunload` guard is wired to
    a real browser event, not just to `isActive` state in tests.

### Stage 4 — the media grid (from task-14-report.md, 6 scenarios)

14. Grid renders by default on `/drive` — photos and videos show their
    preview images as tiles; PDFs and other files show named placeholder
    tiles with a working Download button. **Proves:** the grid-first wiring
    and placeholder fallback both work against real data, not mocks.
15. List toggle works and shows the table — clicking "List" shows
    `FileTable` (SHA-256, exact MIME types, sortable columns, its own
    Download action); clicking "Grid" switches back. **Proves:** the
    Segmented toggle's click handling, which cannot be driven without a DOM.
16. New upload appears in the grid — upload a photo; after the debounced
    refresh (~800ms) its tile appears with a preview visible. **Proves:**
    the queue's `router.refresh()` debounce actually surfaces new rows.
17. PDF upload works — appears as a placeholder tile; Download returns the
    original bytes unchanged. **Proves:** non-previewable files are never
    silently dropped from the grid.
18. Lazy preview loading — open a folder with many photos, watch the
    Network tab, confirm preview requests fire only as tiles enter the
    viewport. **Proves:** whatever lazy-loading mechanism the grid uses
    behaves under real scroll, not just in a snapshot render.
19. Responsive layout — narrow the browser to mobile width; grid tiles
    reflow without horizontal scroll; the Segmented toggle and
    SignOutButton stay accessible. **Proves:** the flex/grid layout choices
    hold up outside the fixed-width JSDOM-less test render.

**Also not verified in this run, as a consequence of the above being
skipped:** the largest file actually uploaded and downloaded end to end in
*this* slice, and its chunk count. (The previous slice's live verification —
documented in `docs/superpowers/plans/2026-09-07-upload-and-metadata.md`,
"Task 10 verified live" — did exercise a live 4 MiB + 1000 B, two-chunk file
and a 105,715 B JPEG through the real UI, but that was before previews,
downloads, or the queue existed, and none of that testing re-ran under this
slice's code.) No photo/video/PDF was uploaded through a real browser in
this slice's own testing, so there is no stored `preview` row's
`width`/`height`/`size_bytes` to quote here — see scenario 12 above.

## What is NOT tested automatically, and why

Vitest here runs with `environment: "node"` (`vitest.config.ts:11`) — no
DOM, no jsdom. This is a deliberate, standing decision (noted again in
`progress.md`'s Task 10 internal-consistency row: "matches the Global
Constraint against adding jsdom") and it means the following genuinely
cannot be unit-tested in this repo as configured:

- **Canvas/video preview encoding** — `generatePreview`'s `createImageBitmap`
  / `<video>` seek / `canvas.toBlob` pipeline needs a real browser. Mocking
  `canvas` would only assert the mock was called, not that a real image
  produces a correctly-sized JPEG.
- **The upload tray's interactions** — drag-drop, cancel, retry, the native
  `beforeunload` prompt, and the debounced `router.refresh()` all require a
  DOM and real browser events.
- **The grid/list toggle's click behaviour** — `Segmented`'s `onChange`
  firing from an actual click.

This is exactly why the pure logic was deliberately extracted and is what
the 238 automated tests actually cover: `previewKindFor`, `fitWithin`,
`tileKindFor`, `fileFamilyFor`, and the entire `queueReducer` (Task 9) are
plain functions with no DOM dependency, tested directly. The browser-only
glue around them (Tasks 10, 11, 13, 14) is what remains in the NOT VERIFIED
checklist above.

## Deferred minor findings

Gathered from `progress.md`'s per-task `minor (deferred)` lines, so the next
slice inherits them instead of rediscovering them:

- **Task 1** — `lib/db/schema/drive.ts:77`, a block comment left
  un-rewrapped after the `copyMessage` correction. Cosmetic; no max-len rule
  configured.
- **Task 2** — `fetch-bytes.ts`'s `isLostFileId` treats *any* non-429
  `TelegramError` as a lost `file_id`, so an unrelated 400 also triggers a
  forward/delete/persist cycle before surfacing as a generic
  `StoredBytesUnavailableError`. Plan-mandated; the original cause still
  reaches logs via the route's `console.error` and the wrapped `cause`.
- **Task 3** — `route.test.ts`'s "index beyond chunk count" case mocks
  `loadChunkPointer` to ignore the index, so in production that 400 branch
  is defense-in-depth rather than a commonly-hit path (a real out-of-range
  index finds no chunk row and 404s first). Not a bug.
- **Task 4** — `browser-downloader.ts:219` casts `parts as BlobPart[]`
  though `Uint8Array[]` is already assignable — redundant assertion.
- **Task 4** — parity gap with the upload sibling: `browser-uploader` fires
  one `onProgress` for a zero-chunk file so a caller isn't stuck at 0%;
  `downloadFile` fires none for an empty file. Not spec-mandated, untested
  either way.
- **Task 5** — `download-button.tsx`'s `MESSAGES` is `Record<string,
  string>` rather than keyed to `DownloadFailedError`'s code union, so a
  future unhandled code silently falls through to the generic message.
- **Task 6** — `task-6-report.md:34` asserts
  `getTableConfig().uniqueConstraints` stays empty for a column-level
  `.unique()`, which isn't reconciled against
  `storage_channel_chat_id_unique` appearing populated in the same diff's
  Drizzle snapshot. Different code paths, so probably not a contradiction —
  a report-accuracy gap, not a code defect. The shipped test correctly uses
  `column.isUnique`.
- **Task 7** — `route.test.ts` lacks explicit dimension cases for `""`,
  `"abc"`, and a fractional `"1.5"` — the `pixelCount` guard was verified
  correct by inspection for all of them; a coverage gap, not a behaviour
  gap.
- **Task 7** — `route.ts` collapses two distinct 409 reasons (wrong kind vs.
  wrong status) into one `node-not-previewable` code. The brief only
  required 409; separate codes would debug better.
- **Task 8** — the 429/`retry_after` branch is implemented but untested in
  this route's own suite (the identical branch *is* tested in the sibling
  chunk route).
- **Task 8** — builds its 401/404 responses as inline literals rather than
  the sibling's `notFound()` factory. Stylistic only; no instance is reused
  here, so the single-use-`Response` hazard (see Controller rulings) does
  not arise.
- **Task 11** — `upload-queue-reducer`'s `canceled` case applies
  unconditionally with no guard against overwriting a fresher status.
  Latent fragility only — not reachable through the shipped UI (see the
  disproved cancel→retry race below). Worth hardening if a non-tray caller
  of `retry()` is ever added.
- **Task 11** — the queue context's `api` object is recreated on every
  `progress` dispatch (`useMemo` depends on `state.items`), so the tray and
  every `Row` re-render on each chunk tick. Correctness is unaffected;
  splitting the context or coarsening progress updates would reduce churn.
- **Task 12** — `lib/drive/list.test.ts` asserts `leftJoin` was called once
  but not *with what* — a join to the wrong table that still returned a
  chain object would pass. Mitigated in practice because the mocked `db`
  exposes only `select`, so any second real query throws.
- **Task 13** — `FAMILY_ICONS` is a module-level `Record` holding JSX
  elements, so each family's icon element is instantiated once and shares
  identity across tiles. Harmless with stateless icons; worth revisiting if
  an icon ever becomes stateful.

## Controller rulings

Gathered from `progress.md`. Two are genuine bugs the plan itself mandated;
one is a self-reported defect that a later review disproved.

- **Task 3 — the single-use `Response` reused for every 404 (real bug,
  fixed).** The plan's own code reused a module-level `Response` constant
  for every 404, which throws `"Body is unusable"` after the first body
  read — a `Response` body is a single-use stream. The reviewer reproduced
  it directly in Node. Fixed to a `notFound()` factory, and the plan text
  itself (line 884) was patched so no later task copies the pattern. *Why
  it stands: the spec requires all three 404 paths to answer identically,
  which the bug destroyed; plan authorship doesn't make a bug correct.*
- **Task 9 — `toEqual` instead of `toBe` (real bug, fixed).** The brief's
  own test used `toEqual(state)`, which cannot detect a shallow-copy
  regression of the referential-equality property the brief itself demands.
  Fixed to `.toBe(state)` plus `.items` identity. The implementer proved the
  fix load-bearing by temporarily breaking `patch()` and observing an
  `"Object.is equality"` failure, then restoring it. A type-level `never`
  exhaustiveness guard was added alongside it.
- **Task 11 — the cancel→retry race: reported as real, then disproved.**
  The implementer's original report described `cancel(id)` dispatching
  `canceled` synchronously while the worker's `catch` block later also
  dispatches `canceled` asynchronously, and flagged that a `retry(id)` in
  that narrow window could be stomped. The reviewer traced reachability and
  found `retry(id)` is only ever invoked from the tray's `Row`, gated on
  `item.status === "error"` — an item that was just `cancel()`-ed is
  `"canceled"`, never `"error"`, so the Retry button never renders in the
  window described. **There is no UI path that reaches the race.** The
  report was corrected in place rather than left standing; no code changed.
  The reducer's unconditional `canceled` case is recorded above as latent
  fragility, not a live defect.
- **Task 5 — manual browser gates cannot be performed by any agent in this
  run.** Ruling that shaped this entire document: rather than block or fake
  Task 5's, Task 11's, and Task 14's manual gates, they were collected into
  one consolidated human checklist for Task 15 (this document) instead. No
  task was marked verified on the basis of an unperformed gate.
- **Task 6 — "was the migration really applied?"** Verified independently
  by the controller via direct query, not trust in a tool's success
  message. See the Database section above.
- **Task 5 — `App.useApp().modal.confirm` replacing the brief's static
  `Modal.confirm`.** Verified by the reviewer against installed antd 6.6.2
  type definitions; static `Modal.confirm` doesn't consume React context in
  v6, so this was necessary for correct theme/locale behaviour, not
  optional polish.
- **Task 11 — the antd-lint controlled-`fileList` warning silenced with a
  documented no-op `onChange`, not real list-tracking state.** The CLI has
  no inline-suppression mechanism; adding real list state would duplicate
  the queue and reintroduce the drift the tray exists to prevent.
- **Task 13 — `fileFamilyFor` is correct where the plan's own Interfaces
  block said `previewKindFor`.** The plan text was stale; importing the
  unused symbol would have failed lint. Cosmetic-only mismatch, caught
  before it became a real one.

## Files changed by this task

- `README.md` — added the four feature notes named in the brief.
- `docs/superpowers/plans/2026-09-07-previews-downloads-and-background-uploads-verification.md`
  — this document (new).

Not staged: `app/globals.css` (pre-existing, unrelated user work) and
anything under `.superpowers/` (gitignored scratch).
