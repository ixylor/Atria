# Android Client Spine Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An installed debug APK signs in through Telegram, keeps its session across a force-stop, and reads the signed-in user's file manifest from the Next.js server.

**Architecture:** The Android app is another HTTP client against the existing Next.js API — the Telegram bot token never leaves the server. The existing Better Auth Telegram login (nonce → `t.me` deep link → poll for a session cookie) is reproduced natively with an `ACTION_VIEW` intent and an OkHttp `CookieJar` that persists across process death. One new server endpoint, `GET /api/files/manifest`, returns the user's files flat so a later slice can match them against the camera roll.

**Tech Stack:** Next.js 16 / drizzle / vitest on the server. Kotlin, AGP 9.3.2, Gradle 9.5.0, Jetpack Compose, OkHttp, kotlinx-serialization, kotlinx-coroutines, DataStore, MockWebServer + Turbine for tests.

**Spec:** `docs/superpowers/specs/2026-09-07-android-client-spine-design.md`

## Global Constraints

- Package manager for the web side is **pnpm**. Never run `npm install` in the repo root.
- Android module is `:app`, namespace and applicationId `in.binkgo.vdrive`, minSdk 24, targetSdk/compileSdk 37.
- `in` is a Kotlin keyword, so the package declaration must be written with backticks — `` package `in`.binkgo.vdrive `` — in every new Kotlin file, and so must every import of a symbol from it.
- Every POST to a Better Auth endpoint MUST send `content-type: application/json` with at least `{}` as the body. Better Auth answers 415 otherwise; this is deliberate CSRF hardening, not a bug to work around.
- `GET /api/auth/get-session` answers **200 with a JSON `null` body** when there is no session — it does not answer 401. Any code that reads it must treat a null or empty body as "not signed in".
- Login polling interval is 2000 ms; the ceiling is 5 minutes, matching `NONCE_TTL_MS` in `lib/auth/telegram-plugin.ts`. The server's own budget for `/telegram/status` is 120 requests per 60 s.
- Manifest page size is 1000 rows. Pagination is a keyset on `node.id`, never an offset.
- `usesCleartextTraffic="true"` is forbidden. Cleartext for the dev host is granted by a scoped `network_security_config.xml` on the debug build only.
- Server-side files follow the existing route convention: `repository.ts` holds the drizzle query, `route.ts` holds the session check and response shape, `route.test.ts` mocks `./repository` and `@/lib/auth/session` via `vi.hoisted`.
- Do **not** use `sed -i` to edit files in this repo. It corrupted a document during planning by injecting NUL bytes. Use the editing tools.
- Web verification commands: `pnpm test`, `npx tsc --noEmit`, `pnpm lint`.
- Android verification commands, run from `android/`: `./gradlew :app:testDebugUnitTest`, `./gradlew :app:assembleDebug`.

---

### Task 1: `GET /api/files/manifest`

The server endpoint the app reads. No Android task depends on this task's *code*, but every later task depends on its response shape.

**Files:**
- Create: `app/api/files/manifest/repository.ts`
- Create: `app/api/files/manifest/route.ts`
- Test: `app/api/files/manifest/route.test.ts`

**Interfaces:**
- Consumes: `getApiSession` from `@/lib/auth/session`; `node` from `@/lib/db/schema`; `db` from `@/lib/db`.
- Produces: `GET /api/files/manifest?cursor=<uuid>` answering
  `{ items: { id: string, name: string, size: number, sha256: string }[], nextCursor: string | null }`,
  `401 { error: "unauthorized" }`, `400 { error: "invalid-cursor" }`.
  Exported symbols: `MANIFEST_PAGE_SIZE` (number, 1000) and `listManifestPage(ownerId, cursor)` plus type `ManifestRow` from `repository.ts`; types `ManifestEntry` and `ManifestPage` from `route.ts`.

- [ ] **Step 1: Write the failing test**

Create `app/api/files/manifest/route.test.ts`:

```ts
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listManifestPage } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  listManifestPage: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("./repository", () => ({ listManifestPage, MANIFEST_PAGE_SIZE: 1000 }))

const { GET } = await import("./route")
const { MANIFEST_PAGE_SIZE } = await import("./repository")

function request(query = "") {
  return new Request(`http://localhost:3000/api/files/manifest${query}`)
}

function row(index: number) {
  const suffix = String(index).padStart(12, "0")
  return {
    id: `aaaaaaaa-bbbb-4ccc-8ddd-${suffix}`,
    name: `IMG_${index}.jpg`,
    size: 1024 + index,
    sha256: "a".repeat(64),
  }
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listManifestPage.mockResolvedValue([])
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/files/manifest", () => {
  it("refuses an anonymous caller before touching the database", async () => {
    getApiSession.mockResolvedValue(null)

    const response = await GET(request())

    expect(response.status).toBe(401)
    await expect(response.json()).resolves.toEqual({ error: "unauthorized" })
    expect(listManifestPage).not.toHaveBeenCalled()
  })

  it("returns an empty page for a drive with no files", async () => {
    const response = await GET(request())

    expect(response.status).toBe(200)
    await expect(response.json()).resolves.toEqual({ items: [], nextCursor: null })
  })

  it("queries only the caller's own rows, from the start when no cursor is given", async () => {
    await GET(request())

    expect(listManifestPage).toHaveBeenCalledWith("user-1", null)
  })

  it("passes a well-formed cursor through to the repository", async () => {
    const cursor = "aaaaaaaa-bbbb-4ccc-8ddd-000000000007"

    await GET(request(`?cursor=${cursor}`))

    expect(listManifestPage).toHaveBeenCalledWith("user-1", cursor)
  })

  it("rejects a cursor that is not a uuid without querying", async () => {
    const response = await GET(request("?cursor=not-a-uuid"))

    expect(response.status).toBe(400)
    await expect(response.json()).resolves.toEqual({ error: "invalid-cursor" })
    expect(listManifestPage).not.toHaveBeenCalled()
  })

  it("reports the last id as nextCursor when a full page came back", async () => {
    const rows = Array.from({ length: MANIFEST_PAGE_SIZE }, (_, i) => row(i))
    listManifestPage.mockResolvedValue(rows)

    const body = await (await GET(request())).json()

    expect(body.items).toHaveLength(MANIFEST_PAGE_SIZE)
    expect(body.nextCursor).toBe(rows[MANIFEST_PAGE_SIZE - 1].id)
  })

  it("reports no nextCursor when a partial page came back", async () => {
    listManifestPage.mockResolvedValue([row(0), row(1)])

    const body = await (await GET(request())).json()

    expect(body.items).toHaveLength(2)
    expect(body.nextCursor).toBeNull()
  })

  // A ready row always has a hash — `finalise` writes it in the same statement
  // that sets status='ready'. If one somehow does not, emitting null into a
  // field the Android client has typed as non-null would crash the client, so
  // the row is dropped instead.
  it("drops a ready row with no hash rather than emitting null", async () => {
    listManifestPage.mockResolvedValue([{ ...row(0), sha256: null }, row(1)])

    const body = await (await GET(request())).json()

    expect(body.items).toEqual([
      { id: row(1).id, name: row(1).name, size: row(1).size, sha256: "a".repeat(64) },
    ])
  })

  // The cursor has to come from the raw page, not from the filtered items: if
  // the final row of a full page were dropped for a null hash, deriving the
  // cursor from `items` would re-request the same page forever.
  it("derives nextCursor from the raw page even when its last row was dropped", async () => {
    const rows = Array.from({ length: MANIFEST_PAGE_SIZE }, (_, i) => row(i))
    const last = rows[MANIFEST_PAGE_SIZE - 1]
    rows[MANIFEST_PAGE_SIZE - 1] = { ...last, sha256: null as unknown as string }
    listManifestPage.mockResolvedValue(rows)

    const body = await (await GET(request())).json()

    expect(body.items).toHaveLength(MANIFEST_PAGE_SIZE - 1)
    expect(body.nextCursor).toBe(last.id)
  })
})
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `pnpm vitest run app/api/files/manifest/route.test.ts`
Expected: FAIL — the module `./route` does not exist.

- [ ] **Step 3: Write the repository**

Create `app/api/files/manifest/repository.ts`:

