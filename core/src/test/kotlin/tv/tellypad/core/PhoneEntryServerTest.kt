package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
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

    @Test
    fun `idle connections are closed to make room, so the phone still gets the page`() {
        val server = loopbackServer()
        val idle = mutableListOf<Socket>()
        try {
            server.start()
            repeat(8) { idle += connect(server) }

            assertEquals(200, (URL(server.url).openConnection() as HttpURLConnection).responseCode)
            // The server hung up on the oldest: without a limit this read times out instead.
            assertEquals(-1, idle.first().getInputStream().read())
        } finally {
            idle.forEach { it.close() }
            server.stop()
        }
    }

    @Test
    fun `an https connection is closed at once instead of left waiting`() {
        val server = PhoneEntryServer(InetAddress.getLoopbackAddress(), "Key", onSubmit = {})
        server.start()
        try {
            Socket(InetAddress.getLoopbackAddress(), server.port).use { socket ->
                socket.soTimeout = 3_000
                socket.getOutputStream().write(byteArrayOf(0x16, 3, 1, 2, 0, 1))
                val answer = try {
                    socket.getInputStream().read()
                } catch (e: java.net.SocketException) {
                    // Closed with some of the hello unread.
                    TellypadLog.failure(e, "test: the https connection was reset")
                    -1
                }
                assertEquals(-1, answer)
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun `headers that never end are refused`() {
        val server = loopbackServer()
        try {
            server.start()
            connect(server).use { raw ->
                val start = "GET /testtoken HTTP/1.1\r\n"
                val filler = "X-Filler: a\r\n".repeat(PhoneEntryServer.MAX_HEAD_BYTES)
                raw.getOutputStream().write((start + filler).take(PhoneEntryServer.MAX_HEAD_BYTES).toByteArray())
                val status = raw.getInputStream().bufferedReader().readLine()
                assertEquals("HTTP/1.1 431 Request Header Fields Too Large", status)
            }
            assertEquals(200, (URL(server.url).openConnection() as HttpURLConnection).responseCode)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `a report is shown and downloaded, and nothing is taken`() {
        val server = PhoneEntryServer(
            InetAddress.getLoopbackAddress(), "Bug report", onSubmit = { error("took $it") }, token = "testtoken", report = { "line <1>\nline 2" },
        )
        fun open(path: String) = URL("http://127.0.0.1:${server.port}$path").openConnection() as HttpURLConnection
        try {
            server.start()
            val page = open("/testtoken").inputStream.bufferedReader().readText()
            assertTrue(page, "line &lt;1&gt;\nline 2</textarea>" in page)
            assertTrue(page, "href=\"/testtoken/tellypad-bug-report.txt\"" in page)

            val download = open("/testtoken/tellypad-bug-report.txt")
            assertEquals("line <1>\nline 2", download.inputStream.bufferedReader().readText())
            assertEquals("attachment; filename=\"tellypad-bug-report.txt\"", download.getHeaderField("Content-Disposition"))

            assertEquals(404, open("/wrong/tellypad-bug-report.txt").responseCode)
            val sent = open("/testtoken").apply { requestMethod = "POST"; doOutput = true }
            sent.outputStream.use { it.write("value=x".toByteArray()) }
            assertEquals(405, sent.responseCode)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `a page for typing offers no report`() {
        val server = loopbackServer()
        try {
            server.start()
            assertEquals(404, (URL("${server.url}/tellypad-bug-report.txt").openConnection() as HttpURLConnection).responseCode)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `multi-field form serves signup links and statuses and delivers only non-blank known fields`() {
        val received = java.util.concurrent.CompletableFuture<Map<String, String>>()
        val server = PhoneEntryServer(
            bindAddress = InetAddress.getLoopbackAddress(),
            title = "Set up API keys on your phone",
            onSubmit = {},
            token = "multitoken",
            fields = {
                listOf(
                    PhoneFormField(
                        name = "tmdb",
                        label = "TMDB key",
                        description = "Search films and shows",
                        signupUrl = "https://www.themoviedb.org/settings/api",
                        status = "None",
                    ),
                    PhoneFormField(
                        name = "omdb",
                        label = "OMDb key",
                        description = "Ratings",
                        signupUrl = "javascript:alert(1)",
                        status = "Working",
                    ),
                )
            },
            onSubmitFields = { received.complete(it) },
        )
        try {
            server.start()
            val get = (URL(server.url).openConnection() as HttpURLConnection).apply { requestMethod = "GET" }
            assertEquals(200, get.responseCode)
            val html = get.inputStream.bufferedReader().readText()
            assertTrue(html.contains("Set up API keys on your phone"))
            assertTrue(html.contains("https://www.themoviedb.org/settings/api"))
            assertTrue(html.contains("Working"))
            assertFalse("Non-https signup URL must be omitted", html.contains("javascript:"))

            // All-blank submission returns 400 and does not call onSubmitFields.
            val emptyPost = (URL(server.url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
            }
            emptyPost.outputStream.use { it.write("tmdb=+++&omdb=".toByteArray(StandardCharsets.UTF_8)) }
            assertEquals(400, emptyPost.responseCode)
            assertFalse(received.isDone)

            // Submitting one known field plus a blank field and an unknown field delivers only the non-blank known field.
            val post = (URL(server.url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
            }
            val body = "tmdb=${URLEncoder.encode("  tmdb-123  ", StandardCharsets.UTF_8.name())}&omdb=&unknown=ignored"
            post.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            assertEquals(200, post.responseCode)
            assertTrue(post.inputStream.bufferedReader().readText().contains("1 key sent to your TV"))
            assertEquals(mapOf("tmdb" to "tmdb-123"), received.get(5, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            server.stop()
        }
    }

    private fun loopbackServer() = PhoneEntryServer(
        bindAddress = InetAddress.getLoopbackAddress(),
        title = "TMDB API key",
        onSubmit = {},
        token = "testtoken",
        readTimeoutMillis = 60_000,
        maxClients = 4,
    )

    private fun connect(server: PhoneEntryServer) =
        Socket(InetAddress.getLoopbackAddress(), server.port).apply { soTimeout = 5_000 }
}
