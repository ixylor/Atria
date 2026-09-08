import { describe, expect, it, vi } from "vitest"
import { renderToStaticMarkup } from "react-dom/server"
import { App } from "antd"
import { ChannelList, type OnboardingChannel } from "./channel-list"

function channel(overrides: Partial<OnboardingChannel> = {}): OnboardingChannel {
  return {
    id: "c1",
    chatId: "-1001234567890",
    title: "Ada's archive",
    selected: false,
    ...overrides,
  }
}

function render(channels: OnboardingChannel[], selectingId: string | null = null) {
  return renderToStaticMarkup(
    <App>
      <ChannelList channels={channels} selectingId={selectingId} onSelect={vi.fn()} />
    </App>,
  )
}

describe("ChannelList", () => {
  /**
   * A bot cannot list the channels it belongs to, so "nothing here" is the
   * normal opening state of onboarding rather than something going wrong. The
   * copy has to tell the user what to do next, and must not look like a
   * failure — antd's error surfaces are the tell.
   */
  it("reads as an instruction when nothing has been discovered", () => {
    const html = render([])

    expect(html).toContain("Add the bot to your channel, then refresh.")
    expect(html).not.toContain("ant-alert")
    expect(html).not.toMatch(/error|failed|sorry/i)
  })

  it("names each channel and offers to use it", () => {
    const html = render([channel()])

    expect(html).toContain("Ada&#x27;s archive")
    expect(html).toContain("-1001234567890")
    expect(html).toContain("Use this channel")
  })

  // Without a title the id is all the user has to recognise it by, so it has to
  // be the heading rather than a subtitle under an empty one.
  it("falls back to the chat id for an untitled channel", () => {
    const html = render([channel({ title: null })])

    expect(html).toContain("-1001234567890")
    expect(html).toContain("Use this channel")
  })

  it("marks the channel already in use", () => {
    expect(render([channel({ selected: true })])).toContain("In use")
    expect(render([channel({ selected: false })])).not.toContain("In use")
  })

  // Two selects in flight would race each other to /drive.
  it("locks the other rows while one is being selected", () => {
    const html = render([channel(), channel({ id: "c2", title: "Spare" })], "c1")

    expect(html).toContain("ant-btn-loading")
    expect(html).toContain("disabled")
  })
})
