import { describe, expect, it } from "vitest"
import {
  extractChannelPromotion,
  extractFrom,
  isValidWebhookSecret,
  parseStartPayload,
} from "./webhook-auth"

describe("isValidWebhookSecret", () => {
  it("accepts the configured secret", () => {
    expect(isValidWebhookSecret("test-webhook-secret")).toBe(true)
  })

  it("rejects a missing header", () => {
    expect(isValidWebhookSecret(null)).toBe(false)
  })

  it("rejects an empty header", () => {
    expect(isValidWebhookSecret("")).toBe(false)
  })

  it("rejects a wrong secret of the same length", () => {
    expect(isValidWebhookSecret("test-webhook-secreT")).toBe(false)
  })

  it("rejects a prefix of the real secret", () => {
    expect(isValidWebhookSecret("test-webhook")).toBe(false)
  })
})

describe("parseStartPayload", () => {
  it("extracts the nonce from a start command", () => {
    expect(parseStartPayload("/start abcdefghijklmnop")).toBe("abcdefghijklmnop")
  })

  it("tolerates the bot-suffixed form Telegram uses in groups", () => {
    expect(parseStartPayload("/start@vdrive_test_bot abcdefghijklmnop")).toBe("abcdefghijklmnop")
  })

  it("tolerates extra whitespace", () => {
    expect(parseStartPayload("  /start   abcdefghijklmnop  ")).toBe("abcdefghijklmnop")
  })

  it("returns null for a bare start with no payload", () => {
    expect(parseStartPayload("/start")).toBeNull()
  })

  it("returns null for any other message", () => {
    expect(parseStartPayload("hello")).toBeNull()
  })

  it("returns null for undefined text", () => {
    expect(parseStartPayload(undefined)).toBeNull()
  })

  it("rejects a payload with characters outside the nonce alphabet", () => {
    expect(parseStartPayload("/start abc/../etcabcdefgh")).toBeNull()
  })

  it("rejects a payload shorter than the nonce floor", () => {
    expect(parseStartPayload("/start short")).toBeNull()
  })
})

describe("extractFrom", () => {
  it("pulls the sender out of a message update", () => {
    expect(
      extractFrom({ message: { from: { id: 42, username: "vikas", first_name: "Vikas" }, text: "/start x" } }),
    ).toEqual({ id: 42, username: "vikas", first_name: "Vikas" })
  })

  it("returns null when the update has no message sender", () => {
    expect(extractFrom({ edited_message: {} })).toBeNull()
  })

  it("returns null for a non-object update", () => {
    expect(extractFrom("nope")).toBeNull()
  })

  it("returns null when the sender id is not a number", () => {
    expect(extractFrom({ message: { from: { id: "42" } } })).toBeNull()
  })
})

describe("extractChannelPromotion", () => {
  const promotion = {
    my_chat_member: {
      chat: { id: -1001234567890, type: "channel", title: "Vault" },
      from: { id: 42, username: "vikas" },
      new_chat_member: { status: "administrator", can_post_messages: true },
    },
  }

  it("reports the channel and the person who promoted the bot", () => {
    expect(extractChannelPromotion(promotion)).toEqual({
      chatId: "-1001234567890",
      title: "Vault",
      actorId: 42,
    })
  })

  it("ignores a group, which cannot serve as storage", () => {
    const grouped = structuredClone(promotion)
    grouped.my_chat_member.chat.type = "supergroup"

    expect(extractChannelPromotion(grouped)).toBeNull()
  })

  // Being added without post rights leaves the bot unable to store anything,
  // so it must not be recorded as a usable destination.
  it("ignores an admin that may not post, and a demotion", () => {
    const noPost = structuredClone(promotion)
    noPost.my_chat_member.new_chat_member.can_post_messages = false
    expect(extractChannelPromotion(noPost)).toBeNull()

    const left = structuredClone(promotion)
    left.my_chat_member.new_chat_member.status = "left"
    expect(extractChannelPromotion(left)).toBeNull()
  })

  it("ignores an ordinary message update", () => {
    expect(extractChannelPromotion({ message: { from: { id: 42 }, text: "hi" } })).toBeNull()
  })

  it("returns null for a non-object update", () => {
    expect(extractChannelPromotion("nope")).toBeNull()
  })
})
