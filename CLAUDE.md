# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

@AGENTS.md

For a source-based project map, feature status, skill guide, and known documentation drift, read [docs/KNOWLEDGE.md](docs/KNOWLEDGE.md).

## Commands

Package manager is **pnpm** (pinned via `packageManager: pnpm@10.25.0`).

```bash
pnpm dev      # next dev
pnpm build    # next build
pnpm start    # next start (serves the production build)
pnpm lint     # eslint (flat config, no path arg needed)
npx tsc --noEmit   # typecheck; tsconfig is noEmit-only, Next does the compiling
pnpm test     # vitest

pnpm db:up       # local Postgres + Neon HTTP proxy in Docker
pnpm db:migrate  # apply migrations (scripts/migrate.mjs, NOT drizzle-kit migrate)
pnpm db:down     # stop the database, keeping data
```

## Architecture

**Atria** — a private, multi-user personal space. File bytes for each user live in a Telegram channel that user connects and controls; everything else is Postgres via Drizzle. Sign-in is a Telegram bot deep link (Better Auth plus the custom `telegramLogin` plugin in `lib/auth/`). Everything lives in `app/` (App Router) and `lib/`; there is no `src/` and no `pages/`. `@/*` maps to the repo root. `android/` holds a Compose client (`in.binkgo.atria`).

**Any Telegram account may sign in — first sign-in is sign-up.** The flow lives in `lib/auth/telegram-plugin.ts`: `telegramStatus` finds an existing user by Telegram id, or creates one with `createOAuthUser` if none exists yet — there is no separate registration endpoint. `emailAndPassword` stays disabled and Telegram remains the only provider. There is no admin or owner role; every account, including the first one ever created, is an ordinary user with the same features.

`ownerId` columns throughout the schema (`contact`, `node`, `event`, `ledger_entry`, `album`, `storage_channel`, …) are the actual multi-tenant partitioning key — every query that reads or writes user data must filter by the authenticated user's id. Public share endpoints authorize by an opaque per-share token rather than by `ownerId` directly, but the album a token resolves to still belongs to exactly one `ownerId`.

**The database driver is the same in both environments, on purpose.** Production is Neon over HTTP; local development is Postgres in Docker behind a proxy speaking the same protocol (`docker-compose.yml`). Neon's HTTP driver cannot open a transaction, and `lib/db/driver-constraints.test.ts` fails `pnpm test` on any `db.transaction()` call — so never "fix" local development by swapping in `drizzle-orm/node-postgres`, which would let that bug pass locally and 500 in production. Apply migrations with `pnpm db:migrate`; `drizzle-kit migrate` picks Neon's websocket driver and silently applies nothing against the local proxy.

Versions matter here — this is **Next.js 16 / React 19 / Tailwind v4 / antd v6**, all of which broke conventions from earlier majors. Consult `node_modules/next/dist/docs/` (see AGENTS.md above) rather than relying on remembered Next.js APIs.

Consequences of those versions that are already visible in the code:

- **Route props are globally typed.** `app/layout.tsx` uses `LayoutProps<"/">` — a type Next generates into `.next/types` and injects globally, keyed by the route path. Use `LayoutProps<...>` / `PageProps<...>` instead of hand-writing `{ children: React.ReactNode }` or params types. These types only exist after `next dev`/`next build` has generated them, so a cold clone typechecks only after a build.
- **Tailwind v4 is configured in CSS, not JS.** `app/globals.css` does `@import "tailwindcss"` and declares design tokens in an `@theme inline` block. There is no `tailwind.config.*` — add theme values as CSS custom properties in that block. PostCSS wiring is `@tailwindcss/postcss` in `postcss.config.mjs`.
- **antd v6 needs the SSR registry.** The root layout wraps children in `<AntdRegistry>` from `@ant-design/nextjs-registry` so antd's CSS-in-JS is extracted during SSR instead of flashing unstyled. Keep new antd usage inside that tree, and remember antd components are client components — files using them need `"use client"`. `@ant-design/cssinjs` is a direct dependency on purpose: the registry needs it resolvable from the project root, and pnpm's strict isolation would otherwise hide antd's nested copy and break the build. Don't remove it as "unused".
- Fonts come from `next/font/google`: Archivo for reading and Instrument Serif for display, exposed through the variables consumed by the `@theme inline` block.

## Ant Design

antd 6 changed component APIs enough that remembered v4/v5 usage is unreliable. The `antd` skill in `.agents/skills/antd/` wraps `@ant-design/cli` (`npm i -g @ant-design/cli`), which ships offline metadata for v4–v6. Query it instead of guessing:

```bash
antd info Button --format json        # props for the installed version
antd demo Button basic --format json  # working example to start from
antd token Button --format json       # component design tokens
antd semantic Button --format json    # classNames/styles slots for custom styling
antd doc Table --format json          # full component docs
antd lint ./app --format json         # deprecated / a11y / perf usage
antd doctor                           # project-level antd config + peer-dep health
```

`antd info` → `antd demo` → write code → `antd lint` on what you touched. `antd doctor` is the fast way to catch install/peer problems; it's what surfaced the missing `@ant-design/cssinjs` above.

## Skills

`.agents/skills/` holds vendored skills tracked by `skills-lock.json` (the `antd` CLI skill, Better Auth practices + `create-auth`, and Anthropic's `frontend-design`), installed via `npx skills add <owner>/<repo>`. `.claude/skills/` exposes the same guidance. Better Auth with the custom Telegram plugin is implemented in `lib/auth/`; use the matching skills for changes to that setup. Treat `.agents/skills/**` as vendored: update via the skills tooling that owns `skills-lock.json`, not by hand-editing SKILL.md files.

## AGENTS.md

`AGENTS.md` is regenerated by `next dev` (`node_modules/next/dist/server/lib/generate-agent-files.js`) between its `BEGIN/END:nextjs-agent-rules` markers. Don't try to delete that block — commit it alongside your work instead.