```ts
import { and, asc, eq, gt, isNull } from "drizzle-orm"
import { db } from "@/lib/db"
import { node } from "@/lib/db/schema"

/**
 * Big enough that a typical drive is one round trip, small enough that a
 * response stays a few hundred kilobytes. Changing it changes nothing but the
 * request count — a keyset cursor makes the page size a free parameter.
 */
export const MANIFEST_PAGE_SIZE = 1000

export type ManifestRow = {
  id: string
  name: string
  size: number
  sha256: string | null
}

/**
 * One keyset page of the owner's files, flat across the whole tree.
 *
 * Keyset rather than offset: a concurrent upload inserting a row before the
 * cursor shifts every later offset by one, which silently drops a row from a
 * paged read. `id > cursor` cannot skip.
 *
 * Folders are excluded because nothing is ever matched against a folder, and
 * pending nodes because a half-uploaded file is not a backup — which is the
 * whole reason `status` exists.
 */
export async function listManifestPage(
  ownerId: string,
  cursor: string | null,
): Promise<ManifestRow[]> {
  return db
    .select({
      id: node.id,
      name: node.name,
      size: node.size,
      sha256: node.sha256,
    })
    .from(node)
    .where(
      and(
        eq(node.ownerId, ownerId),
        eq(node.kind, "file"),
        eq(node.status, "ready"),
        isNull(node.deletedAt),
        ...(cursor === null ? [] : [gt(node.id, cursor)]),
      ),
    )
    .orderBy(asc(node.id))
    .limit(MANIFEST_PAGE_SIZE)
}
```

- [ ] **Step 4: Write the route**

Create `app/api/files/manifest/route.ts`:

```ts
import { getApiSession } from "@/lib/auth/session"
import { listManifestPage, MANIFEST_PAGE_SIZE, type ManifestRow } from "./repository"

export const runtime = "nodejs"

export type ManifestEntry = {
  id: string
  name: string
  size: number
  sha256: string
}

export type ManifestPage = {
  items: ManifestEntry[]
  nextCursor: string | null
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

function hashed(row: ManifestRow): row is ManifestRow & { sha256: string } {
  if (row.sha256 === null) {
    // A ready node with no hash means `finalise` did not run to completion.
    // Worth a log line: it is a data-integrity fault, not a client error.
    console.error(`[files/manifest] ready node ${row.id} has no sha256`)
    return false
  }
  return true
}

/**
 * Every file the caller owns, flat. The Android client matches the camera roll
 * against this, which is a question about the whole drive rather than about one
 * folder — so this is a flat manifest and not a sibling of `listChildren`.
 */
export async function GET(request: Request): Promise<Response> {
  const session = await getApiSession(request)
  if (!session) return Response.json({ error: "unauthorized" }, { status: 401 })

  const cursor = new URL(request.url).searchParams.get("cursor")
  // A well-formed cursor pointing at a deleted row is fine — it yields an empty
  // page. Only a malformed one is a client error.
  if (cursor !== null && !UUID.test(cursor)) {
    return Response.json({ error: "invalid-cursor" }, { status: 400 })
  }

  const rows = await listManifestPage(session.user.id, cursor)

  // From `rows`, not from `items`: a dropped last row would otherwise make the
  // client request the same page forever.
  const nextCursor = rows.length === MANIFEST_PAGE_SIZE ? rows[rows.length - 1].id : null

  return Response.json({
    items: rows.filter(hashed).map(({ id, name, size, sha256 }) => ({ id, name, size, sha256 })),
    nextCursor,
  } satisfies ManifestPage)
}
```

- [ ] **Step 5: Run the test to verify it passes**

Run: `pnpm vitest run app/api/files/manifest/route.test.ts`
Expected: PASS, 9 tests.

- [ ] **Step 6: Verify the whole web suite and types**

Run: `pnpm test && npx tsc --noEmit && pnpm lint`
Expected: all pass. If `tsc` reports missing `PageProps`/`LayoutProps` globals, run `pnpm build` once first — Next generates those into `.next/types`, and a cold clone typechecks only after a build.

- [ ] **Step 7: Commit**

```bash
git add app/api/files/manifest
git commit -m "Add a flat file manifest endpoint for the Android client"
```

---

### Task 2: Android build configuration

Compose and the networking stack have to resolve against AGP 9.3.2 before any feature code is worth writing. This task's deliverable is a debug APK containing one `@Composable`.

**Files:**
- Modify: `android/gradle/libs.versions.toml`
- Modify: `android/app/build.gradle.kts`
- Modify: `android/app/src/main/AndroidManifest.xml`
- Modify: `android/app/src/main/java/in/binkgo/vdrive/MainActivity.kt`
- Create: `android/app/src/debug/res/xml/network_security_config.xml`
- Create: `android/app/src/debug/AndroidManifest.xml`
- Delete: `android/app/src/main/res/layout/activity_main.xml`

**Interfaces:**
- Consumes: nothing.
- Produces: `BuildConfig.DEFAULT_SERVER_URL` (String) and `BuildConfig.DEV_HOST` (String); a Compose-enabled `:app` module; `MainActivity` hosting Compose content.

- [ ] **Step 1: Discover the Kotlin version AGP bundles**

AGP 9 ships built-in Kotlin support, and `org.jetbrains.kotlin.plugin.compose` must be applied at a version matching that Kotlin. Find it:

Run from `android/`: `./gradlew :app:dependencies --configuration debugCompileClasspath | grep -i "kotlin-stdlib"`

Record the `org.jetbrains.kotlin:kotlin-stdlib:<version>` that appears — call it `KOTLIN_VERSION` below. If that yields nothing, try `./gradlew buildEnvironment | grep -i kotlin`.

- [ ] **Step 2: Declare versions and libraries**

Edit `android/gradle/libs.versions.toml`. Add to `[versions]`, using the version discovered in Step 1 for `kotlin`:

```toml
kotlin = "KOTLIN_VERSION_FROM_STEP_1"
composeBom = "2024.09.00"
activityCompose = "1.9.2"
lifecycle = "2.8.6"
okhttp = "4.12.0"
serialization = "1.7.3"
coroutines = "1.9.0"
datastore = "1.1.1"
turbine = "1.1.0"
```

Add to `[libraries]`:

```toml
androidx-activity-compose = { group = "androidx.activity", name = "activity-compose", version.ref = "activityCompose" }
androidx-compose-bom = { group = "androidx.compose", name = "compose-bom", version.ref = "composeBom" }
androidx-compose-material3 = { group = "androidx.compose.material3", name = "material3" }
androidx-compose-ui = { group = "androidx.compose.ui", name = "ui" }
androidx-compose-ui-tooling = { group = "androidx.compose.ui", name = "ui-tooling" }
androidx-compose-ui-tooling-preview = { group = "androidx.compose.ui", name = "ui-tooling-preview" }
androidx-lifecycle-viewmodel-compose = { group = "androidx.lifecycle", name = "lifecycle-viewmodel-compose", version.ref = "lifecycle" }
androidx-datastore-preferences = { group = "androidx.datastore", name = "datastore-preferences", version.ref = "datastore" }
kotlinx-coroutines-android = { group = "org.jetbrains.kotlinx", name = "kotlinx-coroutines-android", version.ref = "coroutines" }
kotlinx-coroutines-test = { group = "org.jetbrains.kotlinx", name = "kotlinx-coroutines-test", version.ref = "coroutines" }
kotlinx-serialization-json = { group = "org.jetbrains.kotlinx", name = "kotlinx-serialization-json", version.ref = "serialization" }
okhttp = { group = "com.squareup.okhttp3", name = "okhttp", version.ref = "okhttp" }
okhttp-mockwebserver = { group = "com.squareup.okhttp3", name = "mockwebserver", version.ref = "okhttp" }
turbine = { group = "app.cash.turbine", name = "turbine", version.ref = "turbine" }
```

Add to `[plugins]`:

```toml
kotlin-compose = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
```

- [ ] **Step 3: Apply the plugins and dependencies**

Edit `android/app/build.gradle.kts`. Change the `plugins` block to:

```kotlin
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}
```

Inside `android { defaultConfig { ... } }`, add the two BuildConfig fields. `DEV_HOST` is read by the debug network-security config and must stay in sync with `DEFAULT_SERVER_URL` for debug builds:

```kotlin
        buildConfigField(
            "String",
            "DEFAULT_SERVER_URL",
            "\"${project.findProperty("vdrive.serverUrl") ?: "http://10.0.2.2:3000"}\"",
        )
        buildConfigField(
            "String",
            "DEV_HOST",
            "\"${project.findProperty("vdrive.devHost") ?: "10.0.2.2"}\"",
        )
```

