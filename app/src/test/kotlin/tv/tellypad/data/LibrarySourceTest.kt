package tv.tellypad.data

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import tv.tellypad.core.MediaServerConfig
import tv.tellypad.core.MediaServerKind
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

class LibrarySourceTest {
    @Test
    fun `does not follow redirects so the media server token is never sent elsewhere`() = runTest {
        val targetHits = AtomicInteger(0)
        val target = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                targetHits.incrementAndGet()
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }
            start()
        }
        val redirector = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.responseHeaders.add("Location", "http://127.0.0.1:${target.address.port}/stolen")
                exchange.sendResponseHeaders(302, -1)
                exchange.close()
            }
            start()
        }
        try {
            val source = HttpLibrarySource(
                MediaServerConfig(MediaServerKind.PLEX, "http://127.0.0.1:${redirector.address.port}", "secret-token"),
            )
            try {
                source.search("matrix")
                fail("Expected redirect to fail without following")
            } catch (e: IOException) {
                assertTrue(e.message.orEmpty().contains("302"))
            }
            assertEquals("Redirect target must never receive the request or token", 0, targetHits.get())
        } finally {
            redirector.stop(0)
            target.stop(0)
        }
    }

    @Test
    fun `a token with a character that can't be sent counts as refused`() = runTest {
        val source = object : HttpLibrarySource(MediaServerConfig(MediaServerKind.PLEX, "http://127.0.0.1:1", "secret…token")) {
            override fun fetch(request: tv.tellypad.core.PersonalLibrary.Request): String = error("Nothing should be sent")
        }
        try {
            source.search("matrix")
            fail("Expected the token to be refused")
        } catch (e: LibraryTokenRefusedException) {
            assertFalse(e.message.orEmpty().contains("secret"))
        }
    }

    @Test
    fun `sends token only in header and maps 401 to LibraryTokenRefusedException`() = runTest {
        var seenQuery = ""
        var seenToken = ""
        var status = 200
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                seenQuery = exchange.requestURI.rawQuery.orEmpty()
                seenToken = exchange.requestHeaders.getFirst("X-Emby-Token").orEmpty()
                val body = """{"Items":[{"Id":"1","Type":"Movie","Name":"Dune","ProductionYear":2021}]}""".toByteArray()
                if (status == 200) {
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                } else {
                    exchange.sendResponseHeaders(status, -1)
                }
                exchange.close()
            }
            start()
        }
        try {
            val source = HttpLibrarySource(
                MediaServerConfig(MediaServerKind.JELLYFIN, "http://127.0.0.1:${server.address.port}", "jf-secret"),
            )
            val items = source.search("dune")
            assertEquals(listOf("Dune"), items.map { it.name })
            assertEquals("jf-secret", seenToken)
            assertFalse(seenQuery.contains("jf-secret"))

            status = 401
            try {
                source.search("dune")
                fail("Expected LibraryTokenRefusedException")
            } catch (_: LibraryTokenRefusedException) {
                // Expected.
            }
        } finally {
            server.stop(0)
        }
    }
}
