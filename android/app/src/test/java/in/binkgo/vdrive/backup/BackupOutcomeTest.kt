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
    fun `an unrecognised slug is terminal`() {
        // Guessing that an unknown failure will fix itself is how an item
        // retries forever. A slug we do not know is one a human should see.
        assertFalse(BackupOutcome.isRetryable("something-new-from-the-server"))
        assertFalse(BackupOutcome.isRetryable(""))
    }
}
