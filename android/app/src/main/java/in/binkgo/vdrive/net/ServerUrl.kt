package `in`.binkgo.vdrive.net

import `in`.binkgo.vdrive.BuildConfig

/**
 * Which server this install talks to.
 *
 * The build default is production for every build type. The override exists so
 * a deliberate test against another server does not need a rebuild — see
 * `vdrive.serverUrl` in `app/build.gradle.kts`.
 */
object ServerUrl {

    /**
     * Hosts that only ever belonged to a temporary tunnel.
     *
     * The app was tested through tunnels before it had a real deployment, and
     * those addresses are saved on the device. They stop resolving the moment
     * the tunnel restarts, so an install still holding one talks to nothing —
     * which looks like a broken app rather than a stale setting, and the user
     * has no way to tell the difference.
     *
     * Matched on the host's suffix rather than anywhere in the string, so an
     * ordinary domain that happens to contain one of these words is left alone.
     */
    private val TUNNEL_SUFFIXES =
        listOf(".ngrok-free.app", ".ngrok.io", ".ngrok.app", ".loca.lt", ".trycloudflare.com")

    private fun isDeadTunnel(url: String): Boolean {
        val host =
            url.substringAfter("://", url).substringBefore('/').substringBefore(':').lowercase()
        return TUNNEL_SUFFIXES.any { host.endsWith(it) }
    }

    fun resolve(override: String?): String {
        val candidate = override?.trim()
        val usable = if (candidate.isNullOrEmpty() || isDeadTunnel(candidate)) null else candidate
        val chosen = usable ?: BuildConfig.DEFAULT_SERVER_URL
        // Callers build paths as baseUrl + "/api/…"; a trailing slash here
        // yields "//api/…" and a 404 that reads like a routing bug.
        return chosen.trimEnd('/')
    }
}
