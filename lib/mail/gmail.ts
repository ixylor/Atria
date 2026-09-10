import { requireEnv } from "@/lib/env"
import { parseGmailMessage, type GmailMessage } from "./gmail-parse"
import {
  ProviderError,
  type MailProvider,
  type ProviderAccount,
  type RawMessage,
  type Tokens,
} from "./provider"

/**
 * Gmail over plain `fetch`.
 *
 * `googleapis` is a very large dependency for the six calls below, and
 * `lib/telegram/` already establishes that this codebase talks to HTTP APIs
 * directly. Everything MIME-shaped lives in `gmail-parse.ts`, which is pure
 * and tested; this module is the part that cannot be tested without a network,
 * so it is kept as thin as it can be.
 */

const OAUTH_AUTHORIZE = "https://accounts.google.com/o/oauth2/v2/auth"
const OAUTH_TOKEN = "https://oauth2.googleapis.com/token"
const API = "https://gmail.googleapis.com/gmail/v1/users/me"

// `modify` is here only so that reading a message in Atria marks it read in
// Gmail. Nothing in phase 1 sends, deletes or files anything.
const SCOPES = [
  "https://www.googleapis.com/auth/gmail.readonly",
  "https://www.googleapis.com/auth/gmail.modify",
  "https://www.googleapis.com/auth/userinfo.email",
]

function tokensFrom(payload: {
  access_token: string
  refresh_token?: string
  expires_in: number
}, fallbackRefresh = ""): Tokens {
  return {
    accessToken: payload.access_token,
    // Google returns a refresh token only on the first consent. A refresh
    // response omits it, and the stored one stays valid.
    refreshToken: payload.refresh_token ?? fallbackRefresh,
    expiresAt: new Date(Date.now() + payload.expires_in * 1000),
  }
}

/** Turns a Gmail HTTP failure into something the sync loop can decide about. */
async function fail(response: Response): Promise<never> {
  const body = (await response.text()).slice(0, 300)

  if (response.status === 401) {
    throw new ProviderError(`Gmail rejected the token: ${body}`, "reauth")
  }
  if (response.status === 403 && body.includes("rateLimitExceeded")) {
    throw new ProviderError(`Gmail rate limit: ${body}`, "rateLimited", 60)
  }
  if (response.status === 429) {
    const retryAfter = Number(response.headers.get("retry-after"))
    throw new ProviderError(`Gmail rate limit: ${body}`, "rateLimited", Number.isFinite(retryAfter) ? retryAfter : 60)
  }
  if (response.status >= 500) {
    throw new ProviderError(`Gmail ${response.status}: ${body}`, "transient")
  }
  throw new ProviderError(`Gmail ${response.status}: ${body}`, "permanent")
}

async function call<T>(account: ProviderAccount, path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(`${API}${path}`, {
    ...init,
    headers: { ...init?.headers, authorization: `Bearer ${account.accessToken}` },
  })

  if (!response.ok) await fail(response)
  return (await response.json()) as T
}

/**
 * Fetches the full resource for each id.
 *
 * Gmail's list endpoint returns ids alone, so a page of 50 costs 51 requests.
 * The batch endpoint would collapse that, but it speaks multipart/mixed and
 * has been repeatedly deprecated; sequential-with-concurrency is the boring
 * choice. Requests go out a few at a time rather than all at once, because 50
 * parallel requests is exactly what trips the per-user rate limit.
 */
async function hydrate(account: ProviderAccount, ids: string[]): Promise<RawMessage[]> {
  const CONCURRENCY = 5
  const messages: RawMessage[] = []

  for (let start = 0; start < ids.length; start += CONCURRENCY) {
    const slice = ids.slice(start, start + CONCURRENCY)
    const batch = await Promise.all(
      slice.map((id) => call<GmailMessage>(account, `/messages/${id}?format=full`)),
    )
    messages.push(...batch.map(parseGmailMessage))
  }

  return messages
}

/** `newer_than:` bounds the backfill. Null means all mail, so no clause at all. */
function windowQuery(syncWindowDays: number | null): string {
  return syncWindowDays === null ? "" : `&q=${encodeURIComponent(`newer_than:${syncWindowDays}d`)}`
}

