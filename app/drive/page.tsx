import { requireSession } from "@/lib/auth/session"
import { DriveShell } from "./drive-shell"

export default async function DrivePage() {
  const { user } = await requireSession()

  return (
    <main className="flex flex-1 flex-col">
      <DriveShell userName={user.name} />
    </main>
  )
}
