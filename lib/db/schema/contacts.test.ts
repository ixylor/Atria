import { describe, expect, it } from "vitest"
import { getTableConfig } from "drizzle-orm/pg-core"
import { contact, contactField, contactPhoto } from "./contacts"

describe("contact table", () => {
  const config = getTableConfig(contact)

  it("is named contact", () => {
    expect(config.name).toBe("contact")
  })

  it("has the columns the spec requires", () => {
    expect(config.columns.map((c) => c.name).sort()).toEqual(
      [
        "anniversary",
        "anniversary_has_year",
        "birthday",
        "birthday_has_year",
        "created_at",
        "deleted_at",
        "department",
        "display_name",
        "family_name",
        "given_name",
        "id",
        "job_title",
        "last_synced_at",
        "middle_name",
        "nickname",
        "notes",
        "organization",
        "owner_id",
        "prefix",
        "source_hash",
        "source_key",
        "starred",
        "suffix",
        "updated_at",
      ].sort(),
    )
  })

  it("makes display_name the only required field, so a contact can be a name and nothing else", () => {
    const required = config.columns.filter((c) => c.notNull && !c.hasDefault).map((c) => c.name)
    expect(required.sort()).toEqual(["display_name", "owner_id"].sort())
  })

  // A `date`, not text, so "whose birthday is this week" is a real query.
  it("stores birthday and anniversary as dates paired with a has-year flag", () => {
    for (const field of ["birthday", "anniversary"]) {
      expect(config.columns.find((c) => c.name === field)?.getSQLType()).toBe("date")
      const flag = config.columns.find((c) => c.name === `${field}_has_year`)
      expect(flag?.getSQLType()).toBe("boolean")
      expect(flag?.notNull).toBe(true)
    }
  })
})

describe("contact_field table", () => {
  const config = getTableConfig(contactField)

  it("has the columns the spec requires", () => {
    expect(config.columns.map((c) => c.name).sort()).toEqual(
      [
        "contact_id",
        "id",
        "kind",
        "label",
        "position",
        "value",
        "value_date",
        "value_has_year",
      ].sort(),
    )
  })

  it("types value_date as a date so a custom date can be queried like a birthday", () => {
    expect(config.columns.find((c) => c.name === "value_date")?.getSQLType()).toBe("date")
  })
})

describe("contact_photo table", () => {
  const config = getTableConfig(contactPhoto)

  it("has the columns the spec requires", () => {
    expect(config.columns.map((c) => c.name).sort()).toEqual(
      [
        "chat_id",
        "contact_id",
        "created_at",
        "file_id",
        "file_unique_id",
        "height",
        "id",
        "message_id",
        "mime_type",
        "size_bytes",
        "source",
        "variant",
        "width",
      ].sort(),
    )
  })

  // Telegram message ids outgrow an int, exactly as they do on `chunk`.
  it("keeps message_id as bigint", () => {
    expect(config.columns.find((c) => c.name === "message_id")?.getSQLType()).toBe("bigint")
  })

  // Cache only: rebuildable via forwardMessage, so it must never be required.
  it("leaves file_id nullable", () => {
    expect(config.columns.find((c) => c.name === "file_id")?.notNull).toBe(false)
  })

  // The preview is always JPEG; the original is whatever was uploaded, and
  // serving a PNG as image/jpeg gives a broken image rather than a slow one.
  it("records the mime type so the original is served as itself", () => {
    const mimeType = config.columns.find((c) => c.name === "mime_type")
    expect(mimeType?.notNull).toBe(true)
    expect(mimeType?.hasDefault).toBe(true)
  })
})
