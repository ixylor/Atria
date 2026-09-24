# Atria project knowledge

Reviewed 2026-09-24 against source at `10323e2`. This is a source-based orientation, not a claim that every feature has been exercised against a live deployment. Update the feature status and source links when implementation changes.

## Product and current state

Atria is a private, multi-user personal space. It combines files and photos with contacts, occasions, a calendar, and money lent or borrowed (Udhar). Postgres stores metadata; each user's connected Telegram channel stores file bytes. The Next.js server mediates all Telegram access. The Android app is a native API client, not a standalone Telegram client.

Any Telegram account can sign in. First sign-in creates an ordinary user; there is no operator account, admin role, password login, or separate registration flow. `ownerId` partitions user data. Child records inherit access through their owning parent; public and recipient album shares use explicit authorization rules.

| Area | Source-backed status at review | Entry points |
| --- | --- | --- |
| Telegram sign-in and channel onboarding | Implemented on web and Android | `lib/auth/`, `lib/onboarding/`, `app/onboarding/` |
| Files, previews, resumable uploads, downloads | Implemented | `app/drive/`, `app/api/upload/`, `lib/upload/`, `lib/download/` |
| Albums and sharing | Implemented, including public links and Telegram recipients | `app/albums/`, `app/s/[token]/`, `lib/albums/` |
| Native gallery and durable backup | Implemented, including opt-in automatic backup and Wi-Fi policy | `android/.../media/`, `android/.../backup/`, `android/.../ui/gallery/` |
| Contacts, device sync, occasions, calendar, Udhar | Server APIs and native screens implemented | `lib/contacts/`, `lib/events/`, `lib/ledger/`, Android feature packages |
| Birthday/anniversary/custom-date wishes | Android implementation exists | `android/.../wishes/`, `android/.../ui/wishes/` |
| Bills and subscriptions | Server APIs, Android Money/Today UI, payments, and reminders implemented | [Plan](superpowers/plans/2026-09-24-bills-and-subscriptions.md) |
| Savings goals, document vault, global search | Designs exist; corresponding implementation absent at review | September 24 specs below |

`android/.../` in this document abbreviates `android/app/src/main/java/in/binkgo/atria/`.

Web currently exposes `/login`, `/onboarding`, `/drive`, `/albums`, `/albums/[id]`, and `/s/[token]`; `/` redirects to login or drive. The richer personal-organizer navigation is native: Today, People, Money, Atria, You. Do not infer a web `/today` page from the design documents.

## Repository map

| Path | Responsibility |
| --- | --- |
| [AGENTS.md](../AGENTS.md), [CLAUDE.md](../CLAUDE.md) | Repository instructions and working conventions |
| [package.json](../package.json), [pnpm-lock.yaml](../pnpm-lock.yaml) | Web commands, declared dependencies, resolved versions |
| [app/](../app/) | Next.js App Router pages, route handlers, web components |
| [lib/](../lib/) | Auth, environment, database, domain logic, repositories, Telegram transport |
| [lib/db/schema/](../lib/db/schema/) | Drizzle schema; `auth.ts` is generated |
| [drizzle/](../drizzle/) | SQL migrations, snapshots, migration journal |
| [scripts/](../scripts/) | HTTP-driver migrations, Telegram setup, database reset utility |
| [android/](../android/) | Atria Kotlin/Compose app, package `in.binkgo.atria` |
| [WinMic/](../WinMic/) | Separate Android scaffold (`in.binkgo.winmic`); not Atria's client |
| [superpowers/specs/](superpowers/specs/), [superpowers/plans/](superpowers/plans/) | Product decisions, implementation steps, historical verification |
| [.agents/skills/](../.agents/skills/), [skills-lock.json](../skills-lock.json) | Vendored skill guidance and provenance |

There is no `src/` or `pages/` application tree. `@/*` resolves from the repository root. Route handlers validate/authenticate, repositories query Postgres, and pure modules contain rules that can be tested without a database.

## Stack and conventions

The package manifest declares Next.js 16.3.4, React 19.2.8, antd 6.6.2, Better Auth 1.7.3, Drizzle ORM 0.45.2, Neon serverless 1.1.0, Zod 4, Tailwind 4, TypeScript 5, and Vitest 4. Package manager: `pnpm@10.25.0`. Consult the lockfile before version-sensitive work.

Read the relevant installed Next.js guide in `node_modules/next/dist/docs/` before writing code, as required by AGENTS.md. These files use `.md`, including `01-app/01-getting-started/03-layouts-and-pages.md` and `15-route-handlers.md`. Preserve the generated instruction block in AGENTS.md.

Use generated `PageProps` / `LayoutProps` types where applicable and await dynamic route parameters and request APIs as the existing code does. A fresh checkout needs Next type generation before all route types are available.

