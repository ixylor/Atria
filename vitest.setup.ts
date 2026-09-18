// Tests must never depend on a developer's real .env.local. Every test run
// gets deterministic fake secrets; anything already set (CI) wins.
process.env.DATABASE_URL ??= "postgresql://test:test@localhost/test"
process.env.BETTER_AUTH_SECRET ??= "test-secret-at-least-32-characters-long"
process.env.BETTER_AUTH_URL ??= "http://localhost:3000"
process.env.TELEGRAM_BOT_TOKEN ??= "123456:TEST-TOKEN"
process.env.TELEGRAM_BOT_USERNAME ??= "atria_test_bot"
process.env.TELEGRAM_WEBHOOK_SECRET ??= "test-webhook-secret"
process.env.OWNER_TELEGRAM_ID ??= "42"
