import { randomBytes } from "node:crypto"

/**
 * 32 bytes — 256 bits. A share token is a bearer capability: holding it *is*
 * the authorisation, so it has to be beyond guessing even by someone who can
 * probe the endpoint at will. 128 bits would do; 32 bytes costs nothing and
 * encodes to a clean 43 characters.
 */
export const SHARE_TOKEN_BYTES = 32

/** Unpadded base64url, so the token drops into a URL path verbatim. */
const TOKEN_LENGTH = Math.ceil((SHARE_TOKEN_BYTES * 4) / 3)
const TOKEN_SHAPE = new RegExp(`^[A-Za-z0-9_-]{${TOKEN_LENGTH}}$`)

/**
 * `randomBytes`, not `Math.random`: this value is the only thing standing
 * between a stranger and the owner's photos.
 */
export function mintShareToken(): string {
  return randomBytes(SHARE_TOKEN_BYTES).toString("base64url")
}

/**
 * Whether a string could be a token this service issued.
 *
 * Checked before the database is touched. It keeps a hand-typed URL out of the
 * logs as a query, and — because the shape is fixed-length — stops a caller
 * probing with prefixes or path fragments.
 */
export function isShareToken(candidate: string): boolean {
  return TOKEN_SHAPE.test(candidate)
}
