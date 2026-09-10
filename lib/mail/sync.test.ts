import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

const { ingestPage, setAccountStatus, storeRefreshedTokens, syncableAccounts } = vi.hoisted(() => ({
  ingestPage: vi.fn(),
  setAccountStatus: vi.fn(),
  storeRefreshedTokens: vi.fn(),
  syncableAccounts: vi.fn(),
}))

vi.mock("./repository", () => ({
  ingestPage,
  setAccountStatus,
  storeRefreshedTokens,
  syncableAccounts,
}))

const { syncAccount, syncAll } = await import("./sync")
const { ProviderError } = await import("./provider")
import type { MailProvider, RawMessage } from "./provider"
import type { SyncableAccount } from "./repository"

const HOUR = 60 * 60 * 1000

function account(overrides: Partial<SyncableAccount> = {}): SyncableAccount {
  return {
    id: "acc-1",
    provider: "gmail",
    email: "owner@example.com",
    status: "active",
    syncWindowDays: 90,
    accessToken: "access",
    refreshToken: "refresh",
    tokenExpiresAt: new Date(Date.now() + HOUR),
    backfillCursor: null,
    backfillDone: false,
    historyId: null,
    ...overrides,
  }
}

function message(id: string): RawMessage {
  return {
    providerMessageId: id,
    threadId: null,
    fromName: null,
    fromEmail: "a@x.com",
    recipients: { to: [], cc: [], bcc: [] },
    subject: null,
    sentAt: new Date(0),
    snippet: null,
    bodyText: null,
    bodyHtml: null,
    isRead: false,
    attachments: [],
  }
}

function provider(overrides: Partial<MailProvider> = {}): MailProvider {
  return {
    name: "gmail",
    authorizeUrl: vi.fn(),
    exchangeCode: vi.fn(),
    refresh: vi.fn(),
    backfill: vi.fn().mockResolvedValue({ messages: [message("m1")], cursor: "next", done: false }),
    incremental: vi
      .fn()
      .mockResolvedValue({ messages: [], cursor: null, done: true, historyId: "h2" }),
    fetchAttachment: vi.fn(),
    markRead: vi.fn(),
    ...overrides,
  } as MailProvider
}

beforeEach(() => {
  ingestPage.mockImplementation(async ({ messages }) => messages.length)
})

afterEach(() => vi.clearAllMocks())

