import { describe, expect, it } from "vitest"
import { BODY_CHARS_SENT, buildClassificationPrompt, parseClassification } from "./classify"

const candidates = [
  { id: "id-a", fromEmail: "bank@example.com", subject: "Statement", bodyText: "Your statement" },
  { id: "id-b", fromEmail: "ada@example.com", subject: "Lunch?", bodyText: "Free at one?" },
]

describe("buildClassificationPrompt", () => {
  it("numbers messages from 1", () => {
    const prompt = buildClassificationPrompt(candidates)

    expect(prompt).toContain("[1]")
    expect(prompt).toContain("[2]")
    expect(prompt).not.toContain("[0]")
  })

  it("never puts the database id in the prompt", () => {
    // The model answers by index. Sending ids invites it to invent one, and
    // costs tokens for something the caller already knows.
    expect(buildClassificationPrompt(candidates)).not.toContain("id-a")
  })

  it("truncates a long body", () => {
    const prompt = buildClassificationPrompt([
      { id: "x", fromEmail: "a@x.com", subject: "s", bodyText: "z".repeat(BODY_CHARS_SENT * 3) },
    ])

    expect(prompt).not.toContain("z".repeat(BODY_CHARS_SENT + 1))
  })

  it("handles a message with no subject or body", () => {
    const prompt = buildClassificationPrompt([
      { id: "x", fromEmail: "a@x.com", subject: null, bodyText: null },
    ])

    expect(prompt).toContain("a@x.com")
    expect(prompt).not.toContain("null")
  })
})

describe("parseClassification", () => {
  const ids = ["id-a", "id-b"]

  it("maps results back onto ids by index", () => {
    const parsed = parseClassification(
      JSON.stringify({
        results: [
          { n: 1, category: "finance", importance: "medium" },
          { n: 2, category: "personal", importance: "high" },
        ],
      }),
      ids,
    )

    expect(parsed).toEqual([
      { id: "id-a", category: "finance", importance: "medium" },
      { id: "id-b", category: "personal", importance: "high" },
    ])
  })

  it("coerces a category outside the enum to other", () => {
    // A hallucinated label must not reach a column with a check on it.
    const parsed = parseClassification(
      JSON.stringify({ results: [{ n: 1, category: "urgent-ish", importance: "high" }] }),
      ["id-a"],
    )

    expect(parsed[0]).toEqual({ id: "id-a", category: "other", importance: "high" })
  })

  it("coerces an importance outside the enum to low", () => {
    const parsed = parseClassification(
      JSON.stringify({ results: [{ n: 1, category: "work", importance: "URGENT" }] }),
      ["id-a"],
    )

    expect(parsed[0].importance).toBe("low")
  })

  it("accepts case and whitespace variation", () => {
    const parsed = parseClassification(
      JSON.stringify({ results: [{ n: 1, category: " Finance ", importance: "High" }] }),
      ["id-a"],
    )

    expect(parsed[0]).toEqual({ id: "id-a", category: "finance", importance: "high" })
  })

  it("fills in a row the model omitted", () => {
    // Every selected row must come back classified. A row left out here would
    // be picked up by the next drain, and the next, forever.
    const parsed = parseClassification(JSON.stringify({ results: [{ n: 2, category: "work", importance: "low" }] }), ids)

    expect(parsed).toHaveLength(2)
    expect(parsed[0]).toEqual({ id: "id-a", category: "other", importance: "low" })
  })

  it("ignores an index the model invented", () => {
    const parsed = parseClassification(
      JSON.stringify({ results: [{ n: 99, category: "work", importance: "high" }] }),
      ["id-a"],
    )

    expect(parsed).toEqual([{ id: "id-a", category: "other", importance: "low" }])
  })

  it("returns a default for every row when the response is not JSON", () => {
    const parsed = parseClassification("I'm sorry, I can't help with that.", ids)

    expect(parsed).toEqual([
      { id: "id-a", category: "other", importance: "low" },
      { id: "id-b", category: "other", importance: "low" },
    ])
  })

  it("reads a bare array as well as a results object", () => {
    const parsed = parseClassification(JSON.stringify([{ n: 1, category: "social", importance: "low" }]), ["id-a"])

    expect(parsed[0].category).toBe("social")
  })

  it("strips a markdown code fence", () => {
    // Models wrap JSON in ``` even when told not to.
    const parsed = parseClassification(
      '```json\n{"results":[{"n":1,"category":"work","importance":"high"}]}\n```',
      ["id-a"],
    )

    expect(parsed[0]).toEqual({ id: "id-a", category: "work", importance: "high" })
  })

  it("is empty for no candidates", () => {
    expect(parseClassification("{}", [])).toEqual([])
  })
})
