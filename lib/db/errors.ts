/**
 * Postgres 23505, a unique violation.
 *
 * Read off the driver's error code rather than matched on a message, which
 * changes between versions and locales. Drizzle wraps driver errors and keeps
 * the original as `cause`, so the chain is followed a few levels down.
 */
export function isUniqueViolation(error: unknown): boolean {
  let current: unknown = error
  for (let depth = 0; depth < 4 && typeof current === "object" && current !== null; depth++) {
    if ((current as { code?: unknown }).code === "23505") return true
    current = (current as { cause?: unknown }).cause
  }
  return false
}
