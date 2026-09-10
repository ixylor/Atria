import { describe, expect, it } from "vitest"
import { parseAddressList, parseFrom, parseGmailMessage, type GmailMessage } from "./gmail-parse"

const b64 = (s: string) => Buffer.from(s, "utf8").toString("base64url")

function message(overrides: Partial<GmailMessage> = {}): GmailMessage {
  return {
    id: "msg-1",
    threadId: "thread-1",
    labelIds: ["INBOX", "UNREAD"],
    snippet: "a snippet",
    internalDate: "1757462400000",
    payload: {
      mimeType: "text/plain",
      filename: "",
      headers: [
        { name: "From", value: "Ada Lovelace <ada@example.com>" },
        { name: "To", value: "owner@example.com" },
        { name: "Subject", value: "Hello" },
      ],
      body: { size: 5, data: b64("hello") },
    },
    ...overrides,
  }
}

describe("parseFrom", () => {
  it("splits a name and an address", () => {
    expect(parseFrom("Ada Lovelace <ada@example.com>")).toEqual({
      name: "Ada Lovelace",
      email: "ada@example.com",
    })
  })

  it("strips the quotes around a name that contains a comma", () => {
    expect(parseFrom('"Lovelace, Ada" <ada@example.com>')).toEqual({
      name: "Lovelace, Ada",
      email: "ada@example.com",
    })
  })

  it("handles a bare address", () => {
    expect(parseFrom("ada@example.com")).toEqual({ name: null, email: "ada@example.com" })
  })

  it("lowercases the address but not the name", () => {
    // Addresses are compared and grouped; names are displayed.
    expect(parseFrom("Ada <Ada@Example.COM>")).toEqual({ name: "Ada", email: "ada@example.com" })
  })

  it("survives a missing header", () => {
    expect(parseFrom(null)).toEqual({ name: null, email: "" })
  })
})

describe("parseAddressList", () => {
  it("splits on commas", () => {
    expect(parseAddressList("a@x.com, Bee <b@x.com>")).toEqual(["a@x.com", "b@x.com"])
  })

  it("does not split inside a quoted name", () => {
    // The bug every naive split(",") has.
    expect(parseAddressList('"Doe, John" <j@x.com>, k@x.com')).toEqual(["j@x.com", "k@x.com"])
  })

  it("is empty for a missing header", () => {
    expect(parseAddressList(null)).toEqual([])
  })
})

