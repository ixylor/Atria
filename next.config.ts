import type { NextConfig } from "next";

const nextConfig: NextConfig = {
  /**
   * Hosts allowed to request dev-only assets (`/_next/*`, HMR).
   *
   * `next dev` serves those only to the host it was started on, so reaching the
   * dev server through a tunnel gets a blocked request and a page that loads
   * without styles or hot reload. Wildcards are supported, which matters here:
   * a free ngrok subdomain changes on every restart, and listing the exact host
   * would mean editing this file and restarting the server each time.
   *
   * Development only — `next build` ignores it, so this widens nothing in
   * production.
   */
  allowedDevOrigins: [
    "*.ngrok-free.app",
    "*.ngrok.io",
    "*.ngrok.app",
    "*.loca.lt",
    "*.trycloudflare.com",
  ],
};

export default nextConfig;
