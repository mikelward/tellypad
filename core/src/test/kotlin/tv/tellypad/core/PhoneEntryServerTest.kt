package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class PhoneEntryServerTest {

    @Test
    fun `GET serves form and POST delivers submitted value even when onSubmit stops the server`() {
        val received = java.util.concurrent.CompletableFuture<String>()
        lateinit var server: PhoneEntryServer
        server = PhoneEntryServer(
            bindAddress = InetAddress.getLoopbackAddress(),
            title = "TMDB API key",
            secret = true,
            onSubmit = {
                received.complete(it)
                server.stop()
            },
            token = "testtoken123",
        )
        try {
            val url = server.start()
            assertTrue(server.isRunning)

            val get = (URL(url).openConnection() as HttpURLConnection).apply { requestMethod = "GET" }
            assertEquals(200, get.responseCode)
            val html = get.inputStream.bufferedReader().readText()
            assertTrue(html.contains("TMDB API key"))
            assertTrue(html.contains("type=\"password\""))

            val post = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            val body = "value=${URLEncoder.encode("  my-secret-key  ", StandardCharsets.UTF_8.name())}"
            post.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            assertEquals(200, post.responseCode)
            assertTrue(post.inputStream.bufferedReader().readText().contains("Sent to your TV"))
            assertEquals("my-secret-key", received.get(5, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            server.stop()
        }
        assertFalse(server.isRunning)
    }

    @Test
    fun `wrong token returns 404 and invalid submission returns 400`() {
        var received: String? = null
        val server = PhoneEntryServer(
            bindAddress = InetAddress.getLoopbackAddress(),
            title = "Server address",
            secret = false,
            validate = { if (it.startsWith("http://")) null else "Bad address" },
            onSubmit = { received = it },
            token = "righttoken",
        )
        try {
            server.start()

            val wrong = (URL("http://127.0.0.1:${server.port}/wrongtoken").openConnection() as HttpURLConnection)
            assertEquals(404, wrong.responseCode)

            val form = (URL(server.url).openConnection() as HttpURLConnection).inputStream.bufferedReader().readText()
            assertTrue(form.contains("""type="text" inputmode="url""""))

            val invalid = (URL(server.url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
            }
            invalid.outputStream.use { it.write("value=ftp://bad".toByteArray(StandardCharsets.UTF_8)) }
            assertEquals(400, invalid.responseCode)
            val errHtml = invalid.errorStream.bufferedReader().readText()
            assertTrue(errHtml.contains("Bad address"))
            assertEquals(null, received)

            // Malformed percent-encoding returns 400 without crashing or saving.
            val badEncoding = (URL(server.url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
            }
            badEncoding.outputStream.use { it.write("value=%ZZ".toByteArray(StandardCharsets.UTF_8)) }
            assertEquals(400, badEncoding.responseCode)
            assertEquals(null, received)

            // Truncated body (premature EOF before Content-Length) does not invoke onSubmit.
            java.net.Socket(InetAddress.getLoopbackAddress(), server.port).use { raw ->
                val out = raw.getOutputStream()
                out.write("POST /righttoken HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 40\r\n\r\nvalue=http://192".toByteArray(StandardCharsets.UTF_8))
                out.flush()
                raw.shutdownOutput()
                raw.getInputStream().readBytes()
            }
            assertEquals(null, received)
        } finally {
            server.stop()
        }
    }
}
