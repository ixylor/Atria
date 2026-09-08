import { describe, expect, it, vi } from "vitest"
import { renderToStaticMarkup } from "react-dom/server"
import { App } from "antd"
import type { OnboardingChannel } from "./channel-list"
import { OnboardingShell } from "./onboarding-shell"

// The shell routes to /drive once a channel is chosen. Outside a mounted app
// router `useRouter()` throws rather than returning a stub, so a bare
// renderToStaticMarkup needs this the way a real app needs the provider tree.
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn() }),
}))

function render(botUsername = "vdrive_test_bot", initialChannels: OnboardingChannel[] = []) {
  return renderToStaticMarkup(
    <App>
      <OnboardingShell botUsername={botUsername} initialChannels={initialChannels} />
    </App>,
  )
}

describe("OnboardingShell", () => {
  it("says what to do before showing anything to pick", () => {
    const html = render()

    expect(html).toContain("Create a Telegram channel")
    expect(html).toContain("administrator")
    expect(html).toContain("Refresh")
  })

  /**
   * The handle is copied straight into Telegram's "add admin" search, where a
   * missing or doubled @ is the difference between finding the bot and not.
   * `TELEGRAM_BOT_USERNAME` is configured by hand, so both spellings arrive.
   */
  it("prints the bot handle with exactly one @", () => {
    for (const configured of ["vdrive_test_bot", "@vdrive_test_bot"]) {
      const html = render(configured)

      expect(html).toContain("@vdrive_test_bot")
      expect(html).not.toContain("@@")
    }
  })

  it("offers the manual field as well as the discovered list", () => {
    const html = render()

    expect(html).toContain("Or name the channel yourself")
    expect(html).toContain("@my_channel or -1001234567890")
    expect(html).toContain("Add channel")
  })

  /**
   * The list is server-fetched so the first paint already answers "did the bot
   * see my channel?" — a spinner there reads as "still looking" to a user who
   * was just told to add the bot and come back.
   */
  it("shows the server-fetched channels on the first paint", () => {
    const html = render("vdrive_test_bot", [
      { id: "c1", chatId: "-1001234567890", title: "Ada's archive", selected: false },
    ])

    expect(html).toContain("Ada&#x27;s archive")
    expect(html).not.toContain("No channels yet")
  })

  // The env var is the bot's username and nothing else: no token, no secret,
  // no database credential may ride along to the browser on this page.
  it("leaks no other configuration into the markup", () => {
    const html = render()

    expect(html).not.toContain(process.env.TELEGRAM_BOT_TOKEN)
    expect(html).not.toContain(process.env.BETTER_AUTH_SECRET)
    expect(html).not.toContain(process.env.DATABASE_URL)
  })
})