`10.0.2.2` is the emulator's alias for the host machine's loopback, so an emulator reaches `next dev` on the host with no configuration. On a physical device, override it:
`./gradlew assembleDebug -Pvdrive.serverUrl=http://192.168.1.20:3000 -Pvdrive.devHost=192.168.1.20`

Inside `android { ... }`, add:

```kotlin
    buildFeatures {
        compose = true
        buildConfig = true
    }
```

Replace the `dependencies` block with:

```kotlin
dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.turbine)

    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
```

`appcompat`, `material`, and `constraintlayout` are dropped: the activity becomes a `ComponentActivity` with Compose content, so nothing references them, and keeping them would ship two UI toolkits in the APK. Leave their entries in `libs.versions.toml` — removing them is churn, and slice 2 may want `material` again.

- [ ] **Step 4: Grant cleartext to the dev host, debug only**

Create `android/app/src/debug/res/xml/network_security_config.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<!--
  Debug builds talk to `next dev` over plain HTTP. This grants cleartext to
  those hosts only, rather than setting usesCleartextTraffic="true", which
  would grant it everywhere and ship in release if anyone forgot to strip it.
-->
<network-security-config>
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">10.0.2.2</domain>
        <domain includeSubdomains="false">localhost</domain>
        <domain includeSubdomains="false">127.0.0.1</domain>
    </domain-config>
</network-security-config>
```

Create `android/app/src/debug/AndroidManifest.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">
    <application
        android:networkSecurityConfig="@xml/network_security_config"
        tools:replace="android:networkSecurityConfig" />
</manifest>
```

A physical device on a LAN address needs that address added to the `domain-config` above, alongside the `-Pvdrive.devHost` override.

- [ ] **Step 5: Add the INTERNET permission**

Edit `android/app/src/main/AndroidManifest.xml`. Add this line directly above the `<application>` element:

```xml
    <uses-permission android:name="android.permission.INTERNET" />
```

Leave everything else in the manifest as it is. `Theme.VDrive` already inherits `Theme.Material3.DayNight.NoActionBar`, which is a fine Compose host.

- [ ] **Step 6: Convert MainActivity to Compose**

Replace `android/app/src/main/java/in/binkgo/vdrive/MainActivity.kt` entirely:

```kotlin
package `in`.binkgo.vdrive

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface { Placeholder() }
            }
        }
    }
}

@Composable
private fun Placeholder() {
    Text("v-drive")
}
```

Then delete the now-unreferenced layout: `rm android/app/src/main/res/layout/activity_main.xml`

- [ ] **Step 7: Verify the build**

Run from `android/`: `./gradlew :app:assembleDebug`
Expected: BUILD SUCCESSFUL, and `app/build/outputs/apk/debug/app-debug.apk` exists.

If the Compose plugin fails to resolve or reports a Kotlin version mismatch, stop relying on AGP's built-in Kotlin: add `kotlin-android = { id = "org.jetbrains.kotlin.android", version.ref = "kotlin" }` to `[plugins]`, apply it as the first alias in the `plugins` block, and set `kotlin` in `[versions]` to a version the Compose plugin publishes — try `2.0.21`, then `2.1.0`. Report which combination worked; every later task assumes Compose compiles.

- [ ] **Step 8: Verify the unit-test task still runs**

Run from `android/`: `./gradlew :app:testDebugUnitTest`
Expected: BUILD SUCCESSFUL. The scaffold's `ExampleUnitTest` passes; there is nothing else yet.

- [ ] **Step 9: Commit**

```bash
git add android/gradle/libs.versions.toml android/app/build.gradle.kts \
  android/app/src/main/AndroidManifest.xml android/app/src/debug \
  android/app/src/main/java/in/binkgo/vdrive/MainActivity.kt
git rm android/app/src/main/res/layout/activity_main.xml
git commit -m "Set up Compose and the networking stack in the Android module"
```

---

### Task 3: `PersistentCookieJar`

The component that decides whether the second launch is a second login. OkHttp's default jar is in-memory, so without this the app forgets its session every time the process dies.

**Files:**
- Create: `android/app/src/main/java/in/binkgo/vdrive/net/CookieStore.kt`
- Create: `android/app/src/main/java/in/binkgo/vdrive/net/PersistentCookieJar.kt`
- Test: `android/app/src/test/java/in/binkgo/vdrive/net/PersistentCookieJarTest.kt`

**Interfaces:**
- Consumes: `okhttp3.CookieJar`, `okhttp3.Cookie`, `okhttp3.HttpUrl`.
- Produces:
  - `interface CookieStore { fun load(): String?; fun save(json: String) }`
  - `class DataStoreCookieStore(context: Context) : CookieStore`
  - `class PersistentCookieJar(store: CookieStore) : CookieJar`, plus `fun clear()`

- [ ] **Step 1: Write the failing test**

Create `android/app/src/test/java/in/binkgo/vdrive/net/PersistentCookieJarTest.kt`:

```kotlin
package `in`.binkgo.vdrive.net

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stands in for DataStore. Sharing one instance between two jars is the point:
 * it reproduces process death, where the jar's memory is gone but the bytes are
 * not.
 */
private class FakeCookieStore : CookieStore {
    var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

private val URL = "https://drive.example.com/api/files/manifest".toHttpUrl()

private fun sessionCookie(
    name: String = "better-auth.session_token",
    value: String = "abc123",
    expiresAt: Long = Long.MAX_VALUE,
): Cookie =
    Cookie.Builder()
        .name(name)
        .value(value)
        .domain("drive.example.com")
        .path("/")
        .expiresAt(expiresAt)
        .secure()
        .httpOnly()
        .build()

class PersistentCookieJarTest {
    @Test
    fun `returns a cookie it was just given`() {
        val jar = PersistentCookieJar(FakeCookieStore())

        jar.saveFromResponse(URL, listOf(sessionCookie()))

        assertEquals(listOf("better-auth.session_token"), jar.loadForRequest(URL).map { it.name })
    }

    // The process-death case. A jar that passes the test above but fails this
    // one is exactly the in-memory bug this class exists to prevent.
    @Test
    fun `a fresh jar over the same store still has the cookie`() {
        val store = FakeCookieStore()
        PersistentCookieJar(store).saveFromResponse(URL, listOf(sessionCookie()))

        val revived = PersistentCookieJar(store).loadForRequest(URL)

        assertEquals(1, revived.size)
        assertEquals("better-auth.session_token", revived[0].name)
        assertEquals("abc123", revived[0].value)
        assertTrue(revived[0].secure)
        assertTrue(revived[0].httpOnly)
    }

    @Test
    fun `does not return an expired cookie`() {
        val jar = PersistentCookieJar(FakeCookieStore())

        jar.saveFromResponse(URL, listOf(sessionCookie(expiresAt = System.currentTimeMillis() - 1)))

        assertEquals(emptyList<Cookie>(), jar.loadForRequest(URL))
    }

    @Test
    fun `does not return a cookie for a different domain`() {
        val jar = PersistentCookieJar(FakeCookieStore())
        jar.saveFromResponse(URL, listOf(sessionCookie()))

        val other = jar.loadForRequest("https://attacker.example.org/".toHttpUrl())

        assertEquals(emptyList<Cookie>(), other)
    }

    @Test
    fun `replaces a cookie of the same name rather than accumulating`() {
        val jar = PersistentCookieJar(FakeCookieStore())

        jar.saveFromResponse(URL, listOf(sessionCookie(value = "first")))
        jar.saveFromResponse(URL, listOf(sessionCookie(value = "second")))

        val loaded = jar.loadForRequest(URL)
        assertEquals(1, loaded.size)
        assertEquals("second", loaded[0].value)
    }

    // A 401 clears the jar. Without this, a stale rejected cookie is resent
    // forever and the app can never log in again short of clearing app data.
    @Test
    fun `clear empties the jar and the store`() {
        val store = FakeCookieStore()
        val jar = PersistentCookieJar(store)
        jar.saveFromResponse(URL, listOf(sessionCookie()))

        jar.clear()

        assertEquals(emptyList<Cookie>(), jar.loadForRequest(URL))
        assertEquals(emptyList<Cookie>(), PersistentCookieJar(store).loadForRequest(URL))
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run from `android/`: `./gradlew :app:testDebugUnitTest --tests '*PersistentCookieJarTest*'`
Expected: FAIL — unresolved references `CookieStore` and `PersistentCookieJar`.

- [ ] **Step 3: Write the `CookieStore` interface and its DataStore adapter**

Create `android/app/src/main/java/in/binkgo/vdrive/net/CookieStore.kt`:

```kotlin
package `in`.binkgo.vdrive.net

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Where the cookie jar's bytes live.
 *
 * An interface rather than DataStore directly, so the jar's own logic — the
 * part with the domain matching and the expiry rules — is testable on the JVM
 * without an Android context.
 */
