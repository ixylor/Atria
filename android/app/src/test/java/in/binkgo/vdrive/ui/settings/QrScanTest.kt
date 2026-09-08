package `in`.binkgo.vdrive.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A QR code is an untrusted input that arrives in a single gesture, so what it
 * is allowed to mean is worth pinning down.
 */
class QrScanTest {

    @Test
    fun `accepts http and https addresses`() {
        assertEquals("https://v.example.com", serverUrlFromScan("https://v.example.com"))
        assertEquals("http://192.168.1.4:3000", serverUrlFromScan("http://192.168.1.4:3000"))
    }

    @Test
    fun `strips surrounding space and a trailing slash`() {
        // Callers build paths as baseUrl + "/api/...", so a trailing slash here
        // becomes "//api/..." and a 404 that reads like a routing bug.
        assertEquals("https://v.example.com", serverUrlFromScan("  https://v.example.com/  "))
    }

    @Test
    fun `rejects schemes the app cannot talk to`() {
        // A wifi or contact QR is the realistic thing to scan by accident, and
        // accepting one would present later as the server being down.
        assertNull(serverUrlFromScan("WIFI:S:home;T:WPA;P:hunter2;;"))
        assertNull(serverUrlFromScan("ftp://v.example.com"))
        assertNull(serverUrlFromScan("v.example.com"))
        assertNull(serverUrlFromScan("javascript:alert(1)"))
    }

    @Test
    fun `rejects a scheme with no host`() {
        assertNull(serverUrlFromScan("https://"))
        assertNull(serverUrlFromScan("http:///api"))
    }

    @Test
    fun `rejects empty input`() {
        assertNull(serverUrlFromScan(""))
        assertNull(serverUrlFromScan("   "))
    }
}
