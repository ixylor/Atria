package `in`.binkgo.atria.net

import `in`.binkgo.atria.BuildConfig

/**
 * Which server this install talks to.
 *
 * The build default is production for every build type. The override exists so
 * a deliberate test against another server does not need a rebuild — see
 * `atria.serverUrl` in `app/build.gradle.kts`.
 */
object ServerUrl {

    /**
     * A saved address always wins, tunnel or not.
     *
     * This used to reject any ngrok-style host on the theory that such an
     * address could only be a stale leftover from before there was a real
     * deployment. That was wrong in the case that matters: someone developing
     * against a local server through a tunnel types the address in, and the app
     * silently replaced it with the build default — so the setting appeared to
     * revert itself every time, with no explanation.
     *
     * A genuinely dead tunnel is already handled honestly elsewhere: the
     * request fails, `AppUiState.Unreachable` appears, and it offers the
     * address as an editable field. Telling the user their server is
     * unreachable and letting them fix it is better than quietly overruling
     * what they typed.
     */
    fun resolve(override: String?): String {
        val candidate = override?.trim()
        val chosen = candidate?.takeIf { it.isNotEmpty() } ?: BuildConfig.DEFAULT_SERVER_URL
        // Callers build paths as baseUrl + "/api/…"; a trailing slash here
        // yields "//api/…" and a 404 that reads like a routing bug.
        return chosen.trimEnd('/')
    }
}