interface CookieStore {
    fun load(): String?

    fun save(json: String)
}

private val Context.cookieDataStore: DataStore<Preferences> by preferencesDataStore(name = "cookies")

private val COOKIE_JSON = stringPreferencesKey("cookie_json")

/**
 * Blocking on DataStore is deliberate. OkHttp's `CookieJar` contract is
 * synchronous — it is called on whichever thread is dispatching a request, and
 * that is never the main thread. An asynchronous save would let the process die
 * between "logged in" and "cookie written", which is the one failure this whole
 * class exists to prevent.
 */
class DataStoreCookieStore(private val context: Context) : CookieStore {
    override fun load(): String? = runBlocking {
        context.cookieDataStore.data.first()[COOKIE_JSON]
    }

    override fun save(json: String) {
        runBlocking { context.cookieDataStore.edit { it[COOKIE_JSON] = json } }
    }
}
```

- [ ] **Step 4: Write the jar**

Create `android/app/src/main/java/in/binkgo/vdrive/net/PersistentCookieJar.kt`:

```kotlin
package `in`.binkgo.vdrive.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

@Serializable
private data class StoredCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String,
    val expiresAt: Long,
    val secure: Boolean,
    val httpOnly: Boolean,
    val hostOnly: Boolean,
)

private fun Cookie.stored() =
    StoredCookie(name, value, domain, path, expiresAt, secure, httpOnly, hostOnly)

private fun StoredCookie.cookie(): Cookie =
    Cookie.Builder()
        .name(name)
        .value(value)
        .path(path)
        .expiresAt(expiresAt)
        .apply {
            // hostOnly and domain are mutually exclusive in the builder:
            // `domain()` clears hostOnly, `hostOnlyDomain()` sets it. Getting
            // this backwards silently widens or narrows the set of hosts the
            // session cookie is sent to.
            if (hostOnly) hostOnlyDomain(domain) else domain(domain)
            if (secure) secure()
            if (httpOnly) httpOnly()
        }
        .build()

/**
 * The session cookie minted by `/api/auth/telegram/status` is the app's only
 * credential, and it has to outlive the process — OkHttp's default jar is
 * in-memory, so with it every cold launch would be a fresh Telegram login.
 *
 * Cookies are held in memory and mirrored to [store] on every write. Reads
 * hydrate from the store once, lazily, so construction stays cheap.
 */
class PersistentCookieJar(private val store: CookieStore) : CookieJar {
    private val json = Json { ignoreUnknownKeys = true }
    private val cookies = linkedMapOf<String, Cookie>()
    private var hydrated = false

    /** Name plus scope — two cookies differing only in domain are distinct. */
    private fun key(cookie: Cookie) = "${cookie.name} ${cookie.domain} ${cookie.path}"

    private fun hydrate() {
        if (hydrated) return
        hydrated = true
        val raw = store.load() ?: return
        val decoded =
            runCatching { json.decodeFromString<List<StoredCookie>>(raw) }.getOrNull() ?: return
        for (stored in decoded) {
            val cookie = stored.cookie()
            cookies[key(cookie)] = cookie
        }
    }

    private fun persist() {
        store.save(json.encodeToString(cookies.values.map { it.stored() }))
    }

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        hydrate()
        for (cookie in cookies) {
            this.cookies[key(cookie)] = cookie
        }
        persist()
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        hydrate()
        val now = System.currentTimeMillis()

        val expired = cookies.filterValues { it.expiresAt <= now }.keys.toList()
        if (expired.isNotEmpty()) {
            expired.forEach(cookies::remove)
            persist()
        }

        // `matches` is OkHttp's own domain/path/secure check. Reimplementing it
        // is how a jar ends up leaking a session cookie to the wrong host.
        return cookies.values.filter { it.matches(url) }
    }

    /**
     * Drops every cookie. Called when an authenticated request comes back 401:
     * a rejected cookie that is kept and resent leaves the app unable to log in
     * again, with no user-visible way out short of clearing app data.
     */
    @Synchronized
    fun clear() {
        hydrate()
        cookies.clear()
        persist()
    }
}
```

Note `expired` is materialised with `toList()` before removal — `filterValues(...).keys` is a view over the same map, and removing through it while iterating throws `ConcurrentModificationException`.

- [ ] **Step 5: Run the test to verify it passes**

Run from `android/`: `./gradlew :app:testDebugUnitTest --tests '*PersistentCookieJarTest*'`
Expected: PASS, 6 tests.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/in/binkgo/vdrive/net android/app/src/test/java/in/binkgo/vdrive/net
git commit -m "Persist session cookies across process death"
```

---

### Task 4: `ServerUrl` and `ApiClient`

Where requests go, and the one header that makes Better Auth accept a POST.

**Files:**
- Create: `android/app/src/main/java/in/binkgo/vdrive/net/ServerUrl.kt`
- Create: `android/app/src/main/java/in/binkgo/vdrive/net/ApiClient.kt`
- Test: `android/app/src/test/java/in/binkgo/vdrive/net/ApiClientTest.kt`

**Interfaces:**
- Consumes: `PersistentCookieJar` and `CookieStore` from Task 3; `BuildConfig.DEFAULT_SERVER_URL` from Task 2.
- Produces:
  - `class ApiClient(baseUrl: String, cookieJar: PersistentCookieJar)` with
    `val baseUrl: String`,
    `suspend fun get(path: String): ApiResult<String>`,
    `suspend fun postJson(path: String, body: String = "{}"): ApiResult<String>`
  - `sealed interface ApiResult<out T>` with `data class Ok<T>(val body: T)`,
    `data object Unauthorized`, `data class ServerError(val status: Int)`,
    `data class Offline(val cause: Throwable)`
  - `object ServerUrl { fun resolve(override: String?): String }`

- [ ] **Step 1: Write the failing test**

Create `android/app/src/test/java/in/binkgo/vdrive/net/ApiClientTest.kt`:

```kotlin
package `in`.binkgo.vdrive.net

import `in`.binkgo.vdrive.BuildConfig
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeCookieStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

class ApiClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: ApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client =
            ApiClient(
                server.url("/").toString().trimEnd('/'),
                PersistentCookieJar(FakeCookieStore()),
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    // Better Auth answers 415 to a POST without this header, as CSRF
    // hardening. The empty body is what carries it.
    @Test
    fun `a POST declares a JSON content type and sends a body`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"nonce":"n"}"""))

        client.postJson("/api/auth/telegram/start")

        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertTrue(recorded.getHeader("content-type")!!.startsWith("application/json"))
        assertEquals("{}", recorded.body.readUtf8())
    }

    @Test
    fun `a successful GET returns the body`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[]}"""))

        assertEquals(ApiResult.Ok("""{"items":[]}"""), client.get("/api/files/manifest"))
    }

    @Test
    fun `a 401 maps to Unauthorized`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"unauthorized"}"""))

        assertEquals(ApiResult.Unauthorized, client.get("/api/files/manifest"))
    }

    @Test
    fun `a 500 maps to ServerError carrying the status`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))

        assertEquals(ApiResult.ServerError(503), client.get("/api/files/manifest"))
    }

    @Test
    fun `an unreachable server maps to Offline rather than throwing`() = runTest {
        server.shutdown()

        val result = client.get("/api/files/manifest")

        assertTrue("expected Offline but got $result", result is ApiResult.Offline)
    }

    @Test
    fun `a cookie set by one response is sent on the next request`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("{}")
                .addHeader("Set-Cookie", "better-auth.session_token=tok; Path=/"),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        client.postJson("/api/auth/telegram/start")
        server.takeRequest()
        client.get("/api/files/manifest")

        val second = server.takeRequest()
        assertTrue(second.getHeader("Cookie")!!.contains("better-auth.session_token=tok"))
    }

    // A 401 must empty the jar, or the rejected cookie is resent forever and
    // the app can never log in again.
    @Test
    fun `a 401 clears the cookie jar`() = runTest {
        val jar = PersistentCookieJar(FakeCookieStore())
        val client = ApiClient(server.url("/").toString().trimEnd('/'), jar)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("{}")
                .addHeader("Set-Cookie", "better-auth.session_token=tok; Path=/"),
        )
        server.enqueue(MockResponse().setResponseCode(401))

        client.get("/a")
        client.get("/b")

        assertEquals(emptyList<okhttp3.Cookie>(), jar.loadForRequest(server.url("/")))
    }
}

class ServerUrlTest {
    @Test
    fun `an override wins over the build default`() {
        assertEquals("https://drive.example.com", ServerUrl.resolve("https://drive.example.com"))
    }

    @Test
    fun `a blank or absent override falls back to the build default`() {
        assertEquals(BuildConfig.DEFAULT_SERVER_URL, ServerUrl.resolve("   "))
        assertEquals(BuildConfig.DEFAULT_SERVER_URL, ServerUrl.resolve(null))
    }

    // Every call site builds baseUrl + "/api/…", so a stored trailing slash
    // would produce "//api/…" and a 404 that reads like a routing bug.
    @Test
    fun `a trailing slash is trimmed`() {
        assertEquals("https://drive.example.com", ServerUrl.resolve("https://drive.example.com/"))
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run from `android/`: `./gradlew :app:testDebugUnitTest --tests '*ApiClientTest*' --tests '*ServerUrlTest*'`
Expected: FAIL — unresolved references `ApiClient`, `ApiResult`, `ServerUrl`.

- [ ] **Step 3: Write `ServerUrl`**

Create `android/app/src/main/java/in/binkgo/vdrive/net/ServerUrl.kt`:

```kotlin
package `in`.binkgo.vdrive.net

