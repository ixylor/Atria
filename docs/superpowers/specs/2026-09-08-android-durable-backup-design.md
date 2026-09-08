# Android durable backup — Design

**Date:** 2026-09-08
**Status:** Approved for implementation planning
**Parent spec:** `2026-09-07-android-client-spine-design.md`

Moves the Android backup queue out of `GalleryViewModel`'s memory and
into a persisted queue drained by a WorkManager foreground worker, so
uploads survive process death and continue with the app closed. Also
diagnoses and fixes the gallery's scroll-position bug on relaunch,
because both defects are symptoms of the same thing: the app treats
"what I was doing" as view state rather than as durable state.

This is sub-project **A** of three. **B** (viewer overhaul, logo) and
**C** (albums tab, QR scan) are separate specs and are not covered here.

## Decisions

| Decision | Choice |
|---|---|
| Scheduler | WorkManager long-running `CoroutineWorker`, `androidx.work:work-runtime` 2.10.2 |
| Backgrounding | Foreground service, `dataSync` type, persistent progress notification |
| Queue storage | Preferences DataStore holding one serialized JSON list |
| Live progress | In-memory, never persisted — resume comes from the server, not from a saved fraction |
| Mid-file resume | Already free via `/api/upload/init` `receivedIndices`; no session state persisted |
| Failure model | Retryable vs terminal, replacing today's single `Failed` state |
| Queue ownership | `BackupQueue` becomes the single source of truth; the view model reads it |
| Upload concurrency | Unchanged — strictly one file, one chunk at a time |
| Deferred | Auto-queueing new photos, wifi-only/charging policy, per-item cancel, parallel chunks |

Room was rejected for the queue. It is the right shape for the data,
but it means adding KSP and a schema to store a few hundred rows
mutated once every few seconds, in an app whose existing persistence
sites are all Preferences DataStore (`net/ServerUrlStore.kt`,
`net/CookieStore.kt`). The upgrade path stays open if the queue ever
needs querying rather than reading whole.

A bare foreground `Service` was rejected because it means hand-rolling
reboot resume, crash restart, and network-constraint waiting — three
things WorkManager already gets right.

## Verified constraints

Checked in this repo and in the local Gradle cache, not from memory:

- **The server is already order- and concurrency-safe per chunk.**
  `/api/upload/chunk` takes `index` as an explicit query param and
  validates length with `expectedChunkLength`
  (`app/api/upload/chunk/route.ts`); `findChunk(nodeId, index)`
  dedupes; `insertChunk` is `onConflictDoNothing`. Nothing about the
  worker's ordering can corrupt a file.
- **Mid-file resume needs no client state.** `ChunkedUploader.begin()`
  posts to `/api/upload/init`, which resumes a pending node and returns
  `receivedIndices` (`backup/ChunkedUploader.kt`). A killed upload
  restarts at the chunk it reached. This is why a queue record can be
  just the media identity.
- **`AppGraph.api()` is a process-wide singleton** over one cookie jar
  (`AppGraph.kt`). The worker runs in the app's own process, so it
  shares the signed-in session with no extra plumbing — and must not
  construct its own client, or it would be anonymous.
- **`androidx.work:work-runtime:2.10.2` is present in the local Gradle
  cache.** `androidx.work:work-testing` is **not** — a worker test will
  need a network fetch on first build.
- **minSdk is 24, targetSdk 37** (`android/app/build.gradle.kts`),
  which is what makes the permission ladder below non-optional.
- `MediaStore` content URIs are what the queue stores; `ChunkedUploader`
  opens them through `ContentResolver` (`backup/ChunkedUploader.kt`),
  available to the worker from its application context.

## The two defects

### Backup forgets what it was doing

Confirmed and fully explained. `GalleryViewModel` holds the queue as a
private in-memory `ArrayDeque` and the per-item states as a plain
`StateFlow` map (`ui/gallery/GalleryViewModel.kt`). Neither is written
anywhere. Process death loses the queue entirely, and every in-flight
and failed item reverts to "not backed up".

The rest of this document is the fix.

### Gallery jumps to ~item 100 on relaunch

**Not diagnosed. This spec deliberately does not prescribe a fix.**

