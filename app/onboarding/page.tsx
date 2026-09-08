import { redirect } from "next/navigation"
import { requireSession } from "@/lib/auth/session"
import { env } from "@/lib/env"
import { OnboardingShell } from "./onboarding-shell"
import { fetchDiscoveredChannels, fetchOnboardingStatus } from "./server-data"

export default async function OnboardingPage() {
  await requireSession()

  // Someone who already has a channel has no business here — most often they
  // arrived by a bookmark or the back button after finishing.
  const status = await fetchOnboardingStatus()
  if (status && !status.needsOnboarding) redirect("/drive")

  return (
    <main className="flex flex-1 items-center justify-center p-6">
      {/* The bot's handle is the one server value this screen needs, and it is
          passed down rather than read in the browser so nothing else about the
          environment has to cross that line to render an instruction. */}
      <OnboardingShell
        botUsername={env.TELEGRAM_BOT_USERNAME}
        initialChannels={await fetchDiscoveredChannels()}
      />
    </main>
  )
}