export const gmail: MailProvider = {
  name: "gmail",

  authorizeUrl(state, redirectUri) {
    const params = new URLSearchParams({
      client_id: requireEnv("GOOGLE_CLIENT_ID"),
      redirect_uri: redirectUri,
      response_type: "code",
      scope: SCOPES.join(" "),
      // Both are required to be handed a refresh token: offline access asks
      // for one, and without forcing the consent screen Google silently omits
      // it on every connect after the first.
      access_type: "offline",
      prompt: "consent",
      state,
    })

    return `${OAUTH_AUTHORIZE}?${params}`
  },

  async exchangeCode(code, redirectUri) {
    const response = await fetch(OAUTH_TOKEN, {
      method: "POST",
      headers: { "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        code,
        client_id: requireEnv("GOOGLE_CLIENT_ID"),
        client_secret: requireEnv("GOOGLE_CLIENT_SECRET"),
        redirect_uri: redirectUri,
        grant_type: "authorization_code",
      }),
    })

    if (!response.ok) await fail(response)
    const payload = (await response.json()) as {
      access_token: string
      refresh_token?: string
      expires_in: number
    }

    if (!payload.refresh_token) {
      throw new ProviderError(
        "Google returned no refresh token — revoke Atria's access at myaccount.google.com and connect again",
        "permanent",
      )
    }

    const tokens = tokensFrom(payload)
    // The address comes from the provider, never from anything the user typed.
    const profile = await call<{ emailAddress: string }>(
      { accessToken: tokens.accessToken } as ProviderAccount,
      "/profile",
    )

    return { ...tokens, email: profile.emailAddress.toLowerCase() }
  },

  async refresh(refreshToken) {
    const response = await fetch(OAUTH_TOKEN, {
      method: "POST",
      headers: { "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        refresh_token: refreshToken,
        client_id: requireEnv("GOOGLE_CLIENT_ID"),
        client_secret: requireEnv("GOOGLE_CLIENT_SECRET"),
        grant_type: "refresh_token",
      }),
    })

    // A refused refresh is never worth retrying: the grant is gone, revoked,
    // or expired with the consent screen still in testing mode.
    if (!response.ok) {
      throw new ProviderError(`Google refused the refresh token: ${(await response.text()).slice(0, 300)}`, "reauth")
    }

    return tokensFrom(
      (await response.json()) as { access_token: string; refresh_token?: string; expires_in: number },
      refreshToken,
    )
  },

  async backfill(account, cursor, limit) {
    const page = await call<{ messages?: { id: string }[]; nextPageToken?: string }>(
      account,
      `/messages?maxResults=${limit}${cursor ? `&pageToken=${cursor}` : ""}${windowQuery(account.syncWindowDays)}`,
    )

    const ids = (page.messages ?? []).map((m) => m.id)

    return {
      messages: await hydrate(account, ids),
      cursor: page.nextPageToken ?? null,
      // Gmail signals the end by omitting the token, not by an empty page.
      done: !page.nextPageToken,
    }
  },

  async incremental(account, historyId, limit) {
    // With no cursor there is nothing to diff against — the first sync after a
    // backfill takes the newest page and records where history now stands.
    if (!historyId) {
      const page = await call<{ messages?: { id: string }[] }>(account, `/messages?maxResults=${limit}`)
      const messages = await hydrate(account, (page.messages ?? []).map((m) => m.id))
      const profile = await call<{ historyId: string }>(account, "/profile")

      return { messages, cursor: null, done: true, historyId: profile.historyId }
    }

    let response: {
      history?: { messagesAdded?: { message: { id: string } }[] }[]
      nextPageToken?: string
      historyId?: string
    }

    try {
      response = await call(
        account,
        `/history?startHistoryId=${historyId}&historyTypes=messageAdded&maxResults=${limit}`,
      )
    } catch (error) {
      // A cursor older than Gmail's history window (about a week) is gone for
      // good. Dropping it restarts from "newest page", and dedupe absorbs the
      // overlap — the alternative is an account that never syncs again.
      if (error instanceof ProviderError && error.kind === "permanent") {
        return this.incremental(account, null, limit)
      }
      throw error
    }

    const ids = (response.history ?? [])
      .flatMap((entry) => entry.messagesAdded ?? [])
      .map((added) => added.message.id)

    return {
      messages: await hydrate(account, [...new Set(ids)]),
      cursor: response.nextPageToken ?? null,
      done: !response.nextPageToken,
      historyId: response.historyId ?? historyId,
    }
  },

  async fetchAttachment(account, providerMessageId, providerAttachmentId) {
    const payload = await call<{ data: string; size: number }>(
      account,
      `/messages/${providerMessageId}/attachments/${providerAttachmentId}`,
    )

    // Gmail hands back base64url in JSON rather than bytes on the wire, so
    // there is nothing to stream — the whole attachment is already in memory
    // by the time the response is parsed.
    return { body: new Uint8Array(Buffer.from(payload.data, "base64url")), mimeType: null }
  },

  async markRead(account, providerMessageId, read) {
    await call(account, `/messages/${providerMessageId}/modify`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(
        read ? { removeLabelIds: ["UNREAD"] } : { addLabelIds: ["UNREAD"] },
      ),
    })
  },
}

/** The only lookup there is in phase 1; Yahoo joins it in phase 3. */
export function providerFor(name: string): MailProvider {
  if (name === "gmail") return gmail
  throw new ProviderError(`No provider implementation for ${name}`, "permanent")
}