The web root layout supplies `AntdRegistry`, `AntdTheme`, `AntdApp`, `UploadQueueProvider`, and `UploadTray`. Keep antd behind client boundaries and keep its SSR registry and direct `@ant-design/cssinjs` dependency. Tailwind tokens live in [app/globals.css](../app/globals.css), not a JavaScript Tailwind config.

Current visual identity: green-black surfaces (`umbra`, `court`, `portico`), restrained amber (`lumen`), chalk/sage text, ember errors. Fonts are **Archivo** for reading and **Instrument Serif** for display, configured in [app/layout.tsx](../app/layout.tsx).

## Authentication and ownership

1. `POST /api/auth/telegram/start` creates a five-minute nonce and bot deep link. Send JSON content type, even with an empty body.
2. Telegram sends `/start <nonce>` to `POST /api/telegram/webhook`. The webhook verifies `X-Telegram-Bot-Api-Secret-Token` before calling the server-only bind endpoint.
3. `GET /api/auth/telegram/status?nonce=...` polls, consumes the bound verification value, finds or creates the Telegram account, and sets a Better Auth session cookie.
4. Onboarding records and verifies a user's channel and selects the destination for their uploads. No selected channel is a normal `onboarding-required` state.

Sources: [telegram-plugin.ts](../lib/auth/telegram-plugin.ts), [auth/index.ts](../lib/auth/index.ts), [session.ts](../lib/auth/session.ts), [webhook](../app/api/telegram/webhook/route.ts), [onboarding](../lib/onboarding/), [channel selection](../lib/upload/channel.ts).

`requireSession()` redirects pages; `getApiSession(request)` lets API handlers return 401. Derive the owner from the session, never request JSON. Scope reads and writes, including access to child rows, to that owner or an explicit share grant. Sessions last seven days with a five-minute cookie cache; `nextCookies()` is the final auth plugin.

## Database and file storage

Both production and local development use `drizzle-orm/neon-http`. Locally, Docker Postgres sits behind the Neon HTTP proxy at `db.localtest.me:4444/sql`. Do not switch local code to a pool or node-postgres.

Interactive `db.transaction()` is unsupported. The source-scanning test in [driver-constraints.test.ts](../lib/db/driver-constraints.test.ts) guards this; it runs with tests, not automatically with `next build`. Use supported `db.batch()` where appropriate for independent statements; the HTTP batch supports atomic execution, but cannot use an earlier result to construct a later statement inside a callback.

Apply migrations through `pnpm db:migrate` ([scripts/migrate.mjs](../scripts/migrate.mjs)). The repo documents that `drizzle-kit migrate` selects the wrong transport for its local proxy. Generate migrations with `pnpm db:generate`; keep SQL, snapshots, and journal together. Generate auth schema through `pnpm auth:generate`, rather than hand-editing `lib/db/schema/auth.ts`.

| Schema | Main records |
| --- | --- |
| `auth.ts` | Better Auth users, accounts, sessions, verifications |
| `drive.ts` | File/folder nodes, storage channels, chunks, upload sessions, previews |
| `contacts.ts` | Contacts, repeated fields, original/preview photo pointers |
| `events.ts` | One-time and yearly calendar events |
| `ledger.ts` | Lent/borrowed entries in integer minor units |
| `bills.ts` | Recurring/one-off bills and soft-deleted payment history |
| `share.ts` | Albums, file memberships, public/Telegram grants |

Upload protocol: `init` returns the node/session and received chunk indices; clients send missing chunks serially; `complete` finalizes metadata after checking completeness. Preview upload is separate. Current limits in [rules.ts](../lib/upload/rules.ts): 4 MiB chunks, 1,024 chunks / 4 GiB maximum file, 24-hour upload session, 100 KiB JPEG preview, 512-pixel preview long edge. Empty files have zero chunks. These are repository constraints; the underlying platform limits should be rechecked before redesigning transport.

Store `(chatId, messageId)` as the durable message reference; `fileId` is a cache. [fetch-bytes.ts](../lib/telegram/fetch-bytes.ts) rebuilds it with **forwardMessage**, reads the returned document, and removes the temporary forwarded copy. Browser and APK must never receive bot tokens or Telegram file URLs.

The browser queue survives client navigation but not a reload; re-dropping a file uses server resume state. Downloads assemble chunks in a client-side Blob, with a warning above 100 MiB. Previews are decoded/re-encoded on the client, not the server. File deletion soft-deletes metadata and removes album membership; it leaves original Telegram messages intact.

