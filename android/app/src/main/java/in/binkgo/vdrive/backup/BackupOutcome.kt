package `in`.binkgo.vdrive.backup

/**
 * Splits an upload failure into "try this again later" and "this will never
 * work".
 *
 * The distinction is the whole point. Before it existed every non-success
 * collapsed to one `Failed` state, so a moment without signal painted a
 * permanent red badge on a photo and asked the user to retry it by hand. Only
 * a problem with the file itself should be able to do that.
 *
 * A pure function over the server's own error slugs, deliberately free of
 * Android types so it can be tested exhaustively on the JVM.
 */
object BackupOutcome {

    private val RETRYABLE =
        setOf("offline", "unauthorized", "storage-unavailable", "rate-limited", "retries-exhausted")

    /**
     * `unauthorized` is retryable on purpose: it means the session lapsed, not
     * that the photo cannot be backed up. The worker stops the run when it sees
     * one — draining a queue that will 401 on every item is pointless — and the
     * next run after a sign-in carries it.
     *
     * An unrecognised slug is terminal. Assuming an unknown failure will fix
     * itself is how an item retries forever; a slug we do not know is one a
     * human should be shown.
     */
    fun isRetryable(code: String): Boolean {
        if (code in RETRYABLE) return true
        // `ChunkedUploader` falls back to `http-<status>` when the server sent
        // no slug of its own, so the status is the only signal left.
        val status = code.removePrefix("http-").toIntOrNull() ?: return false
        return status == 401 || status == 408 || status == 429 || status >= 500
    }
}
