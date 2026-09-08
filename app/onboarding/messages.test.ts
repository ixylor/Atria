import { describe, expect, it } from "vitest"
import { errorSlugFrom, onboardingErrorMessage } from "./messages"

const SLUGS = [
  "not-a-channel",
  "bot-not-admin",
  "already-claimed",
  "telegram-unreachable",
  "channel-not-found",
]

describe("onboardingErrorMessage", () => {
  it("tells the admin case what to actually do", () => {
    expect(onboardingErrorMessage("bot-not-admin")).toBe(
      "Add the bot as an admin of that channel first",
    )
  })

  it("gives every agreed slug its own wording", () => {
    const wordings = SLUGS.map(onboardingErrorMessage)

    expect(new Set(wordings).size).toBe(SLUGS.length)
  })

  /**
   * The whole point of this module: a user must never be shown "bot-not-admin"
   * or "502". A slug leaking through would most likely arrive via an
   * unrecognised code, so that is the case worth pinning.
   */
  it("never echoes an unknown slug back to the user", () => {
    for (const slug of ["kaboom", "", undefined, "502"]) {
      const wording = onboardingErrorMessage(slug)

      expect(wording).toBe("That did not work. Try again.")
      if (slug) expect(wording).not.toContain(slug)
    }
  })

  it("keeps the wording free of slugs and status codes", () => {
    for (const slug of SLUGS) {
      expect(onboardingErrorMessage(slug)).not.toMatch(/-|\d{3}/)
    }
  })
})

describe("errorSlugFrom", () => {
  it("reads the agreed error shape", () => {
    expect(errorSlugFrom({ error: "bot-not-admin" })).toBe("bot-not-admin")
  })

  it("returns nothing for a body that carries no slug", () => {
    for (const body of [null, undefined, "", 7, {}, { error: 404 }, { ok: true }]) {
      expect(errorSlugFrom(body)).toBeUndefined()
    }
  })
})
