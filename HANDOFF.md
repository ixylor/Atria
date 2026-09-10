# Atria — handoff

Paste this to the next agent before asking for changes.

## The project

**Atria** — a private personal space for one person. File bytes live in a
Telegram channel the owner controls; everything else is Postgres via
Drizzle. Single-tenant by construction.

- Repo: `C:\Users\VikasPatel\Documents\playground\v-drive`
- Branch: **`feat/contacts-phase-1`** (15 commits ahead of `main`, not merged)
- Web: Next.js 16 / React 19 / Tailwind v4 / antd v6, pnpm
- Android: `android/`, Compose, package `in.binkgo.atria`, minSdk 24

**Read `CLAUDE.md` and `AGENTS.md` first.** They carry hard constraints that
are not obvious from the code.

## Non-negotiable constraints

1. **Never call `db.transaction()`.** The Neon HTTP driver has none, and
   `lib/db/driver-constraints.test.ts` fails the build on any occurrence.
   Use `db.batch([...])`, generating ids with `randomUUID()` because batch
   statements cannot read each other's results.
2. **Migrations: `pnpm db:migrate`, never `drizzle-kit migrate`** (the latter
   picks Neon's websocket driver and silently applies nothing locally).
3. **`.env.local` points at PRODUCTION Neon.** The user chose to keep it that
   way. `pnpm db:migrate` hits the real database — **ask before running it.**
4. **Do not weaken the single-tenant gate** in `lib/auth/telegram-plugin.ts`,
   and do not add a sign-up route.
5. **`minSdk 24` with no core-library desugaring** → `java.time` is unusable
   on Android. Use `Calendar` / `SimpleDateFormat`. Several files already
   explain this in comments.
6. Consult `node_modules/next/dist/docs/` rather than remembered Next APIs.
7. antd 6 changed APIs — use the `antd` CLI skill, don't guess.

## What was built (all working)

### Server — complete, tested, deployed schema

Migrations `0006`, `0007`, `0008` are **applied to production Neon** and
verified. Tables: `contact`, `contact_field`, `contact_photo`,
`ledger_entry`.

| Endpoint | |
|---|---|
| `GET/POST /api/contacts` | list (search + keyset cursor), create |
| `GET/PATCH/DELETE /api/contacts/[id]` | read, wholesale update, soft delete |
| `POST/GET/DELETE /api/contacts/[id]/photo` | `?variant=original\|preview` |
| `GET/POST /api/contacts/[id]/ledger` | entries + running balance, add |
| `GET /api/ledger/balances` | non-zero balances + per-currency totals |
| `DELETE /api/ledger/[entryId]` | soft delete |
| `GET /api/occasions?days=N&today=…` | birthdays, anniversaries, custom dates |
| `POST /api/contacts/sync/plan` | phone sends hashes → server names stale keys |
| `POST /api/contacts/sync` | batched upsert on `sourceKey` |

Key design decisions, all documented in code:

- **Partial dates.** A birthday may have no year. Stored as a real `date` in
  placeholder year **2000** (a leap year, so 29 Feb survives) plus a
  `hasYear` boolean. Wire format is `yyyy-mm-dd` or `--MM-dd`. 29 Feb is
  observed on **28 Feb** in common years. See `lib/contacts/dates.ts` and
  Android's `PartialDate.kt` — the two must agree.
- **No `settled` flag on udhar.** Settling is an entry in the opposite
  direction, so partial repayment is the ordinary case and the repayment
  date survives. Amounts are integer **paise** (`bigint`), never floats.
- **Contact fields** are a side table `(kind, label, value, position)`;
  `PATCH` replaces them wholesale. Addresses are formatted text, not split.
- **Occasions are computed in TypeScript, not SQL** — a month/day predicate
  can't use an index anyway, and this keeps the 29 Feb rule in one place.
- **Sync hash is opaque to the server**: a change token, not an integrity
  check. Wrong hash = missed update, never corruption. "Resync everything"
  ignores hashes and is the escape hatch.
- Sync **never deletes** and never touches a contact with a null `sourceKey`
  (i.e. one created in Atria).
- A **manual** contact photo is never overwritten by a device sync.

### Android — complete

Four tabs, **floating** bar (rounded, shadowed, hovering over content):
**Today · People · Atria · You**

- **Today** — occasions today, then the next fortnight, then an udhar card
  split owed-to-you / you-owe. Most days are empty; the empty state is
  deliberately calm, not error-shaped.
- **People** — search, avatars, detail with photo, tap-to-dial/mail, edit
  form, udhar panel with balance / add / settle up.
- **Atria** — what's on the server, plus a "Back up photos" button that
  opens the phone's grid as a picker.
- **You** — grouped settings: Account · Photos & backup · Contacts ·
  Storage · Advanced, sign-out last.

Sync: daily `ContactSyncWorker` + "Sync now" / "Resync everything".
Reminders: daily `OccasionWorker` delayed to the next 09:00, own channel at
`IMPORTANCE_DEFAULT`, with a local `contact:kind:year` record so a re-run
the same day stays silent.

## Verification commands

```bash
pnpm test            # 546 passing, 60 files
npx tsc --noEmit     # clean
pnpm lint            # clean

cd android
./gradlew.bat :app:compileDebugKotlin
./gradlew.bat :app:testDebugUnitTest   # 133 passing
./gradlew.bat :app:assembleDebug       # app-debug.apk ~16.5 MB
```

On Windows run gradle through **PowerShell**, not Git Bash (`/c/...` path
mangling makes `cmd /c gradlew.bat` exit silently without building).

## Known gaps / deliberate omissions

1. **No web UI for any of this.** `app/api/**` is complete; there is no
   `app/(shell)`, no `/today`, no `/contacts`. The user asked for
   "app and APIs only, no web integration yet". The plan was a route group
   with a left rail, moving `/drive` and `/albums` under it. **`dayjs` must
   be added as a direct dependency** if antd `DatePicker` is used — pnpm's
   strict isolation hides antd's own copy (same trap as
   `@ant-design/cssinjs`, which CLAUDE.md documents).
