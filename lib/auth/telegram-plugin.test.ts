import { describe, expect, it } from "vitest"
import { betterAuth } from "better-auth"
import { memoryAdapter } from "better-auth/adapters/memory"
import { LOGIN_IDENTIFIER_PREFIX, telegramLogin } from "./telegram-plugin"

/**
 * memoryAdapter keeps these tests database-free, so the whole login flow is
 * verifiable offline — no Neon, no Telegram.
 */
function makeAuth() {
  return betterAuth({
    baseURL: "http://localhost:3000",
    secret: "test-secret-at-least-32-characters-long",
    database: memoryAdapter({}),
    emailAndPassword: { enabled: false },
    user: {
      additionalFields: {
        telegramId: { type: "string", required: false, input: false },
        telegramUsername: { type: "string", required: false, input: false },
      },
    },
    plugins: [telegramLogin({ botUsername: "vdrive_test_bot" })],
  })
}

describe("telegram/start", () => {
  it("returns a deep link pointing at the configured bot", async () => {
    const auth = makeAuth()

    const result = await auth.api.telegramStart({ body: {} })

    expect(result.url).toBe(`https://t.me/vdrive_test_bot?start=${result.nonce}`)
  })

  it("mints a nonce with at least 128 bits of entropy in the base64url alphabet", async () => {
    const auth = makeAuth()

    const { nonce } = await auth.api.telegramStart({ body: {} })

    expect(nonce).toMatch(/^[A-Za-z0-9_-]+$/)
    expect(nonce.length).toBeGreaterThanOrEqual(22)
  })

  it("never returns the same nonce twice", async () => {
    const auth = makeAuth()

    const first = await auth.api.telegramStart({ body: {} })
    const second = await auth.api.telegramStart({ body: {} })

    expect(first.nonce).not.toBe(second.nonce)
  })

  it("stores a pending verification row the webhook can find", async () => {
    const auth = makeAuth()

    const { nonce } = await auth.api.telegramStart({ body: {} })

    const ctx = await auth.$context
    const row = await ctx.internalAdapter.findVerificationValue(`${LOGIN_IDENTIFIER_PREFIX}${nonce}`)
    expect(row).not.toBeNull()
    expect(JSON.parse(row!.value)).toEqual({ status: "pending" })
  })

  it("expires the nonce five minutes out", async () => {
    const auth = makeAuth()

    const before = Date.now()
    const { nonce, expiresAt } = await auth.api.telegramStart({ body: {} })

    const ctx = await auth.$context
    const row = await ctx.internalAdapter.findVerificationValue(`${LOGIN_IDENTIFIER_PREFIX}${nonce}`)
    const ttl = new Date(row!.expiresAt).getTime() - before
    expect(ttl).toBeGreaterThan(4 * 60 * 1000)
    expect(ttl).toBeLessThanOrEqual(5 * 60 * 1000 + 1000)
    expect(new Date(expiresAt).getTime()).toBeGreaterThan(before)
  })
})
