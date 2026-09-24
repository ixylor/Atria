import {
  createCipheriv,
  createDecipheriv,
  hkdfSync,
  randomBytes,
  timingSafeEqual,
} from "node:crypto"
import { env } from "@/lib/env"

const MAGIC = Buffer.from("ATRV1", "ascii")
const NONCE_BYTES = 12
const TAG_BYTES = 16
const HEADER_BYTES = MAGIC.byteLength + NONCE_BYTES
const KEY_INFO = Buffer.from("atria/vault-file/aes-256-gcm/v1", "utf8")
const KEY_SALT = Buffer.from("atria-vault-key-v1", "utf8")

export type VaultCipherContext = {
  ownerId: string
  documentId: string
  groupId: string
  variant: "original" | "preview"
}

export class InvalidVaultCiphertextError extends Error {
  constructor() {
    super("Invalid or unauthenticated vault ciphertext")
    this.name = "InvalidVaultCiphertextError"
  }
}

/**
 * Derives a purpose-specific 256-bit key instead of using the Better Auth
 * secret bytes directly. Rotating BETTER_AUTH_SECRET also rotates this key,
 * so deployed secret rotation must migrate vault files first.
 */
function key(): Buffer {
  return Buffer.from(
    hkdfSync("sha256", Buffer.from(env.BETTER_AUTH_SECRET, "utf8"), KEY_SALT, KEY_INFO, 32),
  )
}

/** Prevents a valid encrypted Telegram message being swapped onto another row. */
function associatedData(context: VaultCipherContext): Buffer {
  return Buffer.from(
    [context.ownerId, context.documentId, context.groupId, context.variant].join("\u0000"),
    "utf8",
  )
}

/** Encrypts one complete vault variant into a versioned AES-256-GCM envelope. */
export function encryptVaultBytes(
  plaintext: ArrayBuffer,
  context: VaultCipherContext,
): ArrayBuffer {
  const nonce = randomBytes(NONCE_BYTES)
  const cipher = createCipheriv("aes-256-gcm", key(), nonce, { authTagLength: TAG_BYTES })
  cipher.setAAD(associatedData(context))
  const ciphertext = Buffer.concat([
    cipher.update(Buffer.from(plaintext)),
    cipher.final(),
  ])
  const envelope = Buffer.concat([MAGIC, nonce, ciphertext, cipher.getAuthTag()])
  return envelope.buffer.slice(envelope.byteOffset, envelope.byteOffset + envelope.byteLength)
}

/** Decrypts and authenticates a vault envelope, rejecting legacy plaintext. */
export function decryptVaultBytes(
  stored: ArrayBuffer,
  context: VaultCipherContext,
): ArrayBuffer {
  try {
    const envelope = Buffer.from(stored)
    if (envelope.byteLength < HEADER_BYTES + TAG_BYTES) throw new InvalidVaultCiphertextError()
    const magic = envelope.subarray(0, MAGIC.byteLength)
    if (magic.byteLength !== MAGIC.byteLength || !timingSafeEqual(magic, MAGIC)) {
      throw new InvalidVaultCiphertextError()
    }

    const nonce = envelope.subarray(MAGIC.byteLength, HEADER_BYTES)
    const tag = envelope.subarray(envelope.byteLength - TAG_BYTES)
    const ciphertext = envelope.subarray(HEADER_BYTES, envelope.byteLength - TAG_BYTES)
    const decipher = createDecipheriv("aes-256-gcm", key(), nonce, { authTagLength: TAG_BYTES })
    decipher.setAAD(associatedData(context))
    decipher.setAuthTag(tag)
    const plaintext = Buffer.concat([decipher.update(ciphertext), decipher.final()])
    return plaintext.buffer.slice(
      plaintext.byteOffset,
      plaintext.byteOffset + plaintext.byteLength,
    )
  } catch (error) {
    if (error instanceof InvalidVaultCiphertextError) throw error
    throw new InvalidVaultCiphertextError()
  }
}