import `in`.binkgo.vdrive.BuildConfig

/**
 * Which server this install talks to.
 *
 * The build default points a debug build at the emulator's host alias and a
 * release build at production. The override exists so testing against a tunnel
 * or a LAN address does not need a rebuild — see `vdrive.serverUrl` in
 * `app/build.gradle.kts`.
 */
object ServerUrl {
    fun resolve(override: String?): String {
        val candidate = override?.trim()
        val chosen = if (candidate.isNullOrEmpty()) BuildConfig.DEFAULT_SERVER_URL else candidate
        // Callers build paths as baseUrl + "/api/…"; a trailing slash here
        // yields "//api/…" and a 404 that reads like a routing bug.
        return chosen.trimEnd('/')
    }
}
```

- [ ] **Step 4: Write `ApiClient`**

Create `android/app/src/main/java/in/binkgo/vdrive/net/ApiClient.kt`:

```kotlin
package `in`.binkgo.vdrive.net

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The four outcomes the UI has to tell apart. Collapsing them is how an app
 * ends up with one "something went wrong" screen that offers no way forward:
 * [Offline] wants a retry, [Unauthorized] wants a fresh login, and a
 * [ServerError] wants backoff.
 */
sealed interface ApiResult<out T> {
    data class Ok<T>(val body: T) : ApiResult<T>

    data object Unauthorized : ApiResult<Nothing>

    data class ServerError(val status: Int) : ApiResult<Nothing>

    data class Offline(val cause: Throwable) : ApiResult<Nothing>
}

private val JSON = "application/json; charset=utf-8".toMediaType()

class ApiClient(
    val baseUrl: String,
    private val cookieJar: PersistentCookieJar,
) {
    private val http =
        OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

    suspend fun get(path: String): ApiResult<String> =
        execute(Request.Builder().url(baseUrl + path).get().build())

    /**
     * [body] defaults to `{}` rather than being empty because Better Auth
     * requires `content-type: application/json` on every POST as CSRF
     * hardening — the header is what stops the request qualifying as "simple",
     * and a body-less POST carries no content type at all. It answers 415
     * otherwise. `app/login/telegram-login.tsx` carries the same note.
     */
    suspend fun postJson(path: String, body: String = "{}"): ApiResult<String> =
        execute(Request.Builder().url(baseUrl + path).post(body.toRequestBody(JSON)).build())

    private suspend fun execute(request: Request): ApiResult<String> =
        withContext(Dispatchers.IO) {
            try {
                http.newCall(request).execute().use { response ->
                    when {
                        response.isSuccessful -> ApiResult.Ok(response.body?.string().orEmpty())
                        // A rejected cookie that is kept and resent leaves the
                        // app permanently unable to log in again.
                        response.code == 401 -> {
                            cookieJar.clear()
                            ApiResult.Unauthorized
                        }
                        else -> ApiResult.ServerError(response.code)
                    }
                }
            } catch (error: IOException) {
                ApiResult.Offline(error)
            }
        }
}
```

- [ ] **Step 5: Run the test to verify it passes**

Run from `android/`: `./gradlew :app:testDebugUnitTest --tests '*ApiClientTest*' --tests '*ServerUrlTest*'`
Expected: PASS, 10 tests.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/in/binkgo/vdrive/net android/app/src/test/java/in/binkgo/vdrive/net
git commit -m "Add the HTTP client and server-URL resolution"
```

---

### Task 5: Login and session repositories

The Telegram flow, headless. Everything here is testable against MockWebServer; the intent and the screen come in Task 6.

**Files:**
- Create: `android/app/src/main/java/in/binkgo/vdrive/auth/TelegramLoginRepository.kt`
- Create: `android/app/src/main/java/in/binkgo/vdrive/auth/SessionRepository.kt`
- Test: `android/app/src/test/java/in/binkgo/vdrive/auth/TelegramLoginRepositoryTest.kt`
- Test: `android/app/src/test/java/in/binkgo/vdrive/auth/SessionRepositoryTest.kt`

**Interfaces:**
- Consumes: `ApiClient` and `ApiResult` from Task 4; `PersistentCookieJar` and `CookieStore` from Task 3.
- Produces:
  - `class TelegramLoginRepository(api: ApiClient, pollIntervalMs: Long = 2_000, timeoutMs: Long = 300_000, now: () -> Long = System::currentTimeMillis)`
    with `suspend fun start(): LoginStart?` and `fun poll(nonce: String): Flow<LoginPoll>`
  - `data class LoginStart(val nonce: String, val url: String)`
  - `sealed interface LoginPoll` with `data object Pending`, `data object Ok`, `data object Expired`, `data class Failed(val reason: String)`
  - `class SessionRepository(api: ApiClient)` with `suspend fun current(): SignedInUser?`
  - `data class SignedInUser(val id: String, val name: String?)`

- [ ] **Step 1: Write the failing tests**

Create `android/app/src/test/java/in/binkgo/vdrive/auth/TelegramLoginRepositoryTest.kt`:

