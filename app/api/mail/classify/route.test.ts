import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { getApiSession, classifyBatch, unclassifiedMessages, applyClassifications, countUnclassified } =
  vi.hoisted(() => ({
    getApiSession: vi.fn(),
    classifyBatch: vi.fn(),
    unclassifiedMessages: vi.fn(),
    applyClassifications: vi.fn(),
    countUnclassified: vi.fn(),
  }))

vi.mock("@/lib/auth/session", () => ({ getApiSession }))
vi.mock("@/lib/mail/classify", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/lib/mail/classify")>()),
  classifyBatch,
}))
vi.mock("@/lib/mail/repository", () => ({
  unclassifiedMessages,
  applyClassifications,
  countUnclassified,
}))

const { POST } = await import("./route")

const post = () => new Request("http://localhost:3000/api/mail/classify", { method: "POST" })

const candidate = { id: "m1", fromEmail: "a@x.com", subject: "s", bodyText: "b" }

beforeEach(() => {
  getApiSession.mockResolvedValue({ user: { id: "user-1" } })
  unclassifiedMessages.mockResolvedValue([candidate])
  classifyBatch.mockResolvedValue([{ id: "m1", category: "work", importance: "high" }])
  applyClassifications.mockResolvedValue(1)
  countUnclassified.mockResolvedValue(0)
})

afterEach(() => vi.clearAllMocks())

describe("POST /api/mail/classify", () => {
  it("401s without a session", async () => {
    getApiSession.mockResolvedValue(null)

    expect((await POST(post())).status).toBe(401)
    expect(classifyBatch).not.toHaveBeenCalled()
  })

  it("classifies a batch and reports it drained", async () => {
    const body = await (await POST(post())).json()

    expect(body).toEqual({ classified: 1, remaining: 0, done: true })
  })

  it("is not done while messages remain", async () => {
    countUnclassified.mockResolvedValue(37)

    expect((await (await POST(post())).json()).done).toBe(false)
  })

  it("spends nothing when there is no work", async () => {
    unclassifiedMessages.mockResolvedValue([])

    const body = await (await POST(post())).json()

    expect(body).toEqual({ classified: 0, remaining: 0, done: true })
    // The cost control that matters most: an idle worker polling every
    // fifteen minutes must not pay for an Azure call each time.
    expect(classifyBatch).not.toHaveBeenCalled()
  })

  it("503s when Azure fails, and writes nothing", async () => {
    classifyBatch.mockRejectedValue(new Error("Azure OpenAI 500"))

    const response = await POST(post())

    expect(response.status).toBe(503)
    expect(await response.json()).toMatchObject({ error: "classification-failed", done: false })
    expect(applyClassifications).not.toHaveBeenCalled()
  })

  it("scopes the write to the session's owner", async () => {
    await POST(post())

    expect(applyClassifications).toHaveBeenCalledWith("user-1", expect.any(Array))
  })
})
