/**
 * Error copy lives here rather than in a component so the download button
 * cannot drift into describing a failure differently than the upload tray
 * does. `chunk-corrupt`, `storage-unavailable`, and `rate-limited` are
 * shared with `lib/upload/messages.ts` on purpose and must read identically
 * there and here — the underlying failure is the same regardless of which
 * button the user pressed, so keep this wording in sync with that file.
 */
const MESSAGES: Record<string, string> = {
  "hash-mismatch": "The reassembled file did not match its checksum. Nothing was saved.",
  "chunk-corrupt": "A chunk arrived corrupted. Try the upload again.",
  "storage-unavailable": "Telegram storage is not reachable. Check the storage channel setup.",
  "rate-limited": "Telegram is rate-limiting us. The upload will keep retrying.",
  "not-found": "That file is no longer available.",
}

export function downloadErrorMessage(code: string): string {
  return MESSAGES[code] ?? `Download failed (${code}).`
}
