const UNITS = ["B", "KB", "MB", "GB", "TB"] as const

/** Binary steps with the decimal labels file managers actually show. */
export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  let value = bytes
  let unit = 0
  while (value >= 1024 && unit < UNITS.length - 1) {
    value /= 1024
    unit += 1
  }
  return `${value.toFixed(1)} ${UNITS[unit]}`
}

/**
 * A timestamp that renders identically everywhere.
 *
 * `toLocaleString()` must never be called during SSR: the server's locale and
 * time zone are not the viewer's, so the two renders disagree and React throws
 * a hydration mismatch. Components show this first and upgrade to the viewer's
 * locale after mount.
 */
export function formatUtcStamp(iso: string): string {
  return `${iso.slice(0, 10)} ${iso.slice(11, 16)} UTC`
}
