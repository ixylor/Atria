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
    plugins: [telegramLogin({ botUsername: "atria_test_bot" })],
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

describe("multiple independent users", () => {
  it("lets two different Telegram accounts each sign in and get their own user", async () => {
    const auth = makeAuth()

    const first = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce: first.nonce, telegramId: "42", username: "vikas" } })
    const firstResult = await auth.api.telegramStatus({ query: { nonce: first.nonce } })

    const second = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce: second.nonce, telegramId: "99", username: "stranger" } })
    const secondResult = await auth.api.telegramStatus({ query: { nonce: second.nonce } })

    expect(firstResult.status).toBe("ok")
    expect(secondResult.status).toBe("ok")

    const ctx = await auth.$context
    const users = await ctx.internalAdapter.listUsers()
    const telegramIds = users.map((u) => (u as { telegramId?: string }).telegramId)
    expect(telegramIds).toContain("42")
    expect(telegramIds).toContain("99")
    expect(users).toHaveLength(2)
  })

  it("mints an independent session for each account", async () => {
    const auth = makeAuth()

    const first = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce: first.nonce, telegramId: "42" } })
    const firstResponse = await auth.handler(
      new Request(`http://localhost:3000/api/auth/telegram/status?nonce=${encodeURIComponent(first.nonce)}`),
    )
    expect(firstResponse.headers.get("set-cookie")).not.toBeNull()

    const second = await auth.api.telegramStart({ body: {} })
    await auth.api.telegramBind({ body: { nonce: second.nonce, telegramId: "99" } })
    const secondResponse = await auth.handler(
      new Request(`http://localhost:3000/api/auth/telegram/status?nonce=${encodeURIComponent(second.nonce)}`),
    )
    expect(secondResponse.headers.get("set-cookie")).not.toBeNull()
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
