import { redirect } from "next/navigation"
import { requireSession } from "@/lib/auth/session"
import { listChildren } from "@/lib/drive/list"
import { fetchOnboardingStatus } from "@/app/onboarding/server-data"
import { DriveShell } from "./drive-shell"

export default async function DrivePage() {
  const { user } = await requireSession()

  // Files have nowhere to go until the user has chosen a channel of their own.
  const status = await fetchOnboardingStatus()
  if (status?.needsOnboarding) redirect("/onboarding")

  const entries = await listChildren(user.id, null)

  return (
    <main className="flex flex-1 flex-col">
      <DriveShell userName={user.name} entries={entries} />
    </main>
  )
}
