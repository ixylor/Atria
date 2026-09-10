// Tests must never depend on a developer's real .env.local. Every test run
// gets deterministic fake secrets; anything already set (CI) wins.
process.env.DATABASE_URL ??= "postgresql://test:test@localhost/test"
process.env.BETTER_AUTH_SECRET ??= "test-secret-at-least-32-characters-long"
process.env.BETTER_AUTH_URL ??= "http://localhost:3000"
process.env.TELEGRAM_BOT_TOKEN ??= "123456:TEST-TOKEN"
process.env.TELEGRAM_BOT_USERNAME ??= "atria_test_bot"
process.env.TELEGRAM_WEBHOOK_SECRET ??= "test-webhook-secret"
process.env.OWNER_TELEGRAM_ID ??= "42"
// Mail. A deterministic 32-byte key, so token encryption round-trips in tests
// without a developer having generated one.
process.env.MAIL_TOKEN_KEY ??= Buffer.alloc(32, 7).toString("base64")
process.env.GOOGLE_CLIENT_ID ??= "test-google-client-id"
process.env.GOOGLE_CLIENT_SECRET ??= "test-google-client-secret"
process.env.AZURE_OPENAI_ENDPOINT ??= "https://test.openai.azure.com"
process.env.AZURE_OPENAI_DEPLOYMENT ??= "test-deployment"
process.env.AZURE_OPENAI_VERSION ??= "2024-10-21"
process.env.AZURE_OPENAI_API_KEY ??= "test-azure-key"
