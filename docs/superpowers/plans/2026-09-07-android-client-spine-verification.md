# Verification — Android client spine

Plan: `docs/superpowers/plans/2026-09-07-android-client-spine.md`
Spec: `docs/superpowers/specs/2026-09-07-android-client-spine-design.md`
Ledger: `.superpowers/sdd/2026-09-07-android-client-spine/progress.md`
Branch: `feat/android-client-spine`, 6 code tasks (1–6), this document is Task 7.

This slice delivers the flat `GET /api/files/manifest` endpoint, the Android
HTTP and cookie layer, Telegram deep-link login on a real device, and session
restore across process death. It deliberately delivers no media access, no
gallery, and no upload — those are later slices.

## Environment used

- Host: Windows 11, Next.js dev server on port 3000 bound to `0.0.0.0`.
- Device: physical **I2301, Android 15**, attached over wireless adb. No
  emulator AVD exists on this machine.
- Toolchain: Gradle 9.5.0, AGP 9.3.2, Kotlin 2.2.10 (AGP's built-in support),
  JDK 25.0.2 from Android Studio's bundled JBR.
- Transport: **ngrok HTTPS tunnel** rather than a LAN address. See "Transport"
  below — this changed a step of the plan.

## Automated verification that WAS performed

- **`pnpm test`** — `Test Files 30 passed (30)`, `Tests 251 passed (251)`,
  vitest exit 0. Re-run directly in the controller session, independently of
  Task 1's report, which claimed the same numbers.
- **`npx tsc --noEmit`** and **`pnpm lint`** — clean, recorded in
  `task-1-report.md` Step 6.
- **`./gradlew :app:testDebugUnitTest`** — BUILD SUCCESSFUL, **33 tests**:
  6 `PersistentCookieJarTest`, 7 `ApiClientTest`, 3 `ServerUrlTest`,
  7 `TelegramLoginRepositoryTest`, 5 `SessionRepositoryTest`,
  4 `ManifestRepositoryTest`, plus the scaffold's `ExampleUnitTest`.
  Recorded in `task-6-report.md` with gradle's real exit status.
- **`./gradlew :app:assembleDebug`** — BUILD SUCCESSFUL, produced
  `android/app/build/outputs/apk/debug/app-debug.apk`.
- **Endpoint smoke test through the tunnel**, with an `okhttp/4.12.0`
  User-Agent, before installing anything:

  ```
  GET  /api/auth/get-session      → 200 application/json   null
  POST /api/auth/telegram/start   → 200 application/json   {"nonce":"…","url":"https://t.me/v1DriveBot?start=…","expiresAt":"…"}
  GET  /api/files/manifest        → 401 application/json   {"error":"unauthorized"}
  ```

  This mattered for a reason the plan did not anticipate: ngrok's free tier
  serves an HTML interstitial to browser-like clients, which would have
  reached the app as unparseable JSON. OkHttp's default User-Agent is not
  browser-like, so no interstitial appears and no
  `ngrok-skip-browser-warning` header was needed. The `get-session` result
  also confirms live what the spec asserts and the Kotlin depends on: an
  anonymous caller gets **200 with a `null` body**, not 401.

## On-device verification

### Step 3 — Sign in — PASS

Installed with
`./gradlew :app:installDebug -Pvdrive.serverUrl=https://<tunnel>.ngrok-free.app`
(BUILD SUCCESSFUL, "Installed on 1 device"), launched via adb, then the user
tapped **Continue with Telegram** and **Start** in the chat with
`@v1DriveBot`. The app landed on the drive screen. The user reported seeing a
file count and a byte figure, which is exactly what this slice's proof-of-life
screen renders.

### Step 4 — Session survives process death — PASS

The slice's highest-risk property, and the whole reason `PersistentCookieJar`
exists. Verified programmatically rather than by eye:

```
adb shell am force-stop in.binkgo.vdrive
adb shell monkey -p in.binkgo.vdrive -c android.intent.category.LAUNCHER 1
adb shell uiautomator dump  →  text="Signed in"
                               text="8 files · 1410802 bytes"
adb shell pidof in.binkgo.vdrive  →  4064   (a new process)
```

A fresh process reached the drive screen with **no sign-in prompt**. Had the
cookies lived only in OkHttp's default in-memory jar, this would have shown
the login screen instead.

### Step 5 — Unreachable server — PASS (observed, not staged)

This step was verified accidentally and more convincingly than a staged test
would have managed. Before the transport was fixed, the user ran an APK whose
compiled-in `DEFAULT_SERVER_URL` was `http://10.0.2.2:3000` — the emulator's
alias for the host loopback, which is unreachable from a physical device. The
app showed exactly what the spec's error table prescribes: "Can't reach
v-drive", the base URL in use, and a working Retry. Showing the URL turned out
to be the detail that made the root cause diagnosable at a glance.

No staged repeat was performed, because restarting the tunnel to break
connectivity would have rotated the ngrok URL and required a reinstall. The
`ApiClientTest` case "an unreachable server maps to Offline rather than
throwing" covers the same path in the unit suite.

## Deviations from the plan

**Transport — ngrok instead of a LAN address.** The plan's Step 2 assumed an
emulator reaching the host at `10.0.2.2`, with a `-Pvdrive.devHost` override
plus a hand-edited `network_security_config.xml` for a physical device. No
emulator exists here, and the LAN path would have meant loosening the debug
cleartext config. At the user's request an ngrok HTTPS tunnel was used
instead, which needs **no cleartext exemption at all** — so the debug
`network_security_config.xml` keeps its short host list
(`10.0.2.2`/`localhost`/`127.0.0.1`) rather than being widened. This is
strictly better than what the plan described.

`BETTER_AUTH_URL` was left at `http://localhost:3000`, unchanged. It does not
need to match the tunnel host: Better Auth's origin check only rejects on a
mismatching `Origin` header, and OkHttp sends none.

**Two defects found by the user rather than by this verification pass**, both
fixed in commit `99c4ccc`:

1. **No feedback while `/telegram/start` was in flight.** `signIn()` awaited
   the call without changing state, so the button was dead until it returned
   and read as a broken app. Fixed with an `AppUiState.Connecting` set before
   the round trip. This was a genuine gap in the plan — the spec's error table
   covered every failure but never the in-flight case.
2. **The debug manifest's `tools:replace` for `networkSecurityConfig`**, which
   had nothing to replace and emitted a merger warning on every debug build.
   This had already been logged as a deferred minor by Task 2's review.

Both were edited directly in the controller session rather than through a fix
dispatch, because the user was blocked at the time. That means they reached a
commit without a reviewer seeing them first, and they are in scope for the
final whole-branch review.

## Known limitations, carried forward

- **The compiled-in server URL is a rebuild per tunnel.** ngrok free rotates
  its URL on every restart, and `DEFAULT_SERVER_URL` is a `buildConfigField`,
  so each new tunnel currently needs a reinstall. `ServerUrl.resolve(override)`
  and its DataStore override already exist for exactly this, but nothing
  surfaces them yet. The agreed fix is a QR pairing flow — the web app renders
  a QR carrying the server URL only (no auth token, so no second
  authentication path), and the app scans it with ML Kit and stores it through
  that override. This needs its own spec and plan.
- **`SessionRepository.current()` conflates "offline" with "not signed in"**,
  since both yield null. On a cold launch with no connectivity the app shows
  the sign-in screen rather than "Can't reach v-drive". It self-corrects on the
  first tap, so it is cosmetic, but it does contradict the spirit of the spec's
  error table.
- **`DataStoreCookieStore` has no unit test** — it needs a real `Context`. Step
  4 above is what actually exercises it, and it passed.
