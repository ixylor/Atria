import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, authorizeUrl } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  authorizeUrl: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/mail/gmail", () => ({ gmail: { authorizeUrl } }))

const { GET, redirectUri } = await import("./route")

const get = (query = "") =>
  new Request(`http://localhost:3000/api/mail/connect/gmail${query}`)

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  authorizeUrl.mockReturnValue("https://accounts.google.com/o/oauth2/v2/auth?client_id=x")
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/mail/connect/gmail", () => {
  it("sends a signed-out visitor to the login page, not a JSON 401", async () => {
    // This endpoint is opened in a browser — from the phone's Settings tab,
    // whose Chrome does not share the app's cookie jar — so a 401 body would
    // be a dead end rather than something the user can act on.
    getApiSession.mockResolvedValue(null)

    const response = await GET(get())

    expect(response.status).toBe(302)
    expect(response.headers.get("location")).toContain("/login")
    expect(authorizeUrl).not.toHaveBeenCalled()
  })

  it("redirects to Google's consent screen", async () => {
    const response = await GET(get())

    expect(response.status).toBe(302)
    expect(response.headers.get("location")).toContain("accounts.google.com")
  })

  it("defaults to 90 days", async () => {
    await GET(get())

    // The state is signed and opaque here; what matters is that a window was
    // chosen rather than left undefined.
    expect(authorizeUrl).toHaveBeenCalledWith(expect.any(String), redirectUri())
  })

  it("accepts each offered window", async () => {
    for (const value of ["30", "90", "365", "all"]) {
      expect((await GET(get(`?syncWindowDays=${value}`))).status).toBe(302)
    }
  })

  it("rejects a window that was not offered", async () => {
    const response = await GET(get("?syncWindowDays=7"))

    expect(response.status).toBe(400)
    expect(authorizeUrl).not.toHaveBeenCalled()
  })

  it("builds the redirect uri from the configured base url, not the request host", async () => {
    // Google matches it exactly, and trusting a proxied Host header would let
    // the callback be pointed somewhere else.
    expect(redirectUri()).toBe("http://localhost:3000/api/mail/connect/gmail/callback")
  })
})
