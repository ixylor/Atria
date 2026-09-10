"use client"

import { ConfigProvider, theme } from "antd"

/**
 * antd, retinted rather than restyled.
 *
 * The components stay stock — this is a private tool, and rebuilding antd's
 * table and upload affordances to look bespoke would cost a great deal and buy
 * nothing the owner benefits from. What does matter is that antd stops being
 * recognisably antd-blue, so the interface and the mark agree.
 *
 * The palette lives in `app/globals.css` as custom properties, but antd's
 * tokens are read in JS at theme-build time and cannot resolve a `var()`, so
 * the values are repeated here. Keep the two in step.
 */
const UMBRA = "#101e19"
const COURT = "#1b342c"
const PORTICO = "#24463b"
const LUMEN = "#e0a94a"
const CHALK = "#eceee8"
const SAGE = "#90a79a"
const EMBER = "#b4514c"

export function AntdTheme({ children }: { children: React.ReactNode }) {
  return (
    <ConfigProvider
      theme={{
        // Dark is the app's real setting, not an option. Atria is a room with
        // one opening; a white interface would contradict the whole mark.
        algorithm: theme.darkAlgorithm,
        token: {
          colorPrimary: LUMEN,
          colorInfo: LUMEN,
          colorError: EMBER,
          colorSuccess: "#5fd3a0",

          colorBgBase: UMBRA,
          colorBgLayout: UMBRA,
          colorBgContainer: COURT,
          colorBgElevated: PORTICO,

          colorTextBase: CHALK,
          colorTextSecondary: SAGE,
          colorBorder: PORTICO,

          fontFamily: "var(--font-archivo), ui-sans-serif, system-ui, sans-serif",
          // Read at arm's length on a phone as often as at a desk.
          fontSize: 15,
          // Softer than antd's 6, short of the pill shape the mark avoids.
          borderRadius: 10,
          wireframe: false,
        },
        components: {
          // Amber is light, so what sits on it must be the dark ground rather
          // than antd's default white — white on amber fails contrast outright.
          Button: { primaryColor: UMBRA, fontWeight: 600 },
          Card: { colorBgContainer: COURT },
          Alert: { colorText: CHALK },
        },
      }}
    >
      {children}
    </ConfigProvider>
  )
}
