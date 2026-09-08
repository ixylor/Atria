package `in`.binkgo.vdrive.backup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupOutcomeTest {

    @Test
    fun `transient conditions are retryable`() {
        listOf("offline", "unauthorized", "storage-unavailable", "rate-limited", "retries-exhausted")
            .forEach { assertTrue(it, BackupOutcome.isRetryable(it)) }
    }

    @Test
    fun `server-side and auth http statuses are retryable`() {
        listOf("http-401", "http-408", "http-429", "http-500", "http-502", "http-503").forEach {
            assertTrue(it, BackupOutcome.isRetryable(it))
        }
    }

    @Test
    fun `problems with the file itself are terminal`() {
        listOf(
                "cannot-read-file",
                "file-shorter-than-declared",
                "chunk-corrupt",
                "chunk-size-mismatch",
                "index-out-of-range",
                "bad-init-response",
                "http-400",
                "http-404",
            )
            .forEach { assertFalse(it, BackupOutcome.isRetryable(it)) }
    }

    @Test
    fun `a retryable failure gives up eventually rather than retrying forever`() {
        // Retrying in silence forever is indistinguishable from being stuck.
        // After enough goes the user needs to see it and decide.
        assertTrue(BackupOutcome.shouldRetry("offline", attemptsSoFar = 0))
        assertTrue(BackupOutcome.shouldRetry("offline", attemptsSoFar = 3))
        assertFalse(BackupOutcome.shouldRetry("offline", attemptsSoFar = 4))
        assertFalse(BackupOutcome.shouldRetry("unauthorized", attemptsSoFar = 9))
    }

    @Test
    fun `a terminal failure is never retried, however few attempts have been made`() {
        assertFalse(BackupOutcome.shouldRetry("chunk-corrupt", attemptsSoFar = 0))
    }

    @Test
    fun `needing onboarding is terminal, not retryable`() {
        // Nothing but the user choosing a channel can fix this, so retrying
        // would spend every attempt an item has and still fail.
        assertFalse(BackupOutcome.isRetryable("onboarding-required"))
        assertFalse(BackupOutcome.shouldRetry("onboarding-required", attemptsSoFar = 0))
    }

    @Test
    fun `an unrecognised slug is terminal`() {
        // Guessing that an unknown failure will fix itself is how an item
        // retries forever. A slug we do not know is one a human should see.
        assertFalse(BackupOutcome.isRetryable("something-new-from-the-server"))
        assertFalse(BackupOutcome.isRetryable(""))
    }
}
