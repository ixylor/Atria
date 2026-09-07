/**
 * Error copy lives here rather than in a component so the tray and the drop
 * panel cannot drift into describing the same failure two different ways.
 */
const MESSAGES: Record<string, string> = {
  "name-taken": "A file with that name is already here. Rename it and try again.",
  "storage-unavailable": "Telegram storage is not reachable. Check the storage channel setup.",
  "session-expired": "That upload timed out. Drop the file again to resume where it stopped.",
  "chunk-corrupt": "A chunk arrived corrupted. Try the upload again.",
  "rate-limited": "Telegram is rate-limiting us. The upload will keep retrying.",
  "chunk-size-mismatch": "The file changed while it was uploading. Drop it again.",
}

export function uploadErrorMessage(code: string): string {
  return MESSAGES[code] ?? `Upload failed (${code}).`
}