```kotlin
package `in`.binkgo.vdrive.auth

import app.cash.turbine.test
import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.CookieStore
import `in`.binkgo.vdrive.net.PersistentCookieJar
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeCookieStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

private fun status(value: String) =
    MockResponse().setResponseCode(200).setBody("""{"status":"$value"}""")

class TelegramLoginRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: TelegramLoginRepository

    private fun api() =
        ApiClient(server.url("/").toString().trimEnd('/'), PersistentCookieJar(FakeCookieStore()))

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        // 1 ms keeps the test instant; the interval is not what is under test.
        repository = TelegramLoginRepository(api(), pollIntervalMs = 1)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `start returns the nonce and deep link`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """{"nonce":"abc","url":"https://t.me/bot?start=abc","expiresAt":"2026-09-07T00:00:00.000Z"}""",
                ),
        )

        assertEquals(LoginStart("abc", "https://t.me/bot?start=abc"), repository.start())
        assertEquals("/api/auth/telegram/start", server.takeRequest().path)
    }

    @Test
    fun `start returns null when the server is unreachable`() = runTest {
        server.shutdown()

        assertNull(repository.start())
    }

    @Test
    fun `poll emits Pending until the nonce is bound, then Ok`() = runTest {
        server.enqueue(status("pending"))
        server.enqueue(status("pending"))
        server.enqueue(status("ok"))

        repository.poll("abc").test {
            assertEquals(LoginPoll.Pending, awaitItem())
            assertEquals(LoginPoll.Pending, awaitItem())
            assertEquals(LoginPoll.Ok, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `poll carries the nonce as a query parameter`() = runTest {
        server.enqueue(status("ok"))

        repository.poll("abc").test {
            assertEquals(LoginPoll.Ok, awaitItem())
            awaitComplete()
        }

        assertEquals("/api/auth/telegram/status?nonce=abc", server.takeRequest().path)
    }

    // The server answers "expired" for both "timed out" and "never existed",
    // deliberately, so the endpoint cannot be used to probe which nonces are
    // live. The app must not invent a distinction the server refuses to make.
    @Test
    fun `poll emits Expired and completes`() = runTest {
        server.enqueue(status("expired"))

        repository.poll("abc").test {
            assertEquals(LoginPoll.Expired, awaitItem())
            awaitComplete()
        }
    }

    /**
     * The clock is injected rather than waited out. A wall-clock deadline
     * checked under `runTest` is flaky: virtual time skips the delays, so almost
     * no real time passes and a real 5-minute ceiling would never be reached.
     */
    @Test
    fun `poll gives up once the deadline passes`() = runTest {
        server.enqueue(status("pending"))
        server.enqueue(status("pending"))
        var clock = 0L
        val impatient =
            TelegramLoginRepository(
                api(),
                pollIntervalMs = 1,
                timeoutMs = 100,
                now = { clock },
            )

        impatient.poll("abc").test {
            assertEquals(LoginPoll.Pending, awaitItem())
            clock = 500 // well past the 100 ms deadline
            assertEquals(LoginPoll.Expired, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `poll surfaces a server fault as Failed without ending the login`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(status("ok"))

        repository.poll("abc").test {
            assertTrue(awaitItem() is LoginPoll.Failed)
            assertEquals(LoginPoll.Ok, awaitItem())
            awaitComplete()
        }
    }
}
```

Create `android/app/src/test/java/in/binkgo/vdrive/auth/SessionRepositoryTest.kt`:

```kotlin
package `in`.binkgo.vdrive.auth

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.CookieStore
import `in`.binkgo.vdrive.net.PersistentCookieJar
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

private class FakeStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

class SessionRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: SessionRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repository =
            SessionRepository(
                ApiClient(server.url("/").toString().trimEnd('/'), PersistentCookieJar(FakeStore())),
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `a session payload yields the user`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """{"session":{"id":"s1"},"user":{"id":"u1","name":"Vikas","email":"x@telegram.local"}}""",
                ),
        )

        assertEquals(SignedInUser("u1", "Vikas"), repository.current())
        assertEquals("/api/auth/get-session", server.takeRequest().path)
    }

    // Better Auth answers 200 with a null body when there is no session — not
    // 401. Reading only the status code would report everyone as signed in.
    @Test
    fun `a null body means no session`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("null"))

        assertNull(repository.current())
    }

    @Test
    fun `an empty body means no session`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody(""))

        assertNull(repository.current())
    }

    @Test
    fun `a 401 means no session`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))

        assertNull(repository.current())
    }

    @Test
    fun `an unreachable server means no session rather than a crash`() = runTest {
        server.shutdown()

        assertNull(repository.current())
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run from `android/`: `./gradlew :app:testDebugUnitTest --tests '*TelegramLoginRepositoryTest*' --tests '*SessionRepositoryTest*'`
Expected: FAIL — unresolved references `TelegramLoginRepository`, `LoginStart`, `LoginPoll`, `SessionRepository`, `SignedInUser`.

- [ ] **Step 3: Write `TelegramLoginRepository`**

Create `android/app/src/main/java/in/binkgo/vdrive/auth/TelegramLoginRepository.kt`:

```kotlin
package `in`.binkgo.vdrive.auth

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.ApiResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable private data class StartPayload(val nonce: String, val url: String)

@Serializable private data class StatusPayload(val status: String)

data class LoginStart(val nonce: String, val url: String)

sealed interface LoginPoll {
    /** The nonce exists but nobody has tapped Start in Telegram yet. */
    data object Pending : LoginPoll

    /** Bound and consumed; the session cookie is in the jar. */
    data object Ok : LoginPoll

    /**
     * The nonce is gone. The server answers this for both "timed out" and
     * "never existed", so the endpoint cannot be used to probe which nonces are
     * live — the app keeps that conflation rather than inventing a distinction.
     */
    data object Expired : LoginPoll

    /** A transient fault. Polling continues; this is informational. */
    data class Failed(val reason: String) : LoginPoll
}

/**
 * Drives the Telegram login without knowing anything about Android.
 *
 * The flow is the server's, unchanged: mint a nonce, hand the user a `t.me`
 * deep link, and poll until the webhook has bound that nonce to a Telegram
 * account. Nothing about it needed a browser, which is why the app needs no
 * second auth path.
 */
class TelegramLoginRepository(
    private val api: ApiClient,
    private val pollIntervalMs: Long = 2_000,
    /** Matches NONCE_TTL_MS in lib/auth/telegram-plugin.ts. */
    private val timeoutMs: Long = 5 * 60 * 1_000,
    /** Injected so the deadline is testable without waiting five minutes. */
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Null when the server could not be reached or answered nonsense. */
    suspend fun start(): LoginStart? {
        val body = (api.postJson("/api/auth/telegram/start") as? ApiResult.Ok)?.body ?: return null
        val payload = runCatching { json.decodeFromString<StartPayload>(body) }.getOrNull()
        return payload?.let { LoginStart(it.nonce, it.url) }
    }

    /**
     * Polls until the login resolves, then completes. Collecting on a
     * cancellable scope is the whole cancellation story: abandoning the login
     * cancels the collector and the loop stops, so pressing back cannot leave a
     * coroutine polling forever.
     *
     * 2 s against the endpoint's budget of 120 requests per 60 s leaves an
     * order of magnitude of headroom.
     */
    fun poll(nonce: String): Flow<LoginPoll> = flow {
        val deadline = now() + timeoutMs

        while (true) {
            if (now() >= deadline) {
                emit(LoginPoll.Expired)
                return@flow
            }

            when (val result = api.get("/api/auth/telegram/status?nonce=$nonce")) {
                is ApiResult.Ok -> {
                    val status =
                        runCatching { json.decodeFromString<StatusPayload>(result.body).status }
                            .getOrNull()
                    when (status) {
                        "ok" -> {
                            emit(LoginPoll.Ok)
                            return@flow
                        }
                        "expired" -> {
                            emit(LoginPoll.Expired)
                            return@flow
                        }
                        "pending" -> emit(LoginPoll.Pending)
                        else -> emit(LoginPoll.Failed("unexpected status: $status"))
                    }
                }
                // Nothing here is authenticated yet, so a 401 would be a server
                // bug rather than an expired session; report it and keep trying.
                ApiResult.Unauthorized -> emit(LoginPoll.Failed("unauthorized"))
                is ApiResult.ServerError -> emit(LoginPoll.Failed("http ${result.status}"))
                is ApiResult.Offline -> emit(LoginPoll.Failed("offline"))
            }

            delay(pollIntervalMs)
        }
    }
}
```

- [ ] **Step 4: Write `SessionRepository`**

Create `android/app/src/main/java/in/binkgo/vdrive/auth/SessionRepository.kt`:

```kotlin
package `in`.binkgo.vdrive.auth

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.ApiResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable private data class SessionUser(val id: String, val name: String? = null)

@Serializable private data class SessionEnvelope(val user: SessionUser? = null)

data class SignedInUser(val id: String, val name: String?)

/**
 * Answers "is this install signed in" by asking the server, rather than by
 * inspecting the cookie jar. The cookie is opaque and can be revoked
 * server-side, so its presence is not the same question.
 */
class SessionRepository(private val api: ApiClient) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Null when there is no session.
     *
     * Better Auth answers **200 with a JSON `null` body** for an anonymous
     * caller rather than 401, so a status-code-only check would report everyone
     * as signed in.
     */
    suspend fun current(): SignedInUser? {
        val body = (api.get("/api/auth/get-session") as? ApiResult.Ok)?.body ?: return null
        if (body.isBlank() || body.trim() == "null") return null

        val user =
            runCatching { json.decodeFromString<SessionEnvelope>(body) }.getOrNull()?.user
                ?: return null
        return SignedInUser(user.id, user.name)
    }
}
```

- [ ] **Step 5: Run the tests to verify they pass**

Run from `android/`: `./gradlew :app:testDebugUnitTest --tests '*TelegramLoginRepositoryTest*' --tests '*SessionRepositoryTest*'`
Expected: PASS, 12 tests.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/in/binkgo/vdrive/auth android/app/src/test/java/in/binkgo/vdrive/auth
git commit -m "Add the Telegram login and session repositories"
```

