"use client"

import { App } from "antd"

/**
 * antd ships no "use client" directives, so a Server Component rendering
 * `App` sees an undefined element type. This wrapper is the client boundary.
 * `App` is what gives `App.useApp()`'s `message` and `modal` a host.
 */
export function AntdApp({ children }: { children: React.ReactNode }) {
  return <App>{children}</App>
}
