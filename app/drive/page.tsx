import { requireSession } from "@/lib/auth/session"
import { listChildren } from "@/lib/drive/list"
import { DriveShell } from "./drive-shell"

export default async function DrivePage() {
  const { user } = await requireSession()
  const entries = await listChildren(user.id, null)

  return (
    <main className="flex flex-1 flex-col">
      <DriveShell userName={user.name} entries={entries} />
    </main>
  )
}
