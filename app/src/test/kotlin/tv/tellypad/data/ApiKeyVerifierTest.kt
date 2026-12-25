package tv.tellypad.data

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class ApiKeyVerifierTest {
    @Test
    fun `TmdbSource verify checks configuration endpoint and classifies outcomes`() = runTest {
        val lastQuery = AtomicReference<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ok/configuration") { exchange ->
            lastQuery.set(exchange.requestURI.rawQuery)
            val body = """{"images":{}}""".encodeToByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/bad/configuration") { exchange ->
            exchange.sendResponseHeaders(401, -1)
            exchange.close()
        }
        server.createContext("/down/configuration") { exchange ->
            exchange.sendResponseHeaders(503, -1)
            exchange.close()
        }
        server.createContext("/redirect/configuration") { exchange ->
            exchange.responseHeaders.add("Location", "http://127.0.0.1:${server.address.port}/ok/configuration")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            assertEquals(KeyCheckResult.WORKING, TmdbSource("short-key", baseUrl = "$base/ok/").verify())
            assertTrue(lastQuery.get().orEmpty().contains("api_key=short-key"))
            assertEquals(KeyCheckResult.REFUSED, TmdbSource("short-key", baseUrl = "$base/bad/").verify())
            assertEquals(KeyCheckResult.UNREACHABLE, TmdbSource("short-key", baseUrl = "$base/down/").verify())
            assertEquals(KeyCheckResult.UNREACHABLE, TmdbSource("short-key", baseUrl = "$base/redirect/").verify())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `OmdbSource verify classifies working, refused, limit reached, and unreachable`() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ok") { exchange ->
            val body = """{"Response":"True","imdbRating":"9.3","Ratings":[]}""".encodeToByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/refused") { exchange ->
            val body = """{"Response":"False","Error":"Invalid API key!"}""".encodeToByteArray()
            exchange.sendResponseHeaders(401, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/limit") { exchange ->
            val body = """{"Response":"False","Error":"Request limit reached!"}""".encodeToByteArray()
            exchange.sendResponseHeaders(401, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/down") { exchange ->
            exchange.sendResponseHeaders(500, -1)
            exchange.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            assertEquals(KeyCheckResult.WORKING, OmdbSource("k", baseUrl = "$base/ok").verify())
            assertEquals(KeyCheckResult.REFUSED, OmdbSource("k", baseUrl = "$base/refused").verify())
            assertEquals(KeyCheckResult.QUOTA_EXCEEDED, OmdbSource("k", baseUrl = "$base/limit").verify())
            assertEquals(KeyCheckResult.UNREACHABLE, OmdbSource("k", baseUrl = "$base/down").verify())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `HttpYouTubeSource verify uses i18nRegions and classifies outcomes`() = runTest {
        val lastQuery = AtomicReference<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ok") { exchange ->
            lastQuery.set(exchange.requestURI.rawQuery)
            val body = """{"items":[]}""".encodeToByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/bad") { exchange ->
            val body = """{"error":{"code":400,"errors":[{"reason":"badRequest"}],"details":[{"reason":"API_KEY_INVALID"}]}}""".encodeToByteArray()
            exchange.sendResponseHeaders(400, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/quota") { exchange ->
            val body = """{"error":{"code":403,"errors":[{"reason":"quotaExceeded"}]}}""".encodeToByteArray()
            exchange.sendResponseHeaders(403, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/down") { exchange ->
            exchange.sendResponseHeaders(502, -1)
            exchange.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            assertEquals(KeyCheckResult.WORKING, HttpYouTubeSource("yt-k", verifyUrl = "$base/ok").verify())
            assertTrue(lastQuery.get().orEmpty().contains("part=snippet"))
            assertTrue(lastQuery.get().orEmpty().contains("key=yt-k"))
            assertEquals(KeyCheckResult.REFUSED, HttpYouTubeSource("yt-k", verifyUrl = "$base/bad").verify())
            assertEquals(KeyCheckResult.QUOTA_EXCEEDED, HttpYouTubeSource("yt-k", verifyUrl = "$base/quota").verify())
            assertEquals(KeyCheckResult.UNREACHABLE, HttpYouTubeSource("yt-k", verifyUrl = "$base/down").verify())
        } finally {
            server.stop(0)
        }
    }
}
