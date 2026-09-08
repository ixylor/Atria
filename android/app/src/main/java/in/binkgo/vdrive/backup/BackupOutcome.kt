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
     * How many goes an item gets before a retryable failure is reported as a
     * real one.
     *
     * A cap exists because retrying in silence forever is indistinguishable
     * from being stuck: the tile spins, the count never falls, and nothing ever
     * explains why. Five attempts against WorkManager's exponential backoff is
     * roughly half an hour of trying, which is long enough to ride out a tunnel
     * restart or a walk through a dead spot.
     */
    const val MAX_ATTEMPTS = 5

    /**
     * Whether this failure is worth another go, given how many have already
     * been spent on the item.
     *
     * Separate from [isRetryable] because the two questions are different: what
     * kind of failure this is never changes, but whether to keep going depends
     * on history.
     */
    fun shouldRetry(code: String, attemptsSoFar: Int): Boolean =
        isRetryable(code) && attemptsSoFar + 1 < MAX_ATTEMPTS

    /**
     * Failures that a retry can never fix, listed rather than left to the
     * fallback so the intent survives a future change to it.
     *
     * `onboarding-required` is the case that matters: the user has not chosen
     * a channel yet, so there is nowhere to put the file. Nothing about
     * waiting changes that — only the user picking a channel does — and a
     * queue that kept retrying would burn the attempt budget of every item in
     * it before anyone was told why.
     */
    private val TERMINAL = setOf("onboarding-required")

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
        if (code in TERMINAL) return false
        if (code in RETRYABLE) return true
        // `ChunkedUploader` falls back to `http-<status>` when the server sent
        // no slug of its own, so the status is the only signal left.
        val status = code.removePrefix("http-").toIntOrNull() ?: return false
        return status == 401 || status == 408 || status == 429 || status >= 500
    }
}
