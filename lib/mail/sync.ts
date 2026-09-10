import { ProviderError, type MailProvider } from "./provider"
import {
  ingestPage,
  setAccountStatus,
  storeRefreshedTokens,
  syncableAccounts,
  type SyncableAccount,
} from "./repository"

/**
 * One bounded page of ingest per account, per call.
 *
 * Nothing here loops until an account is caught up: a serverless invocation
 * has a time limit, and a pass that dies halfway through an unbounded loop
 * would leave the cursor ahead of the data it claims to cover. The caller —
 * the Android worker, or pull-to-refresh — calls again while `done` is false.
 *
 * There is no retry table and no backoff state. Every failure below resolves
 * to "the cursor did not move", which means the next call redoes exactly the
 * work that was lost.
 */

/** One page. Fifty messages is fifty-one Gmail requests; see `hydrate`. */
export const SYNC_PAGE_SIZE = 50

/** Refreshed this far ahead of expiry, so a slow page cannot outlive its token. */
const REFRESH_MARGIN_MS = 5 * 60 * 1000

export type AccountSyncResult = {
  accountId: string
  email: string
  /** `ok` covers a page that was ingested, including an empty one. */
  outcome: "ok" | "reauth_required" | "rate_limited" | "error"
  ingested: number
  done: boolean
  retryAfterSeconds?: number
  error?: string
}

async function withFreshToken(
  account: SyncableAccount,
  provider: MailProvider,
): Promise<SyncableAccount> {
  const expiresAt = account.tokenExpiresAt?.getTime() ?? 0
  if (expiresAt - Date.now() > REFRESH_MARGIN_MS) return account

  const tokens = await provider.refresh(account.refreshToken)
  await storeRefreshedTokens(account.id, tokens)

  return { ...account, accessToken: tokens.accessToken, refreshToken: tokens.refreshToken }
}

export async function syncAccount(
  ownerId: string,
  account: SyncableAccount,
  provider: MailProvider,
): Promise<AccountSyncResult> {
  const base = { accountId: account.id, email: account.email }

  try {
    const fresh = await withFreshToken(account, provider)

    // Backfill until the provider says there are no more pages, then switch
    // to asking what changed. The two are never interleaved: a backfill page
    // and a history page would advance different cursors.
    if (!fresh.backfillDone) {
      const page = await provider.backfill(fresh, fresh.backfillCursor, SYNC_PAGE_SIZE)
      const ingested = await ingestPage({
        ownerId,
        accountId: fresh.id,
        messages: page.messages,
        cursorUpdate: { backfillCursor: page.cursor, backfillDone: page.done },
      })

      return { ...base, outcome: "ok", ingested, done: page.done }
    }

    const page = await provider.incremental(fresh, fresh.historyId, SYNC_PAGE_SIZE)
    const ingested = await ingestPage({
      ownerId,
      accountId: fresh.id,
      messages: page.messages,
      cursorUpdate: { historyId: page.historyId },
    })

    return { ...base, outcome: "ok", ingested, done: page.done }
  } catch (error) {
    if (error instanceof ProviderError && error.kind === "reauth") {
      // The token is dead and no retry helps. The account stops being synced;
      // its stored mail keeps serving, and the client shows a reconnect
      // prompt off the account's status.
      await setAccountStatus(account.id, "reauth_required")
      return { ...base, outcome: "reauth_required", ingested: 0, done: true, error: error.message }
    }

    if (error instanceof ProviderError && error.kind === "rateLimited") {
      return {
        ...base,
        outcome: "rate_limited",
        ingested: 0,
        done: false,
        retryAfterSeconds: error.retryAfterSeconds ?? 60,
        error: error.message,
      }
    }

    return {
      ...base,
      outcome: "error",
      ingested: 0,
      done: false,
      error: error instanceof Error ? error.message : String(error),
    }
  }
}

export type SyncResult = {
  accounts: AccountSyncResult[]
  ingested: number
  /** False while any account still has pages to fetch, so the worker calls again. */
  done: boolean
}

/**
 * Sweeps every active account, or one named account.
 *
 * Accounts are isolated from each other: one mailbox with a revoked token or
 * a rate limit must not stop the others from syncing in the same pass.
 */
export async function syncAll(
  ownerId: string,
  resolveProvider: (name: string) => MailProvider,
  accountId?: string,
): Promise<SyncResult> {
  const accounts = await syncableAccounts(ownerId, accountId)
  const results: AccountSyncResult[] = []

  for (const account of accounts) {
    try {
      results.push(await syncAccount(ownerId, account, resolveProvider(account.provider)))
    } catch (error) {
      results.push({
        accountId: account.id,
        email: account.email,
        outcome: "error",
        ingested: 0,
        done: false,
        error: error instanceof Error ? error.message : String(error),
      })
    }
  }

  return {
    accounts: results,
    ingested: results.reduce((total, result) => total + result.ingested, 0),
    done: results.every((result) => result.done),
  }
}
