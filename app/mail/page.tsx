import { requireSession } from "@/lib/auth/session"
import { listAccounts, listMessages } from "@/lib/mail/repository"
import { MailShell } from "./mail-shell"

export const dynamic = "force-dynamic"

/**
 * The first page is rendered on the server so the inbox is readable before any
 * JavaScript has run. Everything after it — filtering, searching, paging — is
 * the client fetching `/api/mail/messages`, which is the same endpoint the
 * Android client will use.
 */
export default async function MailPage() {
  const { user } = await requireSession()

  const [accounts, messages] = await Promise.all([
    listAccounts(user.id),
    // The default view: High and Medium, plus anything not yet classified.
    listMessages(user.id, {}, null, 50),
  ])

  return (
    <main className="flex flex-1 flex-col">
      <MailShell
        accounts={accounts}
        initialMessages={messages.map((message) => ({
          ...message,
          // Dates do not survive the server/client boundary as Dates.
          sentAt: message.sentAt.toISOString(),
        }))}
      />
    </main>
  )
}
