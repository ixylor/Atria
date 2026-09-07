import type { DriveEntry } from "@/lib/drive/list"

export type TileKind = "folder" | "media" | "placeholder"

/**
 * Which tile an entry gets.
 *
 * A stored preview — not the MIME type — is the signal. An image whose preview
 * failed to generate has no bytes to show, so asking for them would produce a
 * broken tile where a placeholder is the honest answer.
 */
export function tileKindFor(entry: DriveEntry): TileKind {
  if (entry.kind === "folder") return "folder"
  return entry.preview ? "media" : "placeholder"
}

export type FileFamily = "image" | "video" | "audio" | "pdf" | "archive" | "text" | "other"

const ARCHIVE_TYPES = new Set([
  "application/zip",
  "application/x-tar",
  "application/gzip",
  "application/x-7z-compressed",
  "application/vnd.rar",
])

/** Coarse enough that one icon per family is honest, fine enough to be useful. */
export function fileFamilyFor(mimeType: string | null): FileFamily {
  if (!mimeType) return "other"
  const type = mimeType.split(";")[0].trim().toLowerCase()

  if (type.startsWith("image/")) return "image"
  if (type.startsWith("video/")) return "video"
  if (type.startsWith("audio/")) return "audio"
  if (type.startsWith("text/")) return "text"
  if (type === "application/pdf") return "pdf"
  if (ARCHIVE_TYPES.has(type)) return "archive"
  return "other"
}