describe("parseGmailMessage", () => {
  it("reads a simple text message", () => {
    const parsed = parseGmailMessage(message())

    expect(parsed.providerMessageId).toBe("msg-1")
    expect(parsed.threadId).toBe("thread-1")
    expect(parsed.fromName).toBe("Ada Lovelace")
    expect(parsed.fromEmail).toBe("ada@example.com")
    expect(parsed.subject).toBe("Hello")
    expect(parsed.bodyText).toBe("hello")
    expect(parsed.bodyHtml).toBeNull()
    expect(parsed.recipients).toEqual({ to: ["owner@example.com"], cc: [], bcc: [] })
  })

  it("dates the message from internalDate, in UTC", () => {
    expect(parseGmailMessage(message()).sentAt.toISOString()).toBe("2025-09-10T00:00:00.000Z")
  })

  it("reads UNREAD off the labels", () => {
    expect(parseGmailMessage(message()).isRead).toBe(false)
    expect(parseGmailMessage(message({ labelIds: ["INBOX"] })).isRead).toBe(true)
  })

  it("takes both halves of a multipart/alternative", () => {
    const parsed = parseGmailMessage(
      message({
        payload: {
          mimeType: "multipart/alternative",
          filename: "",
          headers: [{ name: "From", value: "a@x.com" }],
          parts: [
            { mimeType: "text/plain", filename: "", headers: [], body: { size: 4, data: b64("text") } },
            {
              mimeType: "text/html",
              filename: "",
              headers: [],
              body: { size: 11, data: b64("<p>html</p>") },
            },
          ],
        },
      }),
    )

    expect(parsed.bodyText).toBe("text")
    expect(parsed.bodyHtml).toBe("<p>html</p>")
  })

  it("finds a body nested several levels down", () => {
    // multipart/mixed wrapping multipart/alternative is the ordinary shape of
    // a message with an attachment, and a one-level walk misses the body.
    const parsed = parseGmailMessage(
      message({
        payload: {
          mimeType: "multipart/mixed",
          filename: "",
          headers: [{ name: "From", value: "a@x.com" }],
          parts: [
            {
              mimeType: "multipart/alternative",
              filename: "",
              headers: [],
              parts: [
                {
                  mimeType: "text/plain",
                  filename: "",
                  headers: [],
                  body: { size: 4, data: b64("deep") },
                },
              ],
            },
            {
              mimeType: "application/pdf",
              filename: "invoice.pdf",
              headers: [],
              body: { size: 2048, attachmentId: "att-1" },
            },
          ],
        },
      }),
    )

    expect(parsed.bodyText).toBe("deep")
    expect(parsed.attachments).toEqual([
      { filename: "invoice.pdf", mimeType: "application/pdf", size: 2048, providerAttachmentId: "att-1" },
    ])
  })

  it("keeps the first text part when a message has several", () => {
    const parsed = parseGmailMessage(
      message({
        payload: {
          mimeType: "multipart/mixed",
          filename: "",
          headers: [{ name: "From", value: "a@x.com" }],
          parts: [
            { mimeType: "text/plain", filename: "", headers: [], body: { size: 5, data: b64("first") } },
            { mimeType: "text/plain", filename: "", headers: [], body: { size: 6, data: b64("second") } },
          ],
        },
      }),
    )

    expect(parsed.bodyText).toBe("first")
  })

  it("does not treat an inline image as the body", () => {
    const parsed = parseGmailMessage(
      message({
        payload: {
          mimeType: "multipart/related",
          filename: "",
          headers: [{ name: "From", value: "a@x.com" }],
          parts: [
            { mimeType: "text/html", filename: "", headers: [], body: { size: 3, data: b64("<p>") } },
            {
              mimeType: "image/png",
              filename: "logo.png",
              headers: [],
              body: { size: 99, attachmentId: "att-2" },
            },
          ],
        },
      }),
    )

    expect(parsed.bodyHtml).toBe("<p>")
    expect(parsed.attachments).toHaveLength(1)
  })

  it("ignores a part that has a filename but no attachment id", () => {
    // Gmail reports such parts for some forwarded mail; there is nothing to
    // fetch later, so storing a row would produce a dead download link.
    const parsed = parseGmailMessage(
      message({
        payload: {
          mimeType: "multipart/mixed",
          filename: "",
          headers: [{ name: "From", value: "a@x.com" }],
          parts: [{ mimeType: "application/pdf", filename: "ghost.pdf", headers: [], body: { size: 0 } }],
        },
      }),
    )

    expect(parsed.attachments).toEqual([])
  })

  it("decodes base64url, not plain base64", () => {
    // Gmail's payloads use - and _ ; decoding them as standard base64 corrupts
    // any body containing the affected bytes.
    const raw = "sub?titles>>"
    const parsed = parseGmailMessage(
      message({
        payload: {
          mimeType: "text/plain",
          filename: "",
          headers: [{ name: "From", value: "a@x.com" }],
          body: { size: raw.length, data: Buffer.from(raw, "utf8").toString("base64url") },
        },
      }),
    )

    expect(parsed.bodyText).toBe(raw)
  })

  it("decodes utf-8 bodies", () => {
    const parsed = parseGmailMessage(
      message({
        payload: {
          mimeType: "text/plain",
          filename: "",
          headers: [{ name: "From", value: "a@x.com" }],
          body: { size: 6, data: b64("héllo 中") },
        },
      }),
    )

    expect(parsed.bodyText).toBe("héllo 中")
  })

  it("matches headers case-insensitively", () => {
    // RFC 5322 header names are case-insensitive and Gmail does not normalise.
    const parsed = parseGmailMessage(
      message({
        payload: {
          mimeType: "text/plain",
          filename: "",
          headers: [
            { name: "from", value: "a@x.com" },
            { name: "SUBJECT", value: "shouty" },
          ],
          body: { size: 0 },
        },
      }),
    )

    expect(parsed.fromEmail).toBe("a@x.com")
    expect(parsed.subject).toBe("shouty")
  })

  it("survives a message with no payload at all", () => {
    const parsed = parseGmailMessage({
      id: "bare",
      threadId: null,
      labelIds: [],
      snippet: null,
      internalDate: "0",
    })

    expect(parsed.providerMessageId).toBe("bare")
    expect(parsed.bodyText).toBeNull()
    expect(parsed.fromEmail).toBe("")
    expect(parsed.attachments).toEqual([])
  })
})