2. **Device contact photos are not synced.** `/api/contacts/sync` returns
   counts, not the server ids `uploadPhoto` needs, so the worker cannot
   match a device photo to a server contact. Fix is small: return ids from
   `/sync`. Uploading a photo from inside the app works today.
   `photoFingerprint` is already part of `ContactHash`, so a changed picture
   already marks the contact stale.
3. **Album feature deleted from Android** (screens, repository, sharing,
   tests). The **server endpoints still exist** — bringing it back is a UI
   question, not a migration. Note: the auto-backup *folder* chooser also
   uses a type called `Album`; those are MediaStore buckets and must keep
   working.
4. **Dead code:** `GalleryViewModel` still has `openAlbum`/`clearAlbum`/
   `albumFilter` with no entry point. Harmless; removing it means surgery on
   `GalleryScreen` for no user-visible gain.
5. **Face grouping / "photos of this person" was explicitly cut** from the
   design. Manual tagging was the recommended cheap version if it returns.
6. The user's **`in.binkgo.vdrive` → `in.binkgo.atria` rename is staged but
   uncommitted** in the working tree, alongside modified `CLAUDE.md`,
   `README.md` and various web files. **That is the user's own in-flight
   work — do not commit or revert it.** Commit only your own paths, by
   explicit path, never `git add -A` at the repo root.

## Design docs

`docs/superpowers/specs/2026-09-10-contacts-today-and-udhar-design.md` and
`docs/superpowers/plans/2026-09-10-contacts-phase-1-schema-and-crud.md`.
**Both are gitignored** (`docs/superpowers/specs/` and `plans/` are local
working notes) — they exist on disk but not in git.

## House style

- KDoc/comments explain **why**, never what. The codebase is unusually
  heavily commented with rationale; match it or the new code stands out.
- Repositories return **null/false on failure, never throw** — screens must
  keep "couldn't reach the server" distinguishable from "you have nothing",
  or an outage reads as data loss.
- Route handlers: `runtime = "nodejs"`, `getApiSession` → 401, Zod schema
  exported from the route file, dynamic params typed
  `context: { params: Promise<{ id: string }> }`.
- A missing row and another owner's row **answer identically** (404), so the
  API can't be used to probe for ids.
- Tests are colocated `*.test.ts`. TDD: write the failing test first.
- Commit messages end with the `Co-Authored-By` line the session specifies.
  **Never add AI attribution beyond that** (the user has a standing memory
  about this).
