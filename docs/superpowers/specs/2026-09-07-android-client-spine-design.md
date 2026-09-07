# Android client, slice 1: the spine

Date: 2026-09-07
Status: approved

## Why

v-drive works in a browser. The device that actually holds the photos is a
phone, and a browser on a phone cannot enumerate the camera roll, cannot tell
which shots are already backed up, and cannot upload while the screen is off.
That is the gap the Android client closes.

This spec covers only the *spine*: the smallest thing that proves an installed
APK can authenticate as a v-drive user and read that user's drive. Two later
slices build on it — the gallery (media permissions, MediaStore, backup-state
matching) and the backup engine (chunked upload, previews, background work).
Neither is designed here.

## The constraint that decides the architecture

The Telegram bot token owns the storage channel. Anything holding it can read
and delete every byte any user has stored, and an APK is not a secret — it can
be pulled off a device and unzipped. So the token stays on the server, and
every chunk of every upload must travel through `/api/upload/chunk`.

**The Next.js server is therefore a hard dependency of the Android app.** There
is no architecture in which the app keeps working while the server is down.
This is worth stating plainly because the alternative — a WebView wrapping the
existing web UI — was considered on the grounds that a native client would be
more self-sufficient. It would not be. What a native client actually buys is
the three things a WebView cannot do: enumerate MediaStore, run work in a
foreground service, and survive process death mid-upload.

## What already exists, and why that makes this cheap

The Telegram login in `lib/auth/telegram-plugin.ts` was built for a browser but
is not browser-shaped. It is:

1. `POST /api/auth/telegram/start` mints a nonce and returns a `t.me` deep link.
2. The user opens that link and taps Start; Telegram's webhook binds the nonce
   to their Telegram id.
3. `GET /api/auth/telegram/status?nonce=…` polls until bound, then consumes the
   nonce, creates a session, and sets the session cookie.

Nothing in that sequence needs a browser. Step 2 is an `ACTION_VIEW` intent and
step 3 is an HTTP GET whose `Set-Cookie` a native cookie jar stores as happily
as a browser does. **The server needs no new auth path, no token endpoint, and
no second credential type for the app.** The app is simply another HTTP client
holding a session cookie.

Similarly `lib/upload/browser-uploader.ts` is a serial slice → SHA-256 → POST
loop with `Retry-After` handling; it uses `File.slice` and `fetch` but no other
browser API, so slice 3 is a translation rather than a redesign. Not this
slice's work, but it is why the native path is the cheap path.

## Scope of this slice

### In

- One new web endpoint: `GET /api/files/manifest`.
- Kotlin HTTP layer: OkHttp client, cookie jar that survives process death,
  server-URL resolution.
- Telegram deep-link login, end to end, on device.
- Session restored on cold launch, so the second launch is not a second login.
- A drive screen that renders the manifest's file count. Proof of life.

### Out

- Any media access, permission prompt, or gallery. Slice 2.
- Any upload. Slice 3.
- Folder browsing. There is no screen for it yet, so `/api/files?parent=` is
  not built. See "Why the manifest and not a folder listing".
- Sign-out UI, account screen, theming, icons.

## Web: `GET /api/files/manifest`

```
GET /api/files/manifest?cursor=<uuid>

401 { "error": "unauthorized" }
400 { "error": "invalid-cursor" }
200 { "items": [{ "id", "name", "size", "sha256" }], "nextCursor": string|null }
```

Returns every file the caller owns, flat, across the whole tree:
`kind = 'file'` and `status = 'ready'` and `deleted_at is null`. Folders are
excluded because nothing is ever matched against a folder; pending nodes are
excluded for the reason `status` exists at all — a half-uploaded file is not a
backup.

`sha256` is typed non-null in the response even though `node.sha256` is a
nullable column. `finalise` in `app/api/upload/complete/repository.ts` writes
the hash in the same statement that flips `status` to `ready`, so a ready row
always has one. The repository asserts this rather than assuming it: a null
`sha256` on a ready row means the invariant broke, and the endpoint logs and
skips that row instead of emitting `null` into a field the client has typed as
non-null.

