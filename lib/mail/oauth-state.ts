import { createHmac, randomBytes, timingSafeEqual } from "node:crypto"
import { env } from "@/lib/env"

/**
 * The `state` parameter carried through Google's consent screen.
 *
 * It is signed rather than merely random because it carries a payload: the
 * sync window the owner chose before being redirected. Unsigned, anyone could
 * hand the callback a crafted state and have Atria attach a mailbox on terms
 * the owner never picked. The nonce makes two otherwise identical states
 * differ, so one cannot be replayed from a browser history entry.
 *
 * Keyed with `BETTER_AUTH_SECRET`, which is already required to be a real
 * secret of real length.
 */

export type OAuthState = { syncWindowDays: number | null; nonce: string }

function sign(payload: string): string {
  return createHmac("sha256", env.BETTER_AUTH_SECRET).update(payload).digest("base64url")
}

export function encodeState(syncWindowDays: number | null): string {
  const payload = Buffer.from(
    JSON.stringify({ syncWindowDays, nonce: randomBytes(9).toString("base64url") }),
  ).toString("base64url")

  return `${payload}.${sign(payload)}`
}

/** Null for a missing, malformed or unsigned state — the caller answers 400. */
export function decodeState(raw: string | null): OAuthState | null {
  if (!raw) return null

  const separator = raw.lastIndexOf(".")
  if (separator === -1) return null

  const payload = raw.slice(0, separator)
  const provided = Buffer.from(raw.slice(separator + 1), "base64url")
  const expected = Buffer.from(sign(payload), "base64url")

  // Length must match before `timingSafeEqual`, which throws on a mismatch.
  if (provided.length !== expected.length || !timingSafeEqual(provided, expected)) return null

  try {
    const parsed = JSON.parse(Buffer.from(payload, "base64url").toString("utf8")) as OAuthState
    const days = parsed.syncWindowDays

    if (days !== null && (!Number.isInteger(days) || days <= 0)) return null
    return { syncWindowDays: days, nonce: String(parsed.nonce ?? "") }
  } catch {
    return null
  }
}
