import { describe, expect, it } from "vitest"
import { betterAuth } from "better-auth"
import { memoryAdapter } from "better-auth/adapters/memory"
import { LOGIN_IDENTIFIER_PREFIX, telegramLogin } from "./telegram-plugin"

/**
 * memoryAdapter keeps these tests database-free, so the whole login flow is
 * verifiable offline — no Neon, no Telegram.
 */
function makeAuth(ownerTelegramId = "42") {
  return betterAuth({
    baseURL: "http://localhost:3000",
    secret: "test-secret-at-least-32-characters-long",
    // The memory adapter throws "Model X not found" on reads unless every
    // model exists up front, so declare them all as empty.
    database: memoryAdapter({ user: [], session: [], account: [], verification: [] }),
    emailAndPassword: { enabled: false },
    user: {
      additionalFields: {
        telegramId: { type: "string", required: false, input: false },
        telegramUsername: { type: "string", required: false, input: false },
      },
    },
    plugins: [telegramLogin({ botUsername: "atria_test_bot", ownerTelegramId })],
  })
}

describe("telegram/start", () => {
  it("returns a deep link pointing at the configured bot", async () => {
    const auth = makeAuth()

    const result = await auth.api.telegramStart({ body: {} })

    expect(result.url).toBe(`https://t.me/atria_test_bot?start=${result.nonce}`)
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

describe("telegram/bind", () => {
  it("binds a Telegram id to a pending nonce", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })

    const result = await auth.api.telegramBind({
      body: { nonce, telegramId: "42", username: "vikas", firstName: "Vikas" },
    })

    expect(result).toEqual({ bound: true })
  })

  it("refuses an unknown nonce, so a guessed nonce cannot create a login", async () => {
    const auth = makeAuth()

    const result = await auth.api.telegramBind({
      body: { nonce: "aaaaaaaaaaaaaaaaaaaaaa", telegramId: "42" },
    })

    expect(result).toEqual({ bound: false })
  })

  it("refuses to rebind an already bound nonce", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "42" } })

    const result = await auth.api.telegramBind({ body: { nonce, telegramId: "99" } })

    expect(result).toEqual({ bound: false })
  })
})

describe("telegram/status", () => {
  it("reports pending before the user taps Start", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })

    const result = await auth.api.telegramStatus({ query: { nonce } })

    expect(result.status).toBe("pending")
  })

  it("reports expired for an unknown nonce without revealing anything else", async () => {
    const auth = makeAuth()

    const result = await auth.api.telegramStatus({ query: { nonce: "aaaaaaaaaaaaaaaaaaaaaa" } })

    expect(result).toEqual({ status: "expired" })
  })

  it("creates a user with the Telegram id once bound", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "42", username: "vikas", firstName: "Vikas" } })

    const result = await auth.api.telegramStatus({ query: { nonce } })

    expect(result.status).toBe("ok")
    const ctx = await auth.$context
    const owner = await ctx.internalAdapter.findAccountOwnerByKey({ providerId: "telegram", accountId: "42" })
    expect(owner?.kind).toBe("owned")
    expect(owner?.kind === "owned" ? owner.user : null).toMatchObject({
      telegramId: "42",
      telegramUsername: "vikas",
      name: "Vikas",
    })
  })

  it("reuses the existing user on a second login instead of duplicating", async () => {
    const auth = makeAuth()

    const first = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce: first.nonce, telegramId: "42" } })
    await auth.api.telegramStatus({ query: { nonce: first.nonce } })

    const second = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce: second.nonce, telegramId: "42" } })
    await auth.api.telegramStatus({ query: { nonce: second.nonce } })

    const ctx = await auth.$context
    const users = await ctx.internalAdapter.listUsers()
    expect(users.filter((u) => (u as { telegramId?: string }).telegramId === "42")).toHaveLength(1)
  })

  it("consumes the nonce, so replaying it cannot mint a second session", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "42" } })

    await auth.api.telegramStatus({ query: { nonce } })
    const replay = await auth.api.telegramStatus({ query: { nonce } })

    expect(replay).toEqual({ status: "expired" })
  })

  it("never returns the Telegram id to the caller", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "42" } })

    const result = await auth.api.telegramStatus({ query: { nonce } })

    expect(JSON.stringify(result)).not.toContain("42")
  })
})

