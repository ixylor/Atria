package `in`.binkgo.vdrive.net

import `in`.binkgo.vdrive.BuildConfig

/**
 * Which server this install talks to.
 *
 * The build default points a debug build at the emulator's host alias and a
 * release build at production. The override exists so testing against a tunnel
 * or a LAN address does not need a rebuild — see `vdrive.serverUrl` in
 * `app/build.gradle.kts`.
 */
object ServerUrl {
    fun resolve(override: String?): String {
        val candidate = override?.trim()
        val chosen = if (candidate.isNullOrEmpty()) BuildConfig.DEFAULT_SERVER_URL else candidate
        // Callers build paths as baseUrl + "/api/…"; a trailing slash here
        // yields "//api/…" and a 404 that reads like a routing bug.
        return chosen.trimEnd('/')
    }
}
