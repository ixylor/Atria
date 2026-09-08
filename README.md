# v-drive

A Google Drive-like file manager that keeps file bytes in Telegram and
everything else in Postgres. Sign-in is a Telegram bot deep link — no
passwords, no email.

Design and rationale: [`docs/superpowers/specs/2026-09-07-telegram-drive-design.md`](docs/superpowers/specs/2026-09-07-telegram-drive-design.md)

**Current state:** authentication works end to end. Upload, download, a
background upload queue, and a preview-driven media grid are implemented
and unit-tested; see
[the verification doc](docs/superpowers/plans/2026-09-07-previews-downloads-and-background-uploads-verification.md)
for what has and hasn't been checked in a real browser. Sharing is specced
but not built.

## Getting started

```bash
pnpm install
cp .env.example .env.local   # then fill it in, see below
pnpm db:migrate
pnpm dev
```

### Secrets

```bash
openssl rand -base64 32   # BETTER_AUTH_SECRET
openssl rand -hex 32      # TELEGRAM_WEBHOOK_SECRET
```

`DATABASE_URL` is a Neon Postgres connection string.

### Creating the bot

1. Message [@BotFather](https://t.me/botfather) and send `/newbot`. Put the
   token in `TELEGRAM_BOT_TOKEN` and the username (no `@`) in
   `TELEGRAM_BOT_USERNAME`.
2. Each user creates their own **private channel** and adds the bot as an
   admin with "Post messages". No channel is configured here: the bot cannot
   list the chats it belongs to, so a channel becomes known only from the
   `my_chat_member` update fired when the bot is added, or from the user
   naming it at `POST /api/onboarding/channels`.

### Registering the webhook

Telegram delivers webhooks to one public HTTPS URL, and the deployment is
that URL:

```bash
pnpm telegram:setup https://v-drive-eight.vercel.app
```

The setup script verifies the token matches `TELEGRAM_BOT_USERNAME`,
registers the webhook with the secret token, and confirms it stuck via
`getWebhookInfo`.

`TELEGRAM_WEBHOOK_SECRET` must be the same value in `.env.local` (which is
what the script registers) and in the deployment's environment (which is what
validates each delivery). If they differ, every update is rejected with 401
and the bot silently does nothing.

**The webhook is a single global setting on the bot.** Pointing it anywhere
leaves every other environment receiving nothing, which is why local
development does not get its own tunnel: it would take the webhook away from
the deployment. Run against the deployment, or give local work a second bot
from BotFather with its own token.

When Telegram login stops working, check this first:

```bash
pnpm telegram:info
```

It prints the registered URL, the number of undelivered updates, and the last
delivery error — which is usually the whole diagnosis.

### Pointing the Android app somewhere else

The app talks to the deployment by default. To aim a build at another server:

```bash
./gradlew :app:installDebug -Pvdrive.serverUrl=https://example.com
```

A saved address whose host is a temporary tunnel is ignored at runtime and
the build default is used instead — those URLs die when the tunnel does, and
an install still holding one looks broken rather than misconfigured.

## Commands

```bash
pnpm dev              # dev server (Turbopack)
pnpm build            # production build
pnpm test             # vitest
pnpm lint             # eslint
pnpm db:generate      # create a migration from schema changes
pnpm db:migrate       # apply migrations
pnpm auth:generate    # regenerate lib/db/schema/auth.ts after auth config changes
pnpm telegram:setup   # register the bot webhook
antd lint ./app       # catch deprecated antd 6 APIs (needs @ant-design/cli)
```

## Things that will bite you

**Chunks are 4 MiB and that is not arbitrary.** Vercel caps request bodies
at ~4.5 MB and Telegram's `getFile` caps *downloads* at 20 MB, so one size
has to satisfy both directions. Raising it breaks downloads.

**Telegram's rate limit is per chat, not per bot** — roughly 1 message/second
and 20/minute per channel. That puts sustained upload at ~80 MB/min through
a single channel — but the channel is now per user, so that ceiling is each
user's own rather than one shared across the deployment.

**`chunk.fileId` is a cache, not a pointer.** Telegram does not document
`file_id` as permanent; the durable reference is `(chatId, messageId)`, and
a lost `file_id` is recovered with `copyMessage`.

**The browser must never receive a Telegram file URL.** It embeds the bot
token, so all bytes proxy through route handlers.

**antd ships no `"use client"` directives.** Importing antd components into a
Server Component gives React undefined element types and a 500. Keep antd in
client components and pass plain data down.

**The webhook secret check is not optional.** Without verifying
`X-Telegram-Bot-Api-Secret-Token`, anyone who finds the webhook URL can forge
a login as any Telegram user.

**Previews are generated in the browser, not on the server, on purpose.**
`app/_components/preview.ts` decodes the image/video and draws a capped,
re-encoded JPEG at upload time, and that single preview is stored as one
Telegram message. There is deliberately no server-side image decoding —
decoding untrusted image data server-side is exactly the risk this design
avoids — which is why the preview route receives width/height as query
params (`?w=&h=`) instead of reading them off the bytes itself.

**Downloads reassemble in memory.** `downloadFile` pulls every chunk through
the proxy and assembles one `Blob` client-side, warning above 100 MB
(`LARGE_DOWNLOAD_WARN_BYTES`) before proceeding. Streaming download (File
System Access, a Service Worker) is deferred — see the design spec's
Decisions table.

**Background uploads survive navigation, not a reload.** The upload queue
(`app/_components/upload-queue-provider.tsx`) lives in React state rooted at
the app layout, so it keeps running across client-side route changes but is
gone after a hard reload. Re-dropping the same file resumes it rather than
restarting from byte 0, because `/api/upload/init` returns the chunk indices
already received for that node.

**Don't raise `MAX_PREVIEW_BYTES` above 100 KB.** It's a deliberate cap from
`docs/superpowers/specs/2026-09-07-previews-downloads-and-background-uploads-design.md`
("Preview bytes" in the Decisions table), sized so a grid full of tiles stays
cheap to load. Raising it makes every `/drive` page load proportionally more
expensive.