Albums are memberships, not folders or copied bytes. Shared access is centralized in [access.ts](../lib/albums/access.ts) and [authorize.ts](../lib/albums/authorize.ts). Public links use a random token; Telegram shares require the named recipient. Revoked/deleted/inaccessible shares fail closed; `allowDownload` separately controls original-byte access.

## Contacts, dates, money, and Android

Contact sync is one-way phone to Atria, with `READ_CONTACTS`. Identity is `${deviceId}:${lookupKey}` within an owner; the device supplies an opaque change hash. The plan endpoint identifies stale contacts before batched upserts. Sync does not delete contacts missing from the phone, and device photos do not overwrite manual photos.

Dates cross APIs as `yyyy-mm-dd`, avoiding accidental timezone shifts. Unknown birth/anniversary years use year 2000 plus a `hasYear` flag; February 29 occasions fall on February 28 in common years. Calendar times use local minutes after midnight; yearly occurrences are expanded in pure logic. See [dates.ts](../lib/contacts/dates.ts), [occasions.ts](../lib/contacts/occasions.ts), [events/](../lib/events/).

Udhar stores integer paise with an INR currency field. Balance is lent minus borrowed: positive means the contact owes the user. Settlement is an opposite-direction entry, retaining history. See [balance.ts](../lib/ledger/balance.ts).

Bills store a schedule anchor (`firstDueOn`) with `monthly`, `yearly`, or `once` recurrence. Monthly dates clamp to the end of short months without losing the original day; yearly February 29 falls on February 28 in common years. Payments name both the scheduled occurrence and actual payment date. A partial unique index makes paying one occurrence idempotent, and only the most recent twelve overdue occurrences are considered for reminders. Android shows a Money tab and due bills on Today; notifications fire three days before, on the due day, and daily while overdue.

Native implementation uses Compose Material 3, ViewModels/StateFlow, OkHttp with a persistent cookie jar, Preferences DataStore, WorkManager, Coil, and Media3. [AppGraph.kt](../android/app/src/main/java/in/binkgo/atria/AppGraph.kt) owns shared dependencies. The Gradle catalog pins AGP 9.3.2 and Kotlin 2.2.10; the app targets/compiles SDK 37, minimum SDK 24. Gradle daemon tooling requests JDK 25; Java source compatibility is 11.

The backup queue is durable DataStore state; progress is transient and server chunk indices determine resume. WorkManager drains the queue with a foreground notification. Automatic backup is opt-in, limited to selected folders, and supports unmetered-network constraints. A historical spec calling these features deferred is no longer a full inventory.

Occasion and contact sync workers provide native background behavior. Wishes use templates, WhatsApp/SMS intents, and clipboard copy; wished state is local per phone/person/occasion/year. Opening another app or copying text records the action; it does not confirm message delivery.

## API map

| Routes under `/api` | Purpose |
| --- | --- |
| `auth/[...all]`, `telegram/webhook` | Better Auth and Telegram login delivery |
| `onboarding/status`, `onboarding/channels`, `onboarding/select` | Channel discovery, claim, selection |
| `upload/init`, `upload/chunk`, `upload/complete`, `upload/preview` | Resumable file protocol |
| `files/manifest`, `files/media`, `files/[id]` | Native file inventory/media and file deletion |
| `files/[id]/preview`, `files/[id]/chunk/[index]` | Authenticated byte proxies |
| `albums`, `albums/[id]`, `albums/[id]/items`, `albums/[id]/shares` | Album management and grants |
| `shares/[shareId]`, `shared/[token]` | Revocation and public album lookup |
| `albums/[id]/photos/...`, `shared/[token]/photos/...` | Grant-authorized previews/chunks |
| `contacts`, `contacts/[id]`, `contacts/[id]/photo`, `contacts/duplicates` | Contact CRUD, photos, duplicate detection |
| `contacts/sync/plan`, `contacts/sync` | Incremental phone imports |
| `occasions`, `events`, `events/[id]` | Upcoming contact dates and calendar events |
| `contacts/[id]/ledger`, `ledger/[entryId]`, `ledger/balances` | Udhar history, deletion, totals |
| `bills`, `bills/[id]`, `bills/[id]/payments`, `bills/due` | Bill schedules, payments, monthly totals, reminders |

Read each handler for actual methods, validation, pagination, and error responses before extending the contract.

## Local work and verification

```powershell
pnpm install
Copy-Item .env.example .env.local  # only when creating a new local config
pnpm db:up
pnpm db:migrate
pnpm dev
```

[.env.example](../.env.example) and [lib/env.ts](../lib/env.ts) define required `DATABASE_URL`, `BETTER_AUTH_URL`, `BETTER_AUTH_SECRET`, `TELEGRAM_BOT_TOKEN`, `TELEGRAM_BOT_USERNAME`, `TELEGRAM_WEBHOOK_SECRET`, plus optional comma-separated `TRUSTED_ORIGINS`. `OWNER_TELEGRAM_ID` is no longer used. Never include actual local secrets in documentation.

