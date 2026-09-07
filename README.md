# v-drive

A Google Drive-like file manager that keeps file bytes in Telegram and
everything else in Postgres. Sign-in is a Telegram bot deep link — no
passwords, no email.

Design and rationale: [`docs/superpowers/specs/2026-09-07-telegram-drive-design.md`](docs/superpowers/specs/2026-09-07-telegram-drive-design.md)

**Current state:** authentication works end to end. Upload, download, and
sharing are specced but not built.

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
2. Create a **private channel**, add the bot as an admin with "Post
   messages", and put its id in `TELEGRAM_STORAGE_CHAT_ID`. The id is
   negative, like `-1001234567890`; forward any channel message to
   [@userinfobot](https://t.me/userinfobot) to find it.

### Registering the webhook

Telegram only delivers webhooks to a public HTTPS URL, so local development
needs a tunnel:

```bash
pnpm dev                                     # terminal 1
ngrok http 3000                              # terminal 2
pnpm telegram:setup https://<id>.ngrok-free.app   # terminal 3
```

The setup script verifies the token matches `TELEGRAM_BOT_USERNAME`,
registers the webhook with the secret token, confirms it stuck via
`getWebhookInfo`, and seeds `storage_channel`.

**Keep using `http://localhost:3000` in your browser** — only Telegram needs
the tunnel. The login flow is inbound-only over the public URL: the browser
polls `localhost`, the deep link goes out to `t.me`, and the tunnel carries
nothing but Telegram's webhook POST. Browsing through the tunnel instead
would mismatch `BETTER_AUTH_URL` (breaking cookies and origin checks) and,
on ngrok's free tier, hit the browser interstitial.

So: open `http://localhost:3000`, click **Continue with Telegram**, and tap
**Start** in the bot.

On ngrok's free tier the URL changes every restart, and Telegram keeps
posting to the old one. Re-run `pnpm telegram:setup <new-url>` after each
restart — or use a reserved domain (`ngrok http --url=<your>.ngrok-free.app 3000`)
and register it once.

## Commands

```bash
pnpm dev              # dev server (Turbopack)
pnpm build            # production build
pnpm test             # vitest
pnpm lint             # eslint
pnpm db:generate      # create a migration from schema changes
pnpm db:migrate       # apply migrations
pnpm auth:generate    # regenerate lib/db/schema/auth.ts after auth config changes
pnpm telegram:setup   # register the bot webhook + seed the storage channel
antd lint ./app       # catch deprecated antd 6 APIs (needs @ant-design/cli)
```

## Things that will bite you

**Chunks are 4 MiB and that is not arbitrary.** Vercel caps request bodies
at ~4.5 MB and Telegram's `getFile` caps *downloads* at 20 MB, so one size
has to satisfy both directions. Raising it breaks downloads.

**Telegram's rate limit is per chat, not per bot** — roughly 1 message/second
and 20/minute per channel. That puts sustained upload at ~80 MB/min through
a single channel. `storage_channel` exists so throughput can be raised by
adding channels rather than by changing the schema.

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
