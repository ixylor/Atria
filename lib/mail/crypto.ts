import { createCipheriv, createDecipheriv, randomBytes } from "node:crypto"
import { requireEnv } from "@/lib/env"

/**
 * Encryption for OAuth tokens, and only for them.
 *
 * Message bodies are stored in plain columns and rely on Neon's at-rest
 * encryption: encrypting them here would make the full-text index impossible,
 * and search over one's own mail is the point of storing it. Tokens are a
 * different class of secret. A leaked body is a copy of data the owner already
 * holds; a leaked refresh token is live read access to their mailbox.
 *
 * AES-256-GCM rather than CBC so that tampering is detected on decrypt instead
 * of yielding plausible garbage.
 */

const ALGORITHM = "aes-256-gcm"
const IV_BYTES = 12 // 96 bits, the size GCM is specified for
const KEY_BYTES = 32

function key(): Buffer {
  const decoded = Buffer.from(requireEnv("MAIL_TOKEN_KEY"), "base64")
  if (decoded.length !== KEY_BYTES) {
    throw new Error(
      `MAIL_TOKEN_KEY must decode to ${KEY_BYTES} bytes, got ${decoded.length} — generate one with \`openssl rand -base64 32\``,
    )
  }
  return decoded
}

/** `iv:tag:ciphertext`, each part base64. */
export function encryptToken(plain: string): string {
  const iv = randomBytes(IV_BYTES)
  const cipher = createCipheriv(ALGORITHM, key(), iv)
  const body = Buffer.concat([cipher.update(plain, "utf8"), cipher.final()])

  return [iv.toString("base64"), cipher.getAuthTag().toString("base64"), body.toString("base64")].join(":")
}

/** Throws on tampering or on anything that is not a payload this wrote. */
export function decryptToken(encrypted: string): string {
  const parts = encrypted.split(":")
  if (parts.length !== 3) throw new Error("malformed encrypted token")

  const [iv, tag, body] = parts
  const decipher = createDecipheriv(ALGORITHM, key(), Buffer.from(iv, "base64"))
  decipher.setAuthTag(Buffer.from(tag, "base64"))

  return Buffer.concat([decipher.update(Buffer.from(body, "base64")), decipher.final()]).toString("utf8")
}

/** Null in, null out — a disconnected account holds no token to decrypt. */
export function decryptOptional(encrypted: string | null): string | null {
  return encrypted === null ? null : decryptToken(encrypted)
}
