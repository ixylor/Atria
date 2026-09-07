"use client"

import { App } from "antd"

/**
 * antd ships no "use client" directives, so a Server Component rendering
 * `App` sees an undefined element type. This wrapper is the client boundary.
 * `App` is what gives `App.useApp()`'s `message` and `modal` a host.
 *
 * The className is load-bearing, not decoration: antd's `App` defaults to
 * `component="div"` (node_modules/antd/lib/app/App.js), and that div's own
 * stylesheet sets only color/font — no display, no height. Every page in
 * this app relies on `body.flex.flex-col` handing flex-grow down to a
 * `main.flex-1` (see app/login/page.tsx, app/drive/page.tsx); a plain block
 * `div.ant-app` sitting between them breaks that chain and collapses `main`
 * to content height. Don't remove this className as "unused" — do it and
 * `/login`'s card jams to the top of the page instead of centering.
 */
export function AntdApp({ children }: { children: React.ReactNode }) {
  return <App className="flex min-h-0 flex-1 flex-col">{children}</App>
}
