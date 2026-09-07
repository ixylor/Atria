import { describe, expect, it } from "vitest"
import { getTableConfig } from "drizzle-orm/pg-core"
import { node, storageChannel } from "./drive"

describe("node table", () => {
  const config = getTableConfig(node)

  it("is named node", () => {
    expect(config.name).toBe("node")
  })

  it("has the columns the spec requires", () => {
    const names = config.columns.map((c) => c.name).sort()
    expect(names).toEqual(
      [
        "created_at",
        "deleted_at",
        "encryption",
        "id",
        "kind",
        "mime_type",
        "name",
        "owner_id",
        "parent_id",
        "sha256",
        "size",
        "status",
        "updated_at",
      ].sort(),
    )
  })

  it("keeps size as bigint so files over 2GB are representable", () => {
    const size = config.columns.find((c) => c.name === "size")
    expect(size?.getSQLType()).toBe("bigint")
  })

  it("reserves a nullable encryption column so client-side encryption needs no migration", () => {
    const encryption = config.columns.find((c) => c.name === "encryption")
    expect(encryption?.notNull).toBe(false)
    expect(encryption?.getSQLType()).toBe("jsonb")
  })
})

describe("storage_channel table", () => {
  it("exists so chunk sharding is a config change, not a migration", () => {
    const config = getTableConfig(storageChannel)
    expect(config.name).toBe("storage_channel")
    const names = config.columns.map((c) => c.name).sort()
    expect(names).toEqual(["chat_id", "created_at", "id", "is_active", "last_used_at", "title"].sort())
  })
})