The obvious cause is already ruled out: `ui/gallery/GalleryScreen.kt`
uses `remember { LazyGridState() }` rather than `rememberSaveable`,
with a comment explaining that saving the offset is exactly what
produces a restore-jump. The jump happens anyway, so the cause is
elsewhere.

Two candidates worth instrumenting first:

1. `MainActivity.kt`'s `LaunchedEffect(state is AppUiState.Drive)` can
   re-fire `gallery.onPermissionResult(true)`, which calls `refresh()`.
   A refresh mid-scroll clears `media` underneath a grid that has
   already laid out.
2. `refresh()` clears `media` and `tiles` but leaves `loading`
   untouched (`ui/gallery/GalleryViewModel.kt`). An in-flight
   `loadMore` landing after a refresh hits the size guard and sets
   `loading = false`, dropping its page — and the prefetch
   `snapshotFlow` in `GalleryScreen.kt` can then re-trigger against a
   stale `totalItemsCount`.

The implementation plan must **reproduce the jump and instrument it
before changing anything**. A fix committed without a confirmed cause
is a guess, and the existing comment is proof that a plausible-sounding
guess was already wrong here once.

## Data model

`backup/BackupQueue.kt` — one Preferences DataStore file named
`backup_queue`, holding one string key whose value is a serialized
`List<QueueEntry>`.

```kotlin
@Serializable
data class QueueEntry(
    val mediaId: Long,          // MediaStore _ID, the identity everywhere else
    val uri: String,            // content:// URI, re-parsed on read
    val name: String,           // what /api/upload/init matches on
    val size: Long,             // ditto
    val mimeType: String,
    val status: QueueStatus,
    val attempts: Int = 0,
    val failureCode: String? = null,   // the server's own slug, when terminal
    val queuedAt: Long,                // epoch millis; preserves tap order
)

@Serializable
enum class QueueStatus { Queued, Uploading, Done, Failed }
```

Ordering is by `queuedAt`, because the user's tap order is the order
they expect things to happen in — the same reasoning that made today's
queue a list rather than a set.

`mediaId` is unique within the list. Queueing an item already present
in a non-terminal state is a no-op rather than a duplicate.

**Live progress is not in this record.** Persisting a 0f..1f fraction
would mean a DataStore write per 4 MiB chunk — 256 writes for a 1 GB
video — to store a number that is worthless after a restart anyway,
since resume is driven by the server's `receivedIndices`. Instead
`AppGraph` gains an in-memory `BackupProgress` holding
`StateFlow<Pair<Long, Float>?>` for the active item only. The view
model combines the persisted queue with this flow.

### Pruning

`Done` entries are retained so the profile tab can keep counting
completions, but they are not retained forever. `GalleryViewModel`
prunes them on a successful manifest load: any `Done` entry the fresh
`BackupIndex` confirms is deleted, because the server is now the one
asserting it. This keeps `BackupQueue` free of any knowledge of the
index.

## Failure model

Today every non-success collapses to `TileState.Failed(code)`, which
means a momentary loss of signal paints a permanent red badge on a
photo and asks the user to retry by hand. The queue splits this:

| Class | Codes | Behaviour |
|---|---|---|
| Retryable | `offline`, `unauthorized`, `storage-unavailable`, `rate-limited`, `retries-exhausted` | Entry returns to `Queued`, `attempts++`. The worker returns `Result.retry()` and WorkManager backs off. |
| Terminal | `cannot-read-file`, `file-shorter-than-declared`, `chunk-corrupt`, `chunk-size-mismatch`, `index-out-of-range`, name-validation slugs | Entry becomes `Failed`. Only these show a red badge, and only these are what "Retry failed" retries. |

`unauthorized` is deliberately retryable: it means the session lapsed,
not that the photo is unbackupable. The worker stops the run when it
sees one — there is no point draining a queue that will 401 on every
item — and the next run after a successful sign-in picks it up.

`UploadOutcome.AlreadyThere` stays what it is today: a success, folded
into the index, never an error.

## Components

