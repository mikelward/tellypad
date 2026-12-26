package tv.tellypad.data

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class YouTubeSourceTest {
    @Test
    fun `search parses videos and caches repeated queries`() = runTest {
        val calls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/search") { exchange ->
            calls.incrementAndGet()
            val body = """{"items":[{"id":{"videoId":"vid123"},"snippet":{"title":"Maker Video","channelTitle":"Maker Lab"}}]}"""
                .encodeToByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val source = HttpYouTubeSource("test-key", baseUrl = "http://127.0.0.1:${server.address.port}/search")
            val first = source.search("maker")
            val second = source.search("MAKER")
            assertEquals(1, calls.get())
            assertEquals(1, first.size)
            assertEquals("vid123", first.single().id)
            assertEquals(first, second)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `search enriches videos with batched view and like counts from videos endpoint`() = runTest {
        val statsCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/search") { exchange ->
            val body = ("""{"items":[""" +
                """{"id":{"videoId":"vid1"},"snippet":{"title":"First","channelTitle":"Ch"}},""" +
                """{"id":{"videoId":"vid2"},"snippet":{"title":"Second","channelTitle":"Ch"}}]}""").encodeToByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/videos") { exchange ->
            statsCalls.incrementAndGet()
            val query = exchange.requestURI.rawQuery.orEmpty()
            assertTrue(query.contains("part=statistics"))
            assertTrue(query.contains("id=vid1%2Cvid2") || query.contains("id=vid1,vid2"))
            val body = ("""{"items":[""" +
                """{"id":"vid1","statistics":{"viewCount":"12000","likeCount":"340"}},""" +
                """{"id":"vid2","statistics":{"viewCount":"85"}}]}""").encodeToByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val source = HttpYouTubeSource("test-key", baseUrl = "http://127.0.0.1:${server.address.port}/search")
            val videos = source.search("first")
            assertEquals(1, statsCalls.get())
            assertEquals(12_000L, videos[0].viewCount)
            assertEquals(340L, videos[0].likeCount)
            assertEquals(85L, videos[1].viewCount)
            assertEquals(null, videos[1].likeCount)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `asks again for view counts that couldn't be fetched, without searching again`() = runTest {
        val searches = AtomicInteger(0)
        val statsCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/search") { exchange ->
            searches.incrementAndGet()
            val body = """{"items":[{"id":{"videoId":"vid1"},"snippet":{"title":"First","channelTitle":"Ch"}}]}""".encodeToByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/videos") { exchange ->
            if (statsCalls.incrementAndGet() == 1) {
                exchange.sendResponseHeaders(503, -1)
                exchange.close()
            } else {
                val body = """{"items":[{"id":"vid1","statistics":{"viewCount":"12000"}}]}""".encodeToByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }
        server.start()
        try {
            val source = HttpYouTubeSource("test-key", baseUrl = "http://127.0.0.1:${server.address.port}/search")
            assertEquals(null, source.search("first").single().viewCount)
            assertEquals(12_000L, source.search("first").single().viewCount)
            assertEquals(12_000L, source.search("first").single().viewCount)
            assertEquals(1, searches.get())
            assertEquals(2, statsCalls.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `search does not follow redirects so the API key is never leaked`() = runTest {
        val redirectTargetCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/search") { exchange ->
            exchange.responseHeaders.add("Location", "http://127.0.0.1:${server.address.port}/other")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/other") { exchange ->
            redirectTargetCalls.incrementAndGet()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()
        try {
            val source = HttpYouTubeSource("secret-key", baseUrl = "http://127.0.0.1:${server.address.port}/search")
            try {
                source.search("cats")
                fail("Expected IOException on 302 redirect")
            } catch (_: IOException) {
                // Expected.
            }
            assertEquals(0, redirectTargetCalls.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `search distinguishes quota exceeded and refused API key`() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/quota") { exchange ->
            val body = """{"error":{"code":403,"errors":[{"reason":"quotaExceeded"}]}}""".encodeToByteArray()
            exchange.sendResponseHeaders(403, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/badkey") { exchange ->
            // What YouTube really answers for a made-up key.
            val body = ("""{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.",""" +
                """"errors":[{"message":"API key not valid.","domain":"global","reason":"badRequest"}],"status":"INVALID_ARGUMENT",""" +
                """"details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID","domain":"googleapis.com"}]}}""").encodeToByteArray()
            exchange.sendResponseHeaders(400, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val quotaSource = HttpYouTubeSource("k", baseUrl = "http://127.0.0.1:${server.address.port}/quota")
            var quotaThrown = false
            try {
                quotaSource.search("test")
            } catch (_: YouTubeQuotaExceededException) {
                quotaThrown = true
            }
            assertTrue(quotaThrown)

            val badKeySource = HttpYouTubeSource("k", baseUrl = "http://127.0.0.1:${server.address.port}/badkey")
            var keyRefused = false
            try {
                badKeySource.search("test")
            } catch (_: KeyRefusedException) {
                keyRefused = true
            }
            assertTrue(keyRefused)
        } finally {
            server.stop(0)
        }
    }
}