---

### Task 6: Screens and wiring

The parts that need an Android runtime: the deep-link intent, the screens, and the object graph that connects them.

**Files:**
- Create: `android/app/src/main/java/in/binkgo/vdrive/AppGraph.kt`
- Create: `android/app/src/main/java/in/binkgo/vdrive/drive/ManifestRepository.kt`
- Create: `android/app/src/main/java/in/binkgo/vdrive/ui/AppViewModel.kt`
- Create: `android/app/src/main/java/in/binkgo/vdrive/ui/AppScreen.kt`
- Modify: `android/app/src/main/java/in/binkgo/vdrive/MainActivity.kt`
- Test: `android/app/src/test/java/in/binkgo/vdrive/drive/ManifestRepositoryTest.kt`

**Interfaces:**
- Consumes: `ApiClient`, `ApiResult`, `PersistentCookieJar`, `DataStoreCookieStore`, `ServerUrl` (Tasks 3–4); `TelegramLoginRepository`, `LoginStart`, `LoginPoll`, `SessionRepository` (Task 5).
- Produces:
  - `class ManifestRepository(api: ApiClient)` with `suspend fun summary(): ManifestSummary?`
  - `data class ManifestEntry(id, name, size, sha256)` and `data class ManifestSummary(val fileCount: Int, val totalBytes: Long)`
  - `object AppGraph { fun api(context: Context): ApiClient }`
  - `class AppViewModel(application: Application)` and `sealed interface AppUiState`
  - `@Composable fun AppScreen(state: AppUiState, onSignIn: () -> Unit, onRetry: () -> Unit)`

- [ ] **Step 1: Write the failing test**

Create `android/app/src/test/java/in/binkgo/vdrive/drive/ManifestRepositoryTest.kt`:

```kotlin
package `in`.binkgo.vdrive.drive

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.CookieStore
import `in`.binkgo.vdrive.net.PersistentCookieJar
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

private class FakeStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

private fun entry(id: String, size: Long) =
    """{"id":"$id","name":"IMG.jpg","size":$size,"sha256":"${"a".repeat(64)}"}"""

class ManifestRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: ManifestRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repository =
            ManifestRepository(
                ApiClient(server.url("/").toString().trimEnd('/'), PersistentCookieJar(FakeStore())),
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `sums a single page`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"items":[${entry("a", 10)},${entry("b", 32)}],"nextCursor":null}"""),
        )

        assertEquals(ManifestSummary(fileCount = 2, totalBytes = 42), repository.summary())
        assertEquals("/api/files/manifest", server.takeRequest().path)
    }

    // The manifest is paged, so a repository that reads only the first page
    // undercounts every drive with more than a page in it.
    @Test
    fun `follows nextCursor across pages`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"items":[${entry("a", 10)}],"nextCursor":"a"}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"items":[${entry("b", 5)}],"nextCursor":null}"""),
        )

        assertEquals(ManifestSummary(fileCount = 2, totalBytes = 15), repository.summary())
        assertEquals("/api/files/manifest", server.takeRequest().path)
        assertEquals("/api/files/manifest?cursor=a", server.takeRequest().path)
    }

    @Test
    fun `an empty drive summarises as zero`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"items":[],"nextCursor":null}"""),
        )

        assertEquals(ManifestSummary(0, 0), repository.summary())
    }

    @Test
    fun `a failure yields null rather than a partial count`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))

        assertNull(repository.summary())
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run from `android/`: `./gradlew :app:testDebugUnitTest --tests '*ManifestRepositoryTest*'`
Expected: FAIL — unresolved references `ManifestRepository`, `ManifestSummary`.

- [ ] **Step 3: Write `ManifestRepository`**

Create `android/app/src/main/java/in/binkgo/vdrive/drive/ManifestRepository.kt`:

```kotlin
package `in`.binkgo.vdrive.drive

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.ApiResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ManifestEntry(
    val id: String,
    val name: String,
    val size: Long,
    val sha256: String,
)

@Serializable
private data class ManifestPage(
    val items: List<ManifestEntry>,
    val nextCursor: String? = null,
)

data class ManifestSummary(val fileCount: Int, val totalBytes: Long)

/**
 * Reads `GET /api/files/manifest`, following the keyset cursor to the end.
 *
 * This slice needs only the totals, but the paging belongs here rather than in
 * the caller: slice 2 matches the camera roll against the entries themselves
 * and will read the same pages.
 */
class ManifestRepository(private val api: ApiClient) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Null on any failure — a partial count would read as data loss. */
    suspend fun summary(): ManifestSummary? {
        var cursor: String? = null
        var count = 0
        var bytes = 0L

        while (true) {
            val path =
                if (cursor == null) "/api/files/manifest" else "/api/files/manifest?cursor=$cursor"
            val body = (api.get(path) as? ApiResult.Ok)?.body ?: return null
            val page =
                runCatching { json.decodeFromString<ManifestPage>(body) }.getOrNull() ?: return null

            count += page.items.size
            bytes += page.items.sumOf { it.size }

            cursor = page.nextCursor ?: return ManifestSummary(count, bytes)
        }
    }
}
```

- [ ] **Step 4: Run the test to verify it passes**

Run from `android/`: `./gradlew :app:testDebugUnitTest --tests '*ManifestRepositoryTest*'`
Expected: PASS, 4 tests.

- [ ] **Step 5: Write the object graph**

Create `android/app/src/main/java/in/binkgo/vdrive/AppGraph.kt`:

```kotlin
package `in`.binkgo.vdrive

import android.content.Context
import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.DataStoreCookieStore
import `in`.binkgo.vdrive.net.PersistentCookieJar
import `in`.binkgo.vdrive.net.ServerUrl

/**
 * Hand-rolled rather than a DI framework: the graph is one client and one jar,
 * and a framework would be more moving parts than the thing it wires.
 *
 * The client is a singleton on purpose — two cookie jars would mean two
 * sessions, and the second would silently be anonymous.
 */
object AppGraph {
    @Volatile private var api: ApiClient? = null

    fun api(context: Context): ApiClient =
        api
            ?: synchronized(this) {
                api
                    ?: ApiClient(
                            baseUrl = ServerUrl.resolve(override = null),
                            cookieJar =
                                PersistentCookieJar(
                                    DataStoreCookieStore(context.applicationContext),
                                ),
                        )
                        .also { api = it }
            }
}
```

`override = null` is where an in-app server-URL override is read once there is a settings screen; until then every build uses its `BuildConfig` default.

- [ ] **Step 6: Write the ViewModel**

Create `android/app/src/main/java/in/binkgo/vdrive/ui/AppViewModel.kt`:

```kotlin
package `in`.binkgo.vdrive.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.vdrive.AppGraph
import `in`.binkgo.vdrive.auth.LoginPoll
import `in`.binkgo.vdrive.auth.SessionRepository
import `in`.binkgo.vdrive.auth.TelegramLoginRepository
import `in`.binkgo.vdrive.drive.ManifestRepository
import `in`.binkgo.vdrive.drive.ManifestSummary
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface AppUiState {
    data object Loading : AppUiState

    data class SignedOut(val notice: String? = null) : AppUiState

    /** The deep link has been opened; polling is running. */
    data class AwaitingTelegram(val deepLink: String) : AppUiState

    data class Drive(val summary: ManifestSummary) : AppUiState

    data class Unreachable(val serverUrl: String) : AppUiState
}

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val api = AppGraph.api(application)
    private val session = SessionRepository(api)
    private val login = TelegramLoginRepository(api)
    private val manifest = ManifestRepository(api)

    private val _state = MutableStateFlow<AppUiState>(AppUiState.Loading)
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    /** Set when the deep link should be opened; the screen consumes and clears it. */
    private val _openLink = MutableStateFlow<String?>(null)
    val openLink: StateFlow<String?> = _openLink.asStateFlow()

    private var pollJob: Job? = null

    init {
        restore()
    }

    /** Decides the start destination. Also the Retry action. */
    fun restore() {
        viewModelScope.launch {
            _state.value = AppUiState.Loading
            if (session.current() == null) {
                _state.value = AppUiState.SignedOut()
            } else {
                loadDrive()
            }
        }
    }

    fun signIn() {
        // Tapping twice must not leave two pollers racing over two nonces.
        pollJob?.cancel()
        pollJob =
            viewModelScope.launch {
                val started = login.start()
                if (started == null) {
                    _state.value = AppUiState.Unreachable(api.baseUrl)
                    return@launch
                }

                _state.value = AppUiState.AwaitingTelegram(started.url)
                _openLink.value = started.url

                login.poll(started.nonce).collect { poll ->
                    when (poll) {
                        LoginPoll.Ok -> loadDrive()
                        LoginPoll.Expired ->
                            _state.value = AppUiState.SignedOut("That link expired. Try again.")
                        // Pending and Failed both mean "keep waiting": a
                        // transient 500 must not throw the user back to the
                        // sign-in button mid-login.
                        LoginPoll.Pending,
                        is LoginPoll.Failed -> Unit
                    }
                }
            }
    }

    fun linkOpened() {
        _openLink.value = null
    }

    fun linkCouldNotOpen() {
        pollJob?.cancel()
        _state.value = AppUiState.SignedOut("Could not open Telegram on this device.")
    }

    private suspend fun loadDrive() {
        val summary = manifest.summary()
        _state.value =
            if (summary == null) AppUiState.Unreachable(api.baseUrl)
            else AppUiState.Drive(summary)
    }
}
```

- [ ] **Step 7: Write the screen**

Create `android/app/src/main/java/in/binkgo/vdrive/ui/AppScreen.kt`:

```kotlin
package `in`.binkgo.vdrive.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * One screen for every state. Slice 2 replaces the [AppUiState.Drive] branch
 * with the gallery; the rest is the shell it lives in.
 */