Pagination is a keyset on `id`: order by `id` ascending, take 1000, and return
the last id as `nextCursor` when a full page came back. Offset pagination would
let a concurrent upload shift rows across a page boundary and drop one; a
keyset cannot. `nextCursor` is null on the last page. A cursor that is not a
uuid is a 400, and a well-formed cursor pointing at nothing yields an empty
page — not an error, because a row can legitimately be deleted between pages.

Files, following the convention every other route in this repo uses:

- `app/api/files/manifest/repository.ts` — the drizzle query, nothing else.
- `app/api/files/manifest/route.ts` — session check, cursor validation, shape.
- `app/api/files/manifest/route.test.ts` — vitest, mocking `./repository` and
  `@/lib/auth/session` through `vi.hoisted`, as `preview/route.test.ts` does.

`lib/drive/list.ts` is left alone. Its `listChildren` answers "what is in this
folder", which is a different question with a different result shape, and
widening it to serve both would couple the drive UI to the app's needs.

### Why the manifest and not a folder listing

The app's first real question is "which of these local photos are already
backed up", and that is asked against everything the user has stored, not
against one folder. A flat manifest answers it in one call. A folder listing
would answer it only after walking the tree.

It also means slice 2 needs no web work at all: the matching logic consumes
this endpoint and nothing else. A folder-browsing endpoint gets built when
there is a screen that browses folders.

## Android

Single `:app` module. Packages under `in.binkgo.vdrive`:

### `net/`

**`ServerUrl`** resolves the base URL: a `BuildConfig` default (from a Gradle
property, so debug points at a dev machine and release at production) with a
DataStore override the app can set at runtime. The override exists so testing
against a tunnel or a LAN address does not need a rebuild.

**`PersistentCookieJar`** implements OkHttp's `CookieJar` over DataStore. This
is the component that must not be got wrong: OkHttp's default jar is
in-memory, so with it every cold launch is a fresh login. It persists cookie
name, value, domain, path, expiry, and the secure/httpOnly flags, drops expired
cookies on read, and is safe to touch from several threads because OkHttp calls
it from whichever thread is dispatching.

**`ApiClient`** builds the OkHttp client (the jar, timeouts, a `User-Agent`
identifying the app) and exposes typed calls. Every POST to a Better Auth
endpoint sends `content-type: application/json` with at least `{}` as the body.
This is not cosmetic: Better Auth rejects a POST without that media type with a
415, as CSRF hardening — the body is empty but the header is what stops the
request qualifying as "simple". `app/login/telegram-login.tsx` carries the same
note.

### `auth/`

**`TelegramLoginRepository`** — `start()` calls `/api/auth/telegram/start` and
returns the nonce and deep link. `poll(nonce)` is a `Flow` emitting
`Pending` / `Ok` / `Expired`, polling every 2 seconds and giving up after five
minutes to match `NONCE_TTL_MS`. The endpoint's own budget is 120 requests per
60 seconds, so a 2-second interval sits an order of magnitude inside it.
Cancellation stops the flow; a login abandoned by pressing back must not leave
a coroutine polling.

`Expired` is returned for both "never existed" and "timed out", because the
server deliberately conflates them so the endpoint cannot be used to probe
which nonces are live. The app must not invent a distinction the server refuses
to make.

**`SessionRepository`** — `current()` calls `GET /api/auth/get-session` and
returns the user or null. Called once on launch to choose the start
destination. The cookie jar makes this work without the app storing or parsing
a token itself; the session cookie is the only credential and OkHttp owns it.

### `ui/`

Jetpack Compose, added alongside the existing AppCompat activity rather than
replacing it. A gallery grid with per-tile state badges is a `LazyVerticalGrid`
in Compose versus a RecyclerView plus adapter plus view holder plus diff
callback in XML — so Compose is *less* UI code, which is what makes it the
right call for a slice that is deliberately not about UI.

**`ui/login/`** — a button, a waiting state, and the two error cases: the nonce
expired, and Telegram could not be opened. The deep link is fired with
`ACTION_VIEW`; if Telegram is not installed the `t.me` URL opens in a browser
and the flow still completes, so only `ActivityNotFoundException` (no browser
either) needs a message.

**`ui/drive/`** — renders the manifest's file count and total bytes. It exists
to prove the authenticated round trip, and slice 2 replaces it with the
gallery.

### Build configuration

Two things will fail quietly if they are not handled deliberately:

**Cleartext traffic.** `auth.advanced.useSecureCookies` is on when
`NODE_ENV=production`, which marks the session cookie `Secure`. OkHttp will
then refuse to send it over plain HTTP, and the failure looks like "logged in,
but every request is a 401" rather than like a TLS problem. Release builds must
use HTTPS. The debug build talking to a dev server over HTTP gets a
`network_security_config.xml` that permits cleartext *for that host only* — not
`usesCleartextTraffic="true"`, which would permit it everywhere and ship that
permission to release if anyone forgot to strip it.

**The Compose compiler plugin.** `org.jetbrains.kotlin.plugin.compose` has to
be added to `gradle/libs.versions.toml` and applied in `app/build.gradle.kts`.
AGP 9.3.2's built-in Kotlin support compiles `MainActivity.kt` today, but the
Compose plugin's compatibility with it is an assumption, not a known. Resolving
that plugin and getting one `@Composable` to compile is therefore the first
task of implementation, before any feature code is written — if the versions
fight, that changes the plan, and it is much cheaper to find out first.

New dependencies: OkHttp, kotlinx-serialization, kotlinx-coroutines, DataStore
(preferences), Compose BOM with material3 and activity-compose,
lifecycle-viewmodel-compose. Test-only: MockWebServer, kotlinx-coroutines-test,
Turbine.

## Data flow

```
cold launch
  └─ SessionRepository.current()      GET /api/auth/get-session
       ├─ user  → DriveScreen ─ GET /api/files/manifest → count
       └─ null  → LoginScreen
                    └─ start()        POST /api/auth/telegram/start  {}
                         └─ ACTION_VIEW  t.me/<bot>?start=<nonce>
                              └─ poll   GET /api/auth/telegram/status?nonce
                                   ├─ pending → keep polling (2s, ≤5min)
                                   ├─ expired → idle + notice
                                   └─ ok      → cookie in jar → DriveScreen
```

## Error handling

The app distinguishes four failures, because they need four different responses
from the user and collapsing them produces the "something went wrong" dead end:

| Failure | Surface | Recovery |
|---|---|---|
| No network / unreachable server | "Can't reach v-drive" + the URL in use | Retry; the URL is shown because a wrong override is the likely cause |
| 401 on a call that should be authenticated | Clear the jar, return to login | Session expired or was revoked server-side |
| Nonce expired | Notice on the login screen | Start again |
| 5xx | "v-drive is having trouble" | Retry with backoff |

A 401 clearing the cookie jar matters: a stale cookie that is sent and rejected
forever otherwise leaves the app permanently unable to log in again, with no
user-visible way out short of clearing app data.

## Testing

Everything below runs on the JVM. No emulator is needed for this slice, which
keeps the loop fast.

**Web** — `route.test.ts`, following the existing pattern: an anonymous caller
gets 401 before the repository is touched; an empty drive returns
`{ items: [], nextCursor: null }`; a full page returns the last id as
`nextCursor` and a partial page returns null; a malformed cursor is a 400; the
repository is asked only for the caller's own `ownerId`.

The exclusion of folders and pending nodes lives in the repository's SQL, so it
is asserted there rather than in the route test, whose repository is mocked.

**Android** — MockWebServer for everything that speaks HTTP:

- `TelegramLoginRepository`: pending → pending → ok emits two `Pending` then
  `Ok`; expired emits `Expired`; the flow stops on cancellation; the
  five-minute ceiling ends polling.
- `PersistentCookieJar`: a cookie saved, then read back from a *new* jar
  instance over the same DataStore, is returned intact — this is the
  process-death case, and a jar that passes only within one instance is the
  exact bug the test exists to catch. Expired cookies are not returned.
- `ApiClient`: a Better Auth POST carries `content-type: application/json`.
- `SessionRepository`: 200 yields a user, 401 yields null.

## Definition of done

- `pnpm test` and `npx tsc --noEmit` pass; `pnpm lint` clean.
- `./gradlew test` passes; `./gradlew assembleDebug` produces an APK.
- On a device or emulator against a running dev server: install, tap sign in,
  tap Start in Telegram, land on the drive screen with a plausible file count.
  Force-stop, relaunch, and land on the drive screen without logging in again.
