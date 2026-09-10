import type { MailCategory, MailImportance } from "@/lib/db/schema"

/**
 * How categories and importance read on screen.
 *
 * `spam_ish` is the reason this file exists: the enum value is a column name
 * and cannot carry a space, but "Spam-ish" is what a person should see.
 */
export const CATEGORY_LABELS: Record<MailCategory, string> = {
  personal: "Personal",
  work: "Work",
  finance: "Finance",
  promotions: "Promotions",
  newsletters: "Newsletters",
  social: "Social",
  spam_ish: "Spam-ish",
  other: "Other",
}

/**
 * Tag colours. Deliberately not the amber the app uses for its own actions —
 * a category is information, not something to press.
 */
export const CATEGORY_COLORS: Record<MailCategory, string> = {
  personal: "green",
  work: "geekblue",
  finance: "gold",
  promotions: "magenta",
  newsletters: "purple",
  social: "cyan",
  spam_ish: "volcano",
  other: "default",
}

export const IMPORTANCE_LABELS: Record<MailImportance, string> = {
  high: "High",
  medium: "Medium",
  low: "Low",
}

/**
 * A date as a mail client shows it: a time today, a weekday this week, a date
 * beyond that. The full timestamp is in the detail view.
 */
export function formatSentAt(iso: string): string {
  const sent = new Date(iso)
  const elapsed = Date.now() - sent.getTime()
  const DAY = 24 * 60 * 60 * 1000

  if (elapsed < DAY && new Date().getDate() === sent.getDate()) {
    return sent.toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" })
  }
  if (elapsed < 7 * DAY) {
    return sent.toLocaleDateString(undefined, { weekday: "short" })
  }
  return sent.toLocaleDateString(undefined, { day: "numeric", month: "short" })
}

/** Bytes as a person reads them. */
export function formatSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}
