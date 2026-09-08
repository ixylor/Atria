import { describe, expect, it } from "vitest"
import { getTableConfig } from "drizzle-orm/pg-core"
import { chunk, node, preview, storageChannel, uploadSession } from "./drive"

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
  const config = getTableConfig(storageChannel)

  it("exists so chunk sharding is a config change, not a migration", () => {
    expect(config.name).toBe("storage_channel")
    const names = config.columns.map((c) => c.name).sort()
    expect(names).toEqual(
      [
        "chat_id",
        "created_at",
        "id",
        "is_active",
        "is_selected",
        "last_used_at",
        "owner_id",
        "title",
      ].sort(),
    )
  })

  /**
   * Nullable so the pre-onboarding seed rows survive the migration — they are
   * owned by nobody, which is what keeps them out of every user's channel list.
   */
  it("leaves owner_id nullable and cascades when the user is deleted", () => {
    expect(config.columns.find((c) => c.name === "owner_id")?.notNull).toBe(false)
    const ownerFk = config.foreignKeys.find((fk) =>
      fk.reference().columns.some((c) => c.name === "owner_id"),
    )
    expect(ownerFk?.onDelete).toBe("cascade")
  })

  it("starts unselected, so a freshly claimed channel never silently takes over", () => {
    expect(config.columns.find((c) => c.name === "is_selected")?.default).toBe(false)
  })

  it("allows at most one selected channel per owner", () => {
    const unique = config.indexes.find((i) => i.config.name === "storage_channel_owner_selected")
    expect(unique?.config.unique).toBe(true)
    expect(unique?.config.columns.map((c) => (c as { name: string }).name)).toEqual(["owner_id"])
    // Partial: an owner may keep any number of unselected channels.
    expect(unique?.config.where).toBeDefined()
  })
})

describe("chunk table", () => {
  const config = getTableConfig(chunk)

  it("stores the durable pointer plus the rebuildable file_id cache", () => {
    const names = config.columns.map((c) => c.name).sort()
    expect(names).toEqual(
      [
        "chat_id",
        "chunk_index",
        "created_at",
        "file_id",
        "file_unique_id",
        "id",
        "message_id",
        "node_id",
        "sha256",
        "size_bytes",
      ].sort(),
    )
  })

  it("requires chat_id and message_id, because that pair is the only durable pointer", () => {
    const chatId = config.columns.find((c) => c.name === "chat_id")
    const messageId = config.columns.find((c) => c.name === "message_id")
    expect(chatId?.notNull).toBe(true)
    expect(messageId?.notNull).toBe(true)
  })

  it("leaves file_id nullable, since it is a cache Telegram may invalidate", () => {
    expect(config.columns.find((c) => c.name === "file_id")?.notNull).toBe(false)
  })

  it("forbids two rows for the same chunk of the same node", () => {
    const unique = config.indexes.find((i) => i.config.name === "chunk_node_index")
    expect(unique?.config.unique).toBe(true)
    expect(unique?.config.columns.map((c) => (c as { name: string }).name)).toEqual([
      "node_id",
      "chunk_index",
    ])
  })
})

describe("upload_session table", () => {
  const config = getTableConfig(uploadSession)

  it("tracks only what resume needs, since received indices come from chunk rows", () => {
    const names = config.columns.map((c) => c.name).sort()
    expect(names).toEqual(
      [
        "chunk_size",
        "created_at",
        "expires_at",
        "id",
        "node_id",
        "owner_id",
        "status",
        "total_chunks",
      ].sort(),
    )
  })

  it("starts active", () => {
    const status = config.columns.find((c) => c.name === "status")
    expect(status?.default).toBe("active")
  })
})

describe("preview table", () => {
  const config = getTableConfig(preview)

  it("keeps the durable pointer and treats file_id as a cache", () => {
    const chatId = config.columns.find((c) => c.name === "chat_id")
    const messageId = config.columns.find((c) => c.name === "message_id")
    const fileUniqueId = config.columns.find((c) => c.name === "file_unique_id")
    const fileId = config.columns.find((c) => c.name === "file_id")
    expect(chatId?.notNull).toBe(true)
    expect(messageId?.notNull).toBe(true)
    expect(fileUniqueId?.notNull).toBe(true)
    // Rebuildable, so it must never be the only way back to the bytes.
    expect(fileId?.notNull).toBe(false)
  })

  /**
   * One preview per node is what makes the upload route an upsert rather than
   * a source of duplicate rows on retry.
   */
  it("allows exactly one preview per node", () => {
    const nodeId = config.columns.find((c) => c.name === "node_id")
    expect(nodeId?.isUnique).toBe(true)
  })

  it("records the dimensions the grid needs to reserve space", () => {
    const width = config.columns.find((c) => c.name === "width")
    const height = config.columns.find((c) => c.name === "height")
    expect(width?.notNull).toBe(true)
    expect(height?.notNull).toBe(true)
  })
})
