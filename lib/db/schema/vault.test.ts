import { describe, expect, it } from "vitest"
import { getTableConfig } from "drizzle-orm/pg-core"
import { VAULT_DOCUMENT_TYPES, vaultDocument, vaultFile } from "./vault"

describe("vault_document table", () => {
  const config = getTableConfig(vaultDocument)

  it("is named vault_document", () => {
    expect(config.name).toBe("vault_document")
  })

  it("has the columns the spec requires", () => {
    expect(config.columns.map((c) => c.name).sort()).toEqual(
      [
        "created_at",
        "deleted_at",
        "expires_on",
        "holder_contact_id",
        "id",
        "issued_on",
        "notes",
        "number",
        "owner_id",
        "title",
        "type",
        "updated_at",
      ].sort(),
    )
  })

  it("lists exactly the spec's document types", () => {
    expect([...VAULT_DOCUMENT_TYPES]).toEqual([
      "aadhaar",
      "pan",
      "passport",
      "driving_licence",
      "voter_id",
      "vehicle_rc",
      "insurance",
      "other",
    ])
  })

  it("stores dates as dates, not timestamps", () => {
    expect(config.columns.find((c) => c.name === "issued_on")?.getSQLType()).toBe("date")
    expect(config.columns.find((c) => c.name === "expires_on")?.getSQLType()).toBe("date")
  })

  // A contact removed for good must not take the passport with it.
  it("forgets the holder rather than deleting the document when the contact goes", () => {
    const holder = config.foreignKeys.find(
      (fk) => fk.reference().columns[0].name === "holder_contact_id",
    )
    expect(holder?.onDelete).toBe("set null")
  })

  it("cascades from the owner", () => {
    const owner = config.foreignKeys.find((fk) => fk.reference().columns[0].name === "owner_id")
    expect(owner?.onDelete).toBe("cascade")
  })

  it("has the two partial indexes the list and the reminder read through", () => {
    expect(config.indexes.map((i) => i.config.name).sort()).toEqual(
      ["vault_document_owner_expires", "vault_document_owner_live"].sort(),
    )
  })
})

describe("vault_file table", () => {
  const config = getTableConfig(vaultFile)

  it("is named vault_file", () => {
    expect(config.name).toBe("vault_file")
  })

  it("has the columns the spec requires", () => {
    expect(config.columns.map((c) => c.name).sort()).toEqual(
      [
        "chat_id",
        "created_at",
        "document_id",
        "file_id",
        "file_name",
        "file_unique_id",
        "group_id",
        "height",
        "id",
        "message_id",
        "mime_type",
        "position",
        "size_bytes",
        "variant",
        "width",
      ].sort(),
    )
  })

  // What turns a retried upload into an upsert instead of a second row.
  it("allows one row per variant per group", () => {
    const unique = config.indexes.find((i) => i.config.name === "vault_file_group_variant")
    expect(unique?.config.unique).toBe(true)
  })

  it("keeps the message id as a bigint", () => {
    expect(config.columns.find((c) => c.name === "message_id")?.getSQLType()).toBe("bigint")
  })

  it("cascades from its document", () => {
    const doc = config.foreignKeys.find((fk) => fk.reference().columns[0].name === "document_id")
    expect(doc?.onDelete).toBe("cascade")
  })
})
