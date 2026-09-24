import { describe, expect, it } from "vitest"
import {
  decryptVaultBytes,
  encryptVaultBytes,
  InvalidVaultCiphertextError,
  type VaultCipherContext,
} from "./crypto"

const context: VaultCipherContext = {
  ownerId: "owner-1",
  documentId: "doc-1",
  groupId: "group-1",
  variant: "original",
}

const bytes = (...values: number[]) => new Uint8Array(values).buffer

describe("vault file encryption", () => {
  it("round-trips bytes without placing plaintext in the envelope", () => {
    const plaintext = bytes(1, 2, 3, 4, 5)
    const encrypted = encryptVaultBytes(plaintext, context)

    expect(new Uint8Array(encrypted)).not.toEqual(new Uint8Array(plaintext))
    expect(new Uint8Array(decryptVaultBytes(encrypted, context))).toEqual(
      new Uint8Array(plaintext),
    )
  })

  it("uses a fresh nonce for every upload", () => {
    expect(new Uint8Array(encryptVaultBytes(bytes(7, 8), context))).not.toEqual(
      new Uint8Array(encryptVaultBytes(bytes(7, 8), context)),
    )
  })

  it("rejects tampering", () => {
    const encrypted = new Uint8Array(encryptVaultBytes(bytes(1, 2, 3), context))
    encrypted[encrypted.length - 1] ^= 1

    expect(() => decryptVaultBytes(encrypted.buffer, context)).toThrow(
      InvalidVaultCiphertextError,
    )
  })

  it("binds ciphertext to its owner, document, group and variant", () => {
    const encrypted = encryptVaultBytes(bytes(9, 8, 7), context)

    expect(() =>
      decryptVaultBytes(encrypted, { ...context, documentId: "another-document" }),
    ).toThrow(InvalidVaultCiphertextError)
  })

  it("rejects unencrypted legacy bytes", () => {
    expect(() => decryptVaultBytes(bytes(1, 2, 3), context)).toThrow(
      InvalidVaultCiphertextError,
    )
  })
})
