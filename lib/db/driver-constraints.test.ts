import { readFile, readdir } from "node:fs/promises"
import { join } from "node:path"
import { describe, expect, it } from "vitest"

/**
 * The database is reached over Neon's HTTP driver, which cannot open a
 * transaction — `drizzle-orm/neon-http` throws "No transactions support in
 * neon-http driver" the moment `db.transaction()` is called.
 *
 * Nothing else catches this. Route tests mock their repositories, repository
 * code is not unit-tested against a real driver, and `tsc` is perfectly happy
 * because `transaction` exists on the type. The failure surfaces only as a 500
 * in production, from a call site that reads as completely ordinary Drizzle.
 *
 * So this is a guardrail rather than a behaviour test: it reads the source and
 * fails if anyone reaches for the one API this stack does not have. Use
 * `db.batch([...])` instead — it maps to a real transaction over HTTP, at the
 * cost of the statements not being able to depend on each other's results.
 */

const ROOTS = ["lib", "app"]
const SOURCE = /\.tsx?$/
const SKIP = new Set(["node_modules", ".next", "dist"])

async function sourceFiles(dir: string): Promise<string[]> {
  const entries = await readdir(dir, { withFileTypes: true })
  const groups = await Promise.all(
    entries.map(async (entry): Promise<string[]> => {
      if (SKIP.has(entry.name)) return []
      const path = join(dir, entry.name)

      if (entry.isDirectory()) return sourceFiles(path)
      // This file names the forbidden call in its own prose, and a test that
      // fails on itself would be unfixable.
      if (SOURCE.test(entry.name) && entry.name !== "driver-constraints.test.ts") return [path]
      return []
    }),
  )
  return groups.flat()
}

describe("neon-http driver constraints", () => {
  it("has no db.transaction call anywhere, because the driver throws on one", async () => {
    const files = (await Promise.all(ROOTS.map(sourceFiles))).flat()

    const scanned = await Promise.all(
      files.map(async (file) => ({ file, source: await readFile(file, "utf8") })),
    )
    // `db.transaction(` and `database.transaction(` both; the receiver name
    // varies but the member does not.
    const offenders = scanned
      .filter(({ source }) => /\b\w*[Dd]b\.transaction\s*\(/.test(source))
      .map(({ file }) => file)

    expect(offenders).toEqual([])
  })

  it("scans a meaningful number of files, so a broken walk cannot pass vacuously", async () => {
    const files = (await Promise.all(ROOTS.map(sourceFiles))).flat()

    expect(files.length).toBeGreaterThan(50)
  })
})