describe("syncAccount", () => {
  it("backfills while the backfill is unfinished", async () => {
    const gmail = provider()
    const result = await syncAccount("user-1", account(), gmail)

    expect(gmail.backfill).toHaveBeenCalled()
    expect(gmail.incremental).not.toHaveBeenCalled()
    expect(result).toMatchObject({ outcome: "ok", ingested: 1, done: false })
  })

  it("advances the backfill cursor with the page that produced it", async () => {
    await syncAccount("user-1", account(), provider())

    expect(ingestPage).toHaveBeenCalledWith(
      expect.objectContaining({ cursorUpdate: { backfillCursor: "next", backfillDone: false } }),
    )
  })

  it("switches to incremental once the backfill is done", async () => {
    const gmail = provider()
    const result = await syncAccount("user-1", account({ backfillDone: true, historyId: "h1" }), gmail)

    expect(gmail.incremental).toHaveBeenCalledWith(expect.anything(), "h1", expect.any(Number))
    expect(gmail.backfill).not.toHaveBeenCalled()
    expect(result.done).toBe(true)
  })

  it("stores the new history id, not the old one", async () => {
    await syncAccount("user-1", account({ backfillDone: true, historyId: "h1" }), provider())

    expect(ingestPage).toHaveBeenCalledWith(
      expect.objectContaining({ cursorUpdate: { historyId: "h2" } }),
    )
  })

  it("reports done on the final backfill page", async () => {
    const gmail = provider({
      backfill: vi.fn().mockResolvedValue({ messages: [], cursor: null, done: true }),
    })

    expect((await syncAccount("user-1", account(), gmail)).done).toBe(true)
  })

  it("refreshes a token that is about to expire", async () => {
    const expiresAt = new Date(Date.now() + 60_000)
    const gmail = provider({
      refresh: vi.fn().mockResolvedValue({
        accessToken: "fresh",
        refreshToken: "refresh-2",
        expiresAt: new Date(Date.now() + HOUR),
      }),
    })

    await syncAccount("user-1", account({ tokenExpiresAt: expiresAt }), gmail)

    expect(gmail.refresh).toHaveBeenCalledWith("refresh")
    expect(storeRefreshedTokens).toHaveBeenCalledWith("acc-1", expect.objectContaining({ accessToken: "fresh" }))
    // The refreshed token is the one the page is fetched with, not the stale
    // one the account was loaded with.
    expect(gmail.backfill).toHaveBeenCalledWith(
      expect.objectContaining({ accessToken: "fresh" }),
      null,
      expect.any(Number),
    )
  })

  it("leaves a token with plenty of life alone", async () => {
    const gmail = provider()
    await syncAccount("user-1", account(), gmail)

    expect(gmail.refresh).not.toHaveBeenCalled()
  })

  it("marks the account for reauth when the refresh is refused", async () => {
    const gmail = provider({
      refresh: vi.fn().mockRejectedValue(new ProviderError("revoked", "reauth")),
    })

    const result = await syncAccount("user-1", account({ tokenExpiresAt: new Date() }), gmail)

    expect(setAccountStatus).toHaveBeenCalledWith("acc-1", "reauth_required")
    expect(result).toMatchObject({ outcome: "reauth_required", done: true })
    expect(ingestPage).not.toHaveBeenCalled()
  })

  it("does not throw when the provider fails", async () => {
    // A throw here would take down the whole sweep, including healthy accounts.
    const gmail = provider({ backfill: vi.fn().mockRejectedValue(new Error("socket hang up")) })
    const result = await syncAccount("user-1", account(), gmail)

    expect(result).toMatchObject({ outcome: "error", ingested: 0, done: false })
    expect(result.error).toContain("socket hang up")
  })

  it("passes a rate limit's retry hint back to the caller", async () => {
    const gmail = provider({
      backfill: vi.fn().mockRejectedValue(new ProviderError("slow down", "rateLimited", 30)),
    })

    expect(await syncAccount("user-1", account(), gmail)).toMatchObject({
      outcome: "rate_limited",
      retryAfterSeconds: 30,
      done: false,
    })
  })

  it("does not advance the cursor when the page fetch failed", async () => {
    const gmail = provider({ backfill: vi.fn().mockRejectedValue(new Error("boom")) })
    await syncAccount("user-1", account(), gmail)

    expect(ingestPage).not.toHaveBeenCalled()
  })
})

describe("syncAll", () => {
  it("keeps syncing after one account fails", async () => {
    syncableAccounts.mockResolvedValue([
      account({ id: "acc-1", email: "a@x.com" }),
      account({ id: "acc-2", email: "b@x.com" }),
    ])

    let call = 0
    const resolve = () =>
      provider({
        backfill: vi.fn().mockImplementation(async () => {
          call += 1
          if (call === 1) throw new Error("first one is broken")
          return { messages: [message("m1"), message("m2")], cursor: null, done: true }
        }),
      })

    const result = await syncAll("user-1", resolve)

    expect(result.accounts.map((a) => a.outcome)).toEqual(["error", "ok"])
    expect(result.ingested).toBe(2)
  })

  it("is not done while any account has pages left", async () => {
    syncableAccounts.mockResolvedValue([account({ id: "acc-1" }), account({ id: "acc-2" })])

    let call = 0
    const resolve = () =>
      provider({
        backfill: vi.fn().mockImplementation(async () => {
          call += 1
          return { messages: [], cursor: call === 1 ? null : "more", done: call === 1 }
        }),
      })

    expect((await syncAll("user-1", resolve)).done).toBe(false)
  })

  it("is done when there are no accounts at all", async () => {
    syncableAccounts.mockResolvedValue([])

    expect(await syncAll("user-1", () => provider())).toMatchObject({ done: true, ingested: 0 })
  })

  it("passes a named account through to the query", async () => {
    syncableAccounts.mockResolvedValue([])
    await syncAll("user-1", () => provider(), "acc-9")

    expect(syncableAccounts).toHaveBeenCalledWith("user-1", "acc-9")
  })
})
