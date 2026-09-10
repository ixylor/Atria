import {
  MAIL_CATEGORIES,
  MAIL_IMPORTANCES,
  type MailCategory,
  type MailImportance,
} from "@/lib/db/schema"
import { env, requireEnv } from "@/lib/env"

/**
 * Category and importance for a batch of messages, from Azure OpenAI.
 *
 * One call per batch rather than one per message: the request overhead and the
 * instruction preamble are paid once instead of twenty times, and that ratio
 * is most of the running cost of this feature.
 *
 * Nothing here retries. A failed call leaves the rows unclassified, and
 * "unclassified" is already the work queue — the next drain picks them up.
 */

/** How much of a body the model sees. The rest is boilerplate and quoted replies. */
export const BODY_CHARS_SENT = 1_500

/** Chosen so one request stays well inside any context limit and any timeout. */
export const CLASSIFY_BATCH_SIZE = 20

export type Candidate = {
  id: string
  fromEmail: string
  subject: string | null
  bodyText: string | null
}

export type Classification = {
  id: string
  category: MailCategory
  importance: MailImportance
}

/**
 * What an unclassifiable message gets. `other`/`low` rather than a null:
 * a row must leave the queue even when the answer was useless, or one
 * malformed response wedges the drain forever.
 */
const FALLBACK = { category: "other", importance: "low" } as const

const INSTRUCTIONS = `You sort a person's email. For each numbered message, return a category and an importance.

Categories: ${MAIL_CATEGORIES.join(", ")}
Importance: ${MAIL_IMPORTANCES.join(", ")}

Guidance:
- personal: written by a human who knows the reader, to them specifically.
- work: colleagues, clients, projects, work tools.
- finance: banks, cards, invoices, receipts, tax, payslips, investments.
- promotions: marketing, sales, offers, anything trying to sell something.
- newsletters: subscribed bulk content the reader opted into.
- social: notifications from social networks and community sites.
- spam_ish: unsolicited, phishing-like, or a mailing list never opted into.
- other: none of the above.
- high: needs the reader to act, or is time-critical, or is from a person who
  expects a reply. Security alerts and payment failures are high.
- medium: worth reading but nothing breaks if it waits.
- low: bulk, automated, or safely ignorable.

Reply with JSON only: {"results":[{"n":1,"category":"...","importance":"..."}]}
Include every number exactly once.`

export function buildClassificationPrompt(candidates: Candidate[]): string {
  const blocks = candidates.map((candidate, index) => {
    const body = (candidate.bodyText ?? "").slice(0, BODY_CHARS_SENT).trim()
    return [
      `[${index + 1}]`,
      `From: ${candidate.fromEmail}`,
      `Subject: ${candidate.subject ?? "(none)"}`,
      body.length > 0 ? `Body: ${body}` : "Body: (empty)",
    ].join("\n")
  })

  return `${INSTRUCTIONS}\n\n${blocks.join("\n\n")}`
}

function coerceCategory(raw: unknown): MailCategory {
  const value = typeof raw === "string" ? raw.trim().toLowerCase() : ""
  return (MAIL_CATEGORIES as readonly string[]).includes(value)
    ? (value as MailCategory)
    : FALLBACK.category
}

function coerceImportance(raw: unknown): MailImportance {
  const value = typeof raw === "string" ? raw.trim().toLowerCase() : ""
  return (MAIL_IMPORTANCES as readonly string[]).includes(value)
    ? (value as MailImportance)
    : FALLBACK.importance
}

/** Models wrap JSON in a fence even when told not to. */
function stripFence(raw: string): string {
  return raw.trim().replace(/^```(?:json)?\s*/i, "").replace(/\s*```$/, "")
}

/**
 * Maps a model response back onto the ids it was asked about.
 *
 * Every id gets a row out, whatever came back — an omitted index, an invented
 * one, a refusal, or JSON that will not parse. The invariant this protects is
 * that a classification pass always empties the batch it selected.
 */
export function parseClassification(raw: string, ids: string[]): Classification[] {
  const byIndex = new Map<number, { category: MailCategory; importance: MailImportance }>()

  try {
    const parsed: unknown = JSON.parse(stripFence(raw))
    const results = Array.isArray(parsed)
      ? parsed
      : Array.isArray((parsed as { results?: unknown })?.results)
        ? (parsed as { results: unknown[] }).results
        : []

    for (const result of results) {
      const row = result as { n?: unknown; category?: unknown; importance?: unknown }
      const n = Number(row?.n)
      if (!Number.isInteger(n) || n < 1 || n > ids.length) continue

      byIndex.set(n, {
        category: coerceCategory(row.category),
        importance: coerceImportance(row.importance),
      })
    }
  } catch {
    // Fall through: every id below gets the fallback.
  }

  return ids.map((id, index) => ({ id, ...(byIndex.get(index + 1) ?? FALLBACK) }))
}

/**
 * One Azure OpenAI call for the whole batch.
 *
 * Throws on a transport or API failure, which the caller turns into "wrote
 * nothing, try next drain". `response_format: json_object` makes a prose
 * answer far less likely, and `parseClassification` handles it when it happens
 * anyway.
 */
export async function classifyBatch(candidates: Candidate[]): Promise<Classification[]> {
  if (candidates.length === 0) return []

  const endpoint = requireEnv("AZURE_OPENAI_ENDPOINT").replace(/\/$/, "")
  const deployment = requireEnv("AZURE_OPENAI_DEPLOYMENT")
  const version = env.AZURE_OPENAI_VERSION ?? "2024-10-21"

  const response = await fetch(
    `${endpoint}/openai/deployments/${deployment}/chat/completions?api-version=${version}`,
    {
      method: "POST",
      headers: {
        "content-type": "application/json",
        "api-key": requireEnv("AZURE_OPENAI_API_KEY"),
      },
      body: JSON.stringify({
        messages: [{ role: "user", content: buildClassificationPrompt(candidates) }],
        // Deterministic: the same mail should sort the same way twice, and
        // there is nothing creative being asked for.
        temperature: 0,
        response_format: { type: "json_object" },
      }),
    },
  )

  if (!response.ok) {
    throw new Error(`Azure OpenAI ${response.status}: ${(await response.text()).slice(0, 300)}`)
  }

  const payload = (await response.json()) as { choices?: { message?: { content?: string } }[] }
  const content = payload.choices?.[0]?.message?.content ?? ""

  return parseClassification(
    content,
    candidates.map((candidate) => candidate.id),
  )
}