@Composable
fun AppScreen(state: AppUiState, onSignIn: () -> Unit, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (state) {
            AppUiState.Loading -> CircularProgressIndicator()

            is AppUiState.SignedOut -> {
                Text("v-drive", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "We use Telegram to identify you. No password, no email.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                state.notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = onSignIn) { Text("Continue with Telegram") }
            }

            is AppUiState.AwaitingTelegram -> {
                CircularProgressIndicator()
                Text("Waiting for Telegram…", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Tap Start in the chat that just opened.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            is AppUiState.Drive -> {
                Text("Signed in", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "${state.summary.fileCount} files · ${state.summary.totalBytes} bytes",
                    style = MaterialTheme.typography.bodyLarge,
                )
            }

            // The URL is shown because a wrong -Pvdrive.serverUrl is the most
            // likely cause and is invisible from inside the app otherwise.
            is AppUiState.Unreachable -> {
                Text("Can't reach v-drive", style = MaterialTheme.typography.headlineSmall)
                Text(state.serverUrl, style = MaterialTheme.typography.bodySmall)
                Button(onClick = onRetry) { Text("Retry") }
            }
        }
    }
}
```

- [ ] **Step 8: Wire the activity**

Replace `android/app/src/main/java/in/binkgo/vdrive/MainActivity.kt`:

```kotlin
package `in`.binkgo.vdrive

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import `in`.binkgo.vdrive.ui.AppScreen
import `in`.binkgo.vdrive.ui.AppViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface {
                    val state by viewModel.state.collectAsState()
                    val link by viewModel.openLink.collectAsState()

                    LaunchedEffect(link) {
                        val url = link ?: return@LaunchedEffect
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            viewModel.linkOpened()
                        } catch (_: ActivityNotFoundException) {
                            // No Telegram *and* no browser. With a browser the
                            // t.me link resolves and the flow still completes,
                            // so this is the only unrecoverable case.
                            viewModel.linkCouldNotOpen()
                        }
                    }

                    AppScreen(
                        state = state,
                        onSignIn = viewModel::signIn,
                        onRetry = viewModel::restore,
                    )
                }
            }
        }
    }
}
```

- [ ] **Step 9: Run the whole Android suite and build**

Run from `android/`: `./gradlew :app:testDebugUnitTest && ./gradlew :app:assembleDebug`
Expected: BUILD SUCCESSFUL both times; 32 unit tests pass across Tasks 3–6 (6 jar, 10 client and URL, 12 auth, 4 manifest).

- [ ] **Step 10: Commit**

```bash
git add android/app/src/main/java/in/binkgo/vdrive android/app/src/test/java/in/binkgo/vdrive
git commit -m "Wire the login and drive screens"
```

---

### Task 7: End-to-end verification on a device

The only step that cannot be checked on the JVM, and the one that catches the two failures the spec calls out as silent.

**Files:**
- Create: `docs/superpowers/plans/2026-09-07-android-client-spine-verification.md`

- [ ] **Step 1: Start the web app**

Run from the repo root: `pnpm dev`

Confirm `.env.local` has `TELEGRAM_BOT_USERNAME` and a `TELEGRAM_WEBHOOK_SECRET` matching what `pnpm telegram:setup` registered — the webhook is what binds the nonce, so login hangs at "Waiting for Telegram…" forever without it. `pnpm telegram:info` reports the registered webhook.

- [ ] **Step 2: Install on an emulator**

Run from `android/`: `./gradlew :app:installDebug`

An emulator reaches the host's `next dev` at `http://10.0.2.2:3000`, the built-in default. For a physical device, reinstall with the machine's LAN address and add that address to `network_security_config.xml`:
`./gradlew :app:installDebug -Pvdrive.serverUrl=http://192.168.x.y:3000 -Pvdrive.devHost=192.168.x.y`

- [ ] **Step 3: Sign in**

Launch the app, tap **Continue with Telegram**, tap **Start** in the Telegram chat that opens, and return to the app.

Expected: the drive screen, with a file count matching what `/drive` shows in a browser for the same Telegram account.

If the app sits on "Waiting for Telegram…", the webhook did not fire — check the `pnpm dev` console for a `/api/telegram/webhook` request.

If the app jumps back to the sign-in button, the session cookie was not stored or not sent. Check `adb logcat` and confirm the debug `network_security_config.xml` covers the host in use.

- [ ] **Step 4: Verify the session survives process death**

Run `adb shell am force-stop in.binkgo.vdrive`, then relaunch the app.

Expected: the drive screen, with **no** sign-in prompt. This is the whole point of `PersistentCookieJar`; a sign-in prompt here means cookies are living only in memory.

- [ ] **Step 5: Verify the unreachable-server path**

Stop `pnpm dev`, then force-stop and relaunch the app.

Expected: "Can't reach v-drive" showing the base URL, with a working Retry — not a crash and not an indefinite spinner.

- [ ] **Step 6: Record the verification**

Write `docs/superpowers/plans/2026-09-07-android-client-spine-verification.md` following the format of the existing `2026-09-07-previews-downloads-and-background-uploads-verification.md`: each step above, the command run, the observed result, and the device or emulator and API level used.

- [ ] **Step 7: Commit**

```bash
git add docs/superpowers/plans/2026-09-07-android-client-spine-verification.md
git commit -m "Record verification for the Android client spine"
```

---

## Notes for later slices

Discovered while planning this slice; the next specs should not re-derive them.

- **Slice 2 needs no web work.** `GET /api/files/manifest` already returns the `(name, size, sha256)` triple the backup matching needs, and `ManifestRepository` already pages through it. The matching cache — MediaStore id + `dateModified` → local sha256 → node id — is a Room table with no server counterpart.
- **minSdk 24 splits the media permissions three ways.** `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` exist from API 33; API 34 adds partial access via `READ_MEDIA_VISUAL_USER_SELECTED`, where the app sees only what the user picked and must treat an incomplete gallery as legitimate; API 24–32 need `READ_EXTERNAL_STORAGE`.
- **Slice 3's uploader is a port, not a design.** `lib/upload/browser-uploader.ts` is the reference: strictly serial chunks, `CHUNK_SIZE` fixed at 4 MiB (`lib/upload/rules.ts` explains why that number satisfies three separate ceilings and is deliberately not configurable), the whole-file hash computed from the same slices that are uploaded so a large file is never held in memory at once, already-received indices still read and hashed because the hash covers the file rather than the transfer, and `Retry-After` honoured on a 429 rather than guessed.
- **Previews are the client's job.** `MAX_PREVIEW_BYTES` is 100 KB and `PREVIEW_MAX_EDGE` is 512. The server never decodes an image — that is the risk the design avoids — so the client reports the dimensions it rendered at via the `w` and `h` query parameters on `POST /api/upload/preview`.