/**
 * Atria is single-tenant: one deployment serves exactly one Telegram account.
 * The gate lives here rather than in a route guard because this is the only
 * code path that can bring a user row into existence — `emailAndPassword` is
 * off and Telegram is the only provider, so if `createOAuthUser` is
 * unreachable for a stranger, a second user is not merely blocked but
 * unrepresentable.
 */
describe("single-tenant owner gate", () => {
  it("refuses a Telegram account that is not the configured owner", async () => {
    const auth = makeAuth("42")
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "99", username: "stranger" } })

    const result = await auth.api.telegramStatus({ query: { nonce } })

    expect(result).toEqual({ status: "forbidden" })
  })

  it("provisions no user for a non-owner, so a second account cannot exist", async () => {
    const auth = makeAuth("42")
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "99" } })

    await auth.api.telegramStatus({ query: { nonce } })

    const ctx = await auth.$context
    expect(await ctx.internalAdapter.listUsers()).toHaveLength(0)
  })

  it("mints no session for a non-owner", async () => {
    const auth = makeAuth("42")
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "99" } })

    const response = await auth.handler(
      new Request(`http://localhost:3000/api/auth/telegram/status?nonce=${encodeURIComponent(nonce)}`),
    )

    expect(response.headers.get("set-cookie")).toBeNull()
  })

  it("consumes the nonce even when it rejects, so a refusal cannot be replayed", async () => {
    const auth = makeAuth("42")
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "99" } })

    await auth.api.telegramStatus({ query: { nonce } })
    const replay = await auth.api.telegramStatus({ query: { nonce } })

    expect(replay).toEqual({ status: "expired" })
  })

  it("still lets an owner who already has a user row sign in again", async () => {
    const auth = makeAuth("42")

    const first = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce: first.nonce, telegramId: "42" } })
    expect((await auth.api.telegramStatus({ query: { nonce: first.nonce } })).status).toBe("ok")

    const second = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce: second.nonce, telegramId: "42" } })

    expect((await auth.api.telegramStatus({ query: { nonce: second.nonce } })).status).toBe("ok")
  })

  it("does not leak which account the deployment belongs to", async () => {
    const auth = makeAuth("42")
    const { nonce } = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce, telegramId: "99" } })

    const result = await auth.api.telegramStatus({ query: { nonce } })

    expect(JSON.stringify(result)).not.toContain("42")
    expect(JSON.stringify(result)).not.toContain("99")
  })
})

describe("telegram/start over real HTTP", () => {
  // auth.api.* bypasses HTTP entirely, which is how the original 415 got
  // through code review and the test suite. These go through auth.handler so
  // the transport is exercised the way the browser exercises it.
  it("serves a POST carrying an empty JSON body — the shape the client sends", async () => {
    const auth = makeAuth()

    const response = await auth.handler(
      new Request("http://localhost:3000/api/auth/telegram/start", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: "{}",
      }),
    )

    expect(response.status).toBe(200)
    const body = (await response.json()) as { nonce: string; url: string }
    expect(body.url).toBe(`https://t.me/atria_test_bot?start=${body.nonce}`)
  })

  it("serves a GET status request over HTTP", async () => {
    const auth = makeAuth()
    const { nonce } = await auth.api.telegramStart({ body: {} })

    const response = await auth.handler(
      new Request(`http://localhost:3000/api/auth/telegram/status?nonce=${nonce}`),
    )

    expect(response.status).toBe(200)
    await expect(response.json()).resolves.toEqual({ status: "pending" })
  })
})