| File | Role |
|---|---|
| `backup/BackupQueue.kt` | Persisted queue. `enqueue`, `nextQueued`, `markUploading`, `markDone`, `markRetryable`, `markFailed`, `pruneConfirmed`, and a `Flow<List<QueueEntry>>`. |
| `backup/BackupWorker.kt` | `CoroutineWorker`. Drains the queue through the existing `ChunkedUploader` and `PreviewMaker`, publishes foreground progress. |
| `backup/BackupNotifications.kt` | Notification channel and the progress/summary notifications. |
| `backup/BackupScheduler.kt` | Thin wrapper over `WorkManager.enqueueUniqueWork`, so callers never touch WorkManager directly. |

### `BackupWorker`

`doWork()` loops: take the oldest `Queued` entry, mark it `Uploading`,
run `ChunkedUploader.upload`, publish progress to `BackupProgress` and
to `setForeground`, then apply the outcome per the failure model. On an
empty queue it returns `Result.success()`.

`getForegroundInfo()` returns a `ForegroundInfo` with
`FOREGROUND_SERVICE_TYPE_DATA_SYNC` on API 34+.

Preview attachment stays exactly where it is in the current flow —
after the file is safe, best-effort, a logged non-event on failure. A
missing preview costs a placeholder tile, never a backup.

Enqueued as **unique work** under one name with
`ExistingWorkPolicy.KEEP`, which is what guarantees one backup run
process-wide. Constraint: `NetworkType.CONNECTED`.

### Changes to existing files

- **`GalleryViewModel`** loses `queue`, `worker`, and `drain()`.
  `backUp()` becomes "enqueue, then ask `BackupScheduler` to run".
  `tiles` becomes derived from `BackupQueue`'s flow combined with
  `BackupProgress`, not privately held. `retryFailed()` re-queues
  terminal failures. This is the change that makes resume real: while
  the view model keeps its own copy of the truth, there are two truths.
- **`GalleryState.stateOf`** keeps its current signature and precedence
  (queue state wins over index), so `GalleryScreen`, `MediaViewer` and
  `ProfileScreen` need no changes to how they read status.
- **`AppGraph`** gains `BackupProgress` and `BackupQueue` accessors,
  matching the existing lazy-singleton idiom.
- **`AndroidManifest.xml`** gains `FOREGROUND_SERVICE` (API 28+),
  `FOREGROUND_SERVICE_DATA_SYNC` (API 34+), and `POST_NOTIFICATIONS`
  (API 33+).
- **`MainActivity`** requests `POST_NOTIFICATIONS` on API 33+ at the
  point the user first queues a backup, rather than at launch — asking
  for a notification permission before there is anything to notify
  about is how permissions get denied.

## Platform limits worth stating

Android 15 caps `dataSync` foreground services at roughly six hours per
24-hour period. A first-run backup of a large library will hit it. The
worker must therefore treat being stopped mid-run as normal: the queue
is already durable and resume is already free, so the recovery path is
the same one process death uses. What this rules out is promising the
user an unattended 40 GB backup in one go, and the UI must not imply
one.

On API 24-25 there is no notification channel to create; channel setup
is guarded on API 26+.

## Testing

Matching the existing JVM-test pattern (`ApiClientTest`,
`ManifestRepositoryTest`, `PersistentCookieJarTest`):

- `BackupQueueTest` — round-trips through serialization, preserves tap
  order, treats a re-enqueue of a live entry as a no-op, prunes only
  confirmed `Done` entries, and applies each status transition.
- `BackupOutcomeTest` — the retryable/terminal classification, written
  as a pure function over outcome codes so it needs no Android context.
- `BackupWorkerTest` — against `MockWebServer`, as the uploader tests
  already do. Needs `androidx.work:work-testing`, which is not in the
  local Gradle cache.
- The scroll-position fix gets whatever regression test the diagnosis
  turns out to support. It cannot be specified before the cause is
  known.

## Out of scope

Auto-queueing newly-taken photos, wifi-only and charging policies,
per-item cancel, and parallel chunk uploads. The last was investigated
and deferred deliberately: the server is already safe for it
(`onConflictDoNothing`, explicit `index`), but throughput is bounded by
Telegram's roughly one message per second per chat against a single
storage channel (`lib/upload/channel.ts`, `lib/upload/rules.ts`), so
the honest next step there is measurement plus more storage channels,
not client concurrency.
