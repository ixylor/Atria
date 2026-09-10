package `in`.binkgo.atria.drive

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.CookieStore
import `in`.binkgo.atria.net.PersistentCookieJar
import java.io.ByteArrayOutputStream
import java.io.IOException
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class InMemoryCookieStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

/**
 * Robolectric because [DataSpec] addresses bytes by `android.net.Uri`, which
 * throws "not mocked" under a bare JVM test. Pinned to 34 rather than the
 * project's compileSdk so the test does not start failing the day the SDK is
 * bumped ahead of Robolectric's shipped runtimes — nothing under test is
 * SDK-sensitive.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChunkDataSourceTest {
    /**
     * A test-sized chunk. The real 4 MiB constant would make every assertion
     * here allocate megabytes to prove arithmetic that does not care about the
     * magnitude — hence [ChunkDataSource]'s injectable `chunkSize`.
     */
    private val chunk = 1024

    /** Two whole chunks and a deliberately short third. */
    private val fileSize = 2560

    private lateinit var server: MockWebServer
    private lateinit var api: ApiClient

    /**
     * A position-derived pattern, so a wrong offset produces wrong bytes
     * rather than plausible ones. 251 is prime and coprime with the chunk
     * size, so the pattern does not repeat on a chunk boundary — an off-by-one
     * chunk would otherwise be invisible.
     */
    private val content = ByteArray(fileSize) { (it % 251).toByte() }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = ApiClient(server.url("/").toString().trimEnd('/'), PersistentCookieJar(InMemoryCookieStore()))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    /** Serves whole chunks of [content], optionally refusing one of them. */
    private fun serveChunks(failingIndex: Int = -1) {
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val index = request.path!!.substringAfterLast('/').toInt()
                    if (index == failingIndex) return MockResponse().setResponseCode(500)

                    val start = index * chunk
                    if (start >= content.size) return MockResponse().setResponseCode(404)
                    val end = minOf(start + chunk, content.size)
                    return MockResponse().setBody(Buffer().write(content, start, end - start))
                }
            }
    }

    private fun source() = ChunkDataSource(api, chunkSize = chunk)

    private fun spec(position: Long = 0, length: Long = C.LENGTH_UNSET.toLong()) =
        DataSpec.Builder()
            .setUri(ChunkDataSource.uriFor("n1", fileSize.toLong()))
            .setPosition(position)
            .setLength(length)
            .build()

    /** Drains the source with a buffer smaller than a chunk, as Media3 does. */
    private fun drain(source: ChunkDataSource, bufferSize: Int = 300): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(bufferSize)
        while (true) {
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) return out.toByteArray()
            out.write(buffer, 0, read)
        }
    }

    @Test
    fun `a sequential read reproduces the file byte for byte`() {
        serveChunks()
        val source = source()

        assertEquals(fileSize.toLong(), source.open(spec()))
        assertArrayEquals(content, drain(source))
    }

    @Test
    fun `reports the uri it is open on, and nothing once closed`() {
        serveChunks()
        val source = source()

        source.open(spec())
        assertEquals("atria://file/n1?size=$fileSize", source.uri.toString())

        source.close()
        assertNull(source.uri)
    }

    @Test
    fun `a read starting mid-chunk returns the bytes at that offset`() {
        serveChunks()
        val source = source()

        assertEquals((fileSize - 1500).toLong(), source.open(spec(position = 1500)))

        val buffer = ByteArray(100)
        val read = source.read(buffer, 0, 100)

        assertEquals(100, read)
        assertArrayEquals(content.copyOfRange(1500, 1600), buffer)
    }

    /**
     * A read is allowed to stop at the chunk it holds; Media3 simply calls
     * again. Filling the caller's buffer across the boundary would mean
     * holding two chunks at once, which is the thing this class exists to
     * avoid.
     */
    @Test
    fun `a read spanning a chunk boundary is served by two calls`() {
        serveChunks()
        val source = source()
        source.open(spec(position = 1000))

        val buffer = ByteArray(100)

        assertEquals(24, source.read(buffer, 0, 100))
        assertArrayEquals(content.copyOfRange(1000, 1024), buffer.copyOfRange(0, 24))

        assertEquals(100, source.read(buffer, 0, 100))
        assertArrayEquals(content.copyOfRange(1024, 1124), buffer)
    }

    @Test
    fun `the short final chunk ends at the real end of the file`() {
        serveChunks()
        val source = source()

        assertEquals(512L, source.open(spec(position = 2048)))

        val tail = drain(source)

        assertArrayEquals(content.copyOfRange(2048, fileSize), tail)
        assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(16), 0, 16))
    }

    @Test
    fun `honours an explicit length rather than reading to the end`() {
        serveChunks()
        val source = source()

        assertEquals(50L, source.open(spec(position = 10, length = 50)))
        assertArrayEquals(content.copyOfRange(10, 60), drain(source))
    }

    /**
     * The optimisation that makes this usable. Media3 opens, sniffs and closes
     * repeatedly while identifying a container, and every one of those probes
     * lands in the first chunk — refetching 4 MiB each time would make a video
     * take longer to start than downloading it whole.
     */
    @Test
    fun `reopening inside the held chunk issues no new request`() {
        serveChunks()
        val source = source()

        source.open(spec())
        source.read(ByteArray(16), 0, 16)
        source.close()

        source.open(spec(position = 500))
        val buffer = ByteArray(20)
        assertEquals(20, source.read(buffer, 0, 20))

        assertArrayEquals(content.copyOfRange(500, 520), buffer)
        assertEquals(1, server.requestCount)
    }

    /**
     * Returning -1 on a failed fetch would hand the extractor a file that
     * simply ends early: playback would stop mid-video looking like a
     * successful, shorter clip. An IOException is what Media3 turns into a
     * visible error.
     */
    @Test(expected = IOException::class)
    fun `a refused chunk throws rather than truncating the file`() {
        serveChunks(failingIndex = 1)
        val source = source()
        source.open(spec())

        drain(source)
    }
}