`pnpm telegram:info` reads webhook status. `pnpm telegram:setup <base-url>` changes the bot's webhook; there is one webhook destination per bot, so pointing a shared bot at local development displaces deployment delivery. Use a separate bot for independent environments. Registration and deployment must use the same webhook secret.

Web checks: `pnpm test`, `pnpm lint`, `pnpm exec tsc --noEmit`, `pnpm build`. Vitest runs once via `pnpm test`, watches via `pnpm test:watch`, and uses the Node environment with deterministic test env defaults. Many route tests mock repositories; they do not establish live database or Telegram correctness. Browser rendering/media decoding still needs browser checks.

Android commands from `android/`: `./gradlew.bat :app:testDebugUnitTest`, `./gradlew.bat :app:assembleDebug`. Install with `./gradlew.bat :app:installDebug`; override the deployment via `-Patria.serverUrl=https://example.com` and bot label via `-Patria.telegramBotUsername=...`. JVM tests use JUnit, MockWebServer, Turbine, and Robolectric where needed. Background/process-death behavior needs device verification.

The historical [web verification](superpowers/plans/2026-09-07-previews-downloads-and-background-uploads-verification.md) and [Android spine verification](superpowers/plans/2026-09-07-android-client-spine-verification.md) apply to their dated slices. Their pass counts and manual-check status are not current validation results.

## Skill guide

Treat `.agents/skills/**` as vendored; use the tooling that manages `skills-lock.json` to update them. `.claude/skills/` exposes matching guidance: at review all eight SKILL.md contents match; only `antd` reports a filesystem junction in this Windows checkout, so do not assume every entry is a symlink.

| Skill | When it matters here |
| --- | --- |
| [antd](../.agents/skills/antd/SKILL.md) | Query installed component APIs/demos before web UI changes; use JSON CLI output and lint touched antd code |
| [better-auth-best-practices](../.agents/skills/better-auth-best-practices/SKILL.md) | Existing auth/session/plugin changes; consult documentation matching the resolved version |
| [better-auth-security-best-practices](../.agents/skills/better-auth-security-best-practices/SKILL.md) | Auth rate limits, origins, cookies, secrets, and security changes |
| [create-auth](../.agents/skills/create-auth/SKILL.md) | New authentication setup; current auth is already implemented |
| [frontend-design](../.agents/skills/frontend-design/SKILL.md) | Intentional UI changes; preserve the established Atria palette and typography |
| [email-and-password-best-practices](../.agents/skills/email-and-password-best-practices/SKILL.md) | Only if password auth is explicitly introduced; currently disabled |
| [organization-best-practices](../.agents/skills/organization-best-practices/SKILL.md) | Only if organizations/teams are introduced; current tenancy is per user |
| [two-factor-authentication-best-practices](../.agents/skills/two-factor-authentication-best-practices/SKILL.md) | Only if app-level 2FA is introduced; the plugin is not currently configured |

Generic skill examples do not override this repository's HTTP driver, migration workflow, Telegram-only login, or requested scope. Plan files mention Superpowers execution skills; verify availability when executing a plan, rather than treating their names as evidence that the skills are installed.

## Design index and known documentation drift

Foundations: [Telegram drive](superpowers/specs/2026-09-07-telegram-drive-design.md), [previews/downloads](superpowers/specs/2026-09-07-previews-downloads-and-background-uploads-design.md), [Android spine](superpowers/specs/2026-09-07-android-client-spine-design.md), [durable backup](superpowers/specs/2026-09-08-android-durable-backup-design.md), [contacts/Today/Udhar](superpowers/specs/2026-09-10-contacts-today-and-udhar-design.md), [multi-user login](superpowers/specs/2026-09-18-multi-user-telegram-login-design.md).

September 24 sequence: [wishes](superpowers/specs/2026-09-24-birthday-wishes-design.md) → [bills](superpowers/specs/2026-09-24-bills-and-subscriptions-design.md) → [savings goals](superpowers/specs/2026-09-24-savings-goals-design.md) → [document vault](superpowers/specs/2026-09-24-documents-vault-design.md) → [global search](superpowers/specs/2026-09-24-search-everything-design.md). Specs describe intended behavior; source and current verification determine implementation status.

Known documentation constraint: older specs and comments use single-owner language or list now-implemented Android capabilities as deferred. Preserve their historical rationale while checking current code and this guide before acting.

When updating this document, record what changed, link to the implementation, distinguish planned/implemented/verified, and do not replace unrun checks with inferred success.
