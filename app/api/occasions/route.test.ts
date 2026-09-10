import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, listOccasionSources } = vi.hoisted(() => ({
  getApiSession: vi.fn(),
  listOccasionSources: vi.fn(),
}))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/contacts/occasion-repository", () => ({ listOccasionSources }))

const { GET, DEFAULT_WINDOW_DAYS, MAX_WINDOW_DAYS } = await import("./route")

const get = (query = "") => new Request(`http://localhost:3000/api/occasions${query}`)

const asha = {
  contactId: "c1",
  displayName: "Asha",
  hasPhoto: false,
  birthday: "1990-09-12",
  birthdayHasYear: true,
  anniversary: null,
  anniversaryHasYear: true,
  customDates: [],
}

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  listOccasionSources.mockResolvedValue([])
})

afterEach(() => vi.clearAllMocks())

describe("GET /api/occasions", () => {
  it("refuses an anonymous caller", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await GET(get())).status).toBe(401)
    expect(listOccasionSources).not.toHaveBeenCalled()
  })

  it("returns an empty list when nothing is coming up", async () => {
    const response = await GET(get("?today=2026-09-10"))

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({
      today: "2026-09-10",
      days: DEFAULT_WINDOW_DAYS,
      occasions: [],
    })
  })

  it("returns what is coming up", async () => {
    listOccasionSources.mockResolvedValue([asha])

    const { occasions } = await (await GET(get("?today=2026-09-10"))).json()

    expect(occasions).toHaveLength(1)
    expect(occasions[0]).toMatchObject({ displayName: "Asha", daysAway: 2, turningAge: 36 })
  })

  // The phone is in its own timezone and may already be on tomorrow.
  it("honours the caller's own date", async () => {
    listOccasionSources.mockResolvedValue([asha])

    const { occasions } = await (await GET(get("?today=2026-09-12"))).json()

    expect(occasions[0].daysAway).toBe(0)
  })

  it("falls back to the server date when none is given", async () => {
    const { today } = await (await GET(get())).json()

    expect(today).toMatch(/^\d{4}-\d{2}-\d{2}$/)
  })

  it("ignores a today that is not a real date", async () => {
    const { today } = await (await GET(get("?today=2027-02-29"))).json()

    expect(today).not.toBe("2027-02-29")
  })

  // A one-day window is what the Android reminder asks for.
  it("accepts a narrower window", async () => {
    listOccasionSources.mockResolvedValue([asha])

    const { days, occasions } = await (await GET(get("?today=2026-09-10&days=1"))).json()

    expect(days).toBe(1)
    expect(occasions).toEqual([])
  })

  it("clamps an absurd window rather than scanning a decade", async () => {
    const { days } = await (await GET(get("?days=99999"))).json()

    expect(days).toBe(MAX_WINDOW_DAYS)
  })

  it("falls back to the default window for nonsense", async () => {
    for (const query of ["?days=nonsense", "?days=-3", "?days=1.5"]) {
      const { days } = await (await GET(get(query))).json()
      expect(days).toBe(DEFAULT_WINDOW_DAYS)
    }
  })
})
