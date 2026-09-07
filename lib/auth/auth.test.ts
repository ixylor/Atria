import { describe, expect, it } from "vitest"
import { auth } from "./index"

describe("auth instance", () => {
  it("answers the health endpoint", async () => {
    const response = await auth.handler(new Request("http://localhost:3000/api/auth/ok"))
    expect(response.status).toBe(200)
    await expect(response.json()).resolves.toMatchObject({ ok: true })
  })

  it("declares telegramId as an additional user field so it can be queried", () => {
    expect(auth.options.user?.additionalFields?.telegramId).toMatchObject({
      type: "string",
      required: false,
    })
  })

  it("disables email and password sign-in — Telegram is the only method", () => {
    expect(auth.options.emailAndPassword?.enabled).toBeFalsy()
  })
})
