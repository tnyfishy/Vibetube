package vibe.tube.youtube

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import vibe.tube.youtube.player.StreamAvailabilityProbe
import java.util.concurrent.TimeUnit

class StreamAvailabilityProbeTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.close() }

    @Test fun sendsThePlayerPostRangeAndAcceptsPartialContent() = runBlocking {
        server.enqueue(MockResponse.Builder().code(206).body("ok").build())
        val probe = StreamAvailabilityProbe({ http })

        assertTrue(probe.isServed(server.url("/videoplayback?rn=99&range=10-20&c=MWEB").toString(), "test-agent", 3))

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("3", request.url.queryParameter("rn"))
        assertEquals(listOf("0-1"), request.url.queryParameterValues("range"))
        assertEquals("test-agent", request.headers["User-Agent"])
        assertEquals("https://www.youtube.com", request.headers["Origin"])
        assertEquals("https://www.youtube.com/", request.headers["Referer"])
        assertEquals("identity", request.headers["Accept-Encoding"])
        assertEquals("cross-site", request.headers["Sec-Fetch-Site"])
        assertArrayEquals(byteArrayOf(0x78, 0), request.body!!.toByteArray())
    }

    @Test fun refusedUrlDoesNotCountAsPlayable() = runBlocking {
        server.enqueue(MockResponse.Builder().code(403).build())
        assertFalse(StreamAvailabilityProbe({ http }).isServed(server.url("/videoplayback").toString(), "ua"))
    }

    @Test fun slowHostIsBoundedByItsOwnCallTimeout() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).headersDelay(800, TimeUnit.MILLISECONDS).build())
        val started = System.nanoTime()
        assertFalse(StreamAvailabilityProbe({ http }, timeoutMs = 100).isServed(server.url("/videoplayback").toString(), "ua"))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 700)
    }

    @Test fun parentCancellationDoesNotWaitForHttpHeaders() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).headersDelay(800, TimeUnit.MILLISECONDS).build())
        val started = System.nanoTime()
        val result = withTimeoutOrNull(100) {
            StreamAvailabilityProbe({ http }, timeoutMs = 5_000).isServed(server.url("/videoplayback").toString(), "ua")
        }
        assertNull(result)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 700)
    }

    @Test fun nativeStreamsDoNotCarryBrowserHeaders() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("ok").build())
        assertTrue(StreamAvailabilityProbe({ http }).isServed(server.url("/videoplayback?c=VISIONOS").toString(), "native-agent"))
        val request = server.takeRequest()
        assertNull(request.headers["Origin"])
        assertNull(request.headers["Referer"])
        assertNull(request.headers["Sec-Fetch-Mode"])
    }
}
