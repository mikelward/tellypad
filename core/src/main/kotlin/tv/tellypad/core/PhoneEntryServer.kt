package tv.tellypad.core

import com.mikelward.androidlog.safe
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/** One field on a multi-field phone setup page (such as setting up all API keys at once). */
data class PhoneFormField(
    val name: String,
    val label: String,
    val description: String,
    val signupUrl: String? = null,
    val signupLabel: String = "Get a free key",
    val status: String? = null,
    val secret: Boolean = true,
)

/**
 * Tiny local HTTP server that runs only while a long-text entry screen (such as TMDB API key) is
 * open on the TV. Serves one mobile-friendly form under a random one-time path token (`/<token>`)
 * and accepts one POST at the same path; every other request gets 404. Never logs submitted values.
 * At most [maxClients] connections are open at once: a new one closes the oldest, so idle ones can't
 * keep the phone out.
 *
 * With a [report], the page shows that text to copy or download instead, and takes nothing.
 * With [fields], the page shows a multi-field setup form (for entering multiple API keys at once).
 */
class PhoneEntryServer(
    private val bindAddress: InetAddress,
    private val title: String,
    private val secret: Boolean = true,
    private val validate: (String) -> String? = { null },
    private val onSubmit: (String) -> Unit,
    private val onStopped: () -> Unit = {},
    val token: String = newToken(),
    private val maxBodyBytes: Int = MAX_BODY_BYTES,
    private val readTimeoutMillis: Int = READ_TIMEOUT_MILLIS,
    private val maxClients: Int = MAX_CLIENTS,
    private val report: (() -> String)? = null,
    private val downloadFilename: String? = null,
    private val exportContent: (() -> String)? = null,
    private val multiline: Boolean = false,
    private val fields: (() -> List<PhoneFormField>)? = null,
    private val onSubmitFields: ((Map<String, String>) -> Unit)? = null,
) {
    private val stopped = AtomicBoolean(false)
    /** Open connections, oldest first. */
    private val activeClients = ConcurrentLinkedDeque<Socket>()
    private val slots = Semaphore(maxClients)
    private val loggedFull = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    private val executor = Executors.newCachedThreadPool { task ->
        Thread(task, "tellypad-phone-entry").apply { isDaemon = true }
    }

    val port: Int get() = serverSocket?.localPort ?: -1
    val url: String get() = "http://${bindAddress.hostAddress}:$port/$token"
    val isRunning: Boolean get() = serverSocket != null && !stopped.get()

    fun start(): String {
        val socket = ServerSocket(0, BACKLOG, bindAddress)
        serverSocket = socket
        TellypadLog.event("phone: entry page listening on port %s", safe(socket.localPort))
        executor.execute { acceptLoop(socket) }
        return url
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        try {
            serverSocket?.close()
        } catch (e: IOException) {
            TellypadLog.failure(e, "phone: closing entry server socket failed")
        }
        activeClients.forEach(::closeClient)
        activeClients.clear()
        executor.shutdownNow()
        TellypadLog.event("phone: entry page stopped")
        onStopped()
    }

    private fun acceptLoop(socket: ServerSocket) {
        try {
            while (!stopped.get() && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    if (stopped.get()) {
                        // Expected: stop() closes the server socket to unblock accept().
                        TellypadLog.event("phone: accept ended during shutdown")
                    } else {
                        TellypadLog.failure(e, "phone: accept failed")
                    }
                    break
                }
                if (!waitForSlot()) {
                    closeClient(client)
                    break
                }
                activeClients += client
                try {
                    executor.execute {
                        try {
                            handleClient(client)
                        } finally {
                            activeClients -= client
                            closeClient(client)
                            slots.release()
                        }
                    }
                } catch (e: java.util.concurrent.RejectedExecutionException) {
                    activeClients -= client
                    if (stopped.get()) {
                        // Expected: stop() shuts down the executor while acceptLoop is exiting.
                        TellypadLog.event("phone: client dispatch rejected during shutdown")
                    } else {
                        TellypadLog.failure(e, "phone: client dispatch rejected")
                    }
                    closeClient(client)
                    slots.release()
                    break
                }
            }
        } finally {
            if (!stopped.get()) stop()
        }
    }

    /** Waits for room for one more connection, closing the oldest if there is none. False when stopped. */
    private fun waitForSlot(): Boolean {
        if (slots.tryAcquire()) return true
        if (loggedFull.compareAndSet(false, true)) {
            TellypadLog.event("phone: more than %s connections, closing the oldest", safe(maxClients))
        }
        activeClients.poll()?.let(::closeClient)
        return try {
            slots.acquire()
            true
        } catch (e: InterruptedException) {
            TellypadLog.failure(e, "phone: stopped while waiting for a free connection")
            false
        }
    }

    private fun closeClient(client: Socket) {
        try {
            client.close()
        } catch (e: IOException) {
            TellypadLog.failure(e, "phone: closing client socket failed")
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = readTimeoutMillis
            val input = BufferedInputStream(socket.getInputStream())
            // A browser trying https first: closing at once lets it try http, or say so.
            input.mark(1)
            if (input.read() == TLS_HANDSHAKE) {
                TellypadLog.event("phone: closed an https connection")
                return
            }
            input.reset()
            val head = readHead(input)
            if (head == null) {
                writeResponse(socket, 431, "Request Header Fields Too Large", "text/plain; charset=utf-8", "Too large")
                return
            }
            if (head.isEmpty()) return
            val requestLine = head.first()
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                writeResponse(socket, 400, "Bad Request", "text/plain; charset=utf-8", "Bad request")
                return
            }
            val method = parts[0]
            val path = parts[1].substringBefore('?')
            val headers = mutableMapOf<String, String>()
            for (line in head.drop(1)) {
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
            }

            if (report != null && method == "GET" && matchesPath(path, "/$token/${BugReport.FILENAME}")) {
                writeResponse(
                    socket, 200, "OK", "text/plain; charset=utf-8", report.invoke(),
                    extraHeaders = listOf("""Content-Disposition: attachment; filename="${BugReport.FILENAME}""""),
                )
                TellypadLog.event("phone: report downloaded")
                return
            }
            val isDownload = exportContent != null && matchesPath(path, "/$token/download")
            if (!isDownload && !matchesPath(path, "/$token")) {
                writeResponse(socket, 404, "Not Found", "text/plain; charset=utf-8", "Not found")
                return
            }

            if (report != null) {
                if (method == "GET") {
                    writeResponse(socket, 200, "OK", "text/html; charset=utf-8", renderReport(report.invoke()))
                    TellypadLog.event("phone: report shown")
                } else {
                    writeResponse(socket, 405, "Method Not Allowed", "text/plain; charset=utf-8", "Method not allowed")
                }
                return
            }

            if (isDownload) {
                if (method != "GET") {
                    writeResponse(socket, 405, "Method Not Allowed", "text/plain; charset=utf-8", "Method not allowed")
                    return
                }
                val filename = downloadFilename ?: SettingsBundle.DEFAULT_FILENAME
                writeResponse(
                    socket,
                    200,
                    "OK",
                    "application/json; charset=utf-8",
                    exportContent.invoke(),
                    extraHeaders = listOf("""Content-Disposition: attachment; filename="$filename""""),
                )
                return
            }

            val multiFields = fields
            when (method) {
                "GET" -> {
                    val html = if (multiFields != null) renderMultiForm(multiFields.invoke(), error = null) else renderForm(error = null)
                    writeResponse(socket, 200, "OK", "text/html; charset=utf-8", html)
                }
                "POST" -> {
                    val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                    if (contentLength < 0 || contentLength > maxBodyBytes) {
                        writeResponse(socket, 413, "Payload Too Large", "text/plain; charset=utf-8", "Too large")
                        return
                    }
                    val rawBody = readExact(input, contentLength)
                    if (rawBody == null) {
                        writeResponse(socket, 400, "Bad Request", "text/plain; charset=utf-8", "Incomplete request")
                        return
                    }
                    val body = rawBody.toString(StandardCharsets.UTF_8)
                    if (multiFields != null) {
                        val submitted = parseFormFields(body)
                        if (submitted == null) {
                            writeResponse(socket, 400, "Bad Request", "text/html; charset=utf-8", renderMultiForm(multiFields.invoke(), error = "Invalid form data."))
                            return
                        }
                        val allowed = multiFields.invoke().mapTo(HashSet()) { it.name }
                        val cleaned = submitted
                            .filterKeys { it in allowed }
                            .mapValues { (_, v) -> v.trim() }
                            .filterValues { it.isNotEmpty() }
                        if (cleaned.isEmpty()) {
                            writeResponse(socket, 400, "Bad Request", "text/html; charset=utf-8", renderMultiForm(multiFields.invoke(), error = "Paste at least one key to send to your TV."))
                            return
                        }
                        writeResponse(socket, 200, "OK", "text/html; charset=utf-8", renderMultiDone(cleaned.size))
                        onSubmitFields?.invoke(cleaned)
                        return
                    }
                    val value = parseFormValue(body)?.trim()
                    if (value == null) {
                        writeResponse(socket, 400, "Bad Request", "text/html; charset=utf-8", renderForm(error = "Invalid form data."))
                        return
                    }
                    if (value.isEmpty()) {
                        writeResponse(socket, 400, "Bad Request", "text/html; charset=utf-8", renderForm(error = "Enter a value first."))
                        return
                    }
                    val problem = validate(value)
                    if (problem != null) {
                        writeResponse(socket, 400, "Bad Request", "text/html; charset=utf-8", renderForm(error = problem))
                        return
                    }
                    writeResponse(socket, 200, "OK", "text/html; charset=utf-8", renderDone())
                    onSubmit(value)
                }
                else -> writeResponse(socket, 405, "Method Not Allowed", "text/plain; charset=utf-8", "Method not allowed")
            }
        } catch (e: IOException) {
            if (stopped.get()) {
                // Expected: stop() closes active client sockets during shutdown.
                TellypadLog.event("phone: request ended during shutdown")
            } else {
                TellypadLog.failure(e, "phone: request failed")
            }
        }
    }

    private fun matchesPath(path: String, expectedPath: String): Boolean {
        val expected = expectedPath.toByteArray(StandardCharsets.UTF_8)
        val actual = path.toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.isEqual(expected, actual)
    }

    private fun renderForm(error: String?): String {
        val escapedTitle = escapeHtml(title)
        val errorHtml = error?.let { "<p class=\"err\">${escapeHtml(it)}</p>" }.orEmpty()
        val exportHtml = if (exportContent != null) {
            val filename = escapeHtml(downloadFilename ?: SettingsBundle.DEFAULT_FILENAME)
            """<section class="card">
<h2>Export from this TV</h2>
<p>Save this TV's keys, services and layout so you can load them on another TV.</p>
<a class="btn secondary" href="/$token/download">Download $filename</a>
</section>
<h2>Import to this TV</h2>"""
        } else {
            ""
        }
        val fieldHtml = if (multiline) {
            """<input type="file" id="file" accept=".json,application/json">
<textarea name="value" id="val" rows="8" placeholder="Paste settings JSON or choose a file above" autocomplete="off" autocapitalize="none" spellcheck="false" required></textarea>
<script>document.getElementById('file').addEventListener('change',function(e){var f=e.target.files[0];if(!f)return;var r=new FileReader();r.onload=function(){document.getElementById('val').value=r.result;};r.readAsText(f);});</script>"""
        } else {
            val inputAttrs = if (secret) """type="password"""" else """type="text" inputmode="url""""
            """<input name="value" $inputAttrs autocomplete="off" autocapitalize="none" spellcheck="false" autofocus required>"""
        }
        val intro = if (exportContent != null) {
            "Choose a saved settings file or paste JSON below to send to Tellypad on this TV."
        } else {
            "Paste or type it here to send directly to Tellypad on your TV."
        }
        return """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Tellypad</title>
<style>
body{font-family:system-ui,-apple-system,sans-serif;background:#10141c;color:#f3f6fb;margin:0;padding:24px;display:flex;justify-content:center}
main{width:100%;max-width:440px}
h1{font-size:1.35rem;margin:0 0 8px}
h2{font-size:1.05rem;margin:20px 0 6px}
p{color:#b6c0d2;margin:0 0 14px;line-height:1.4}
.card{background:#161c28;border:1px solid #2b3648;border-radius:12px;padding:16px;margin-bottom:16px}
input,textarea{width:100%;box-sizing:border-box;padding:14px;font-size:1rem;border-radius:10px;border:1px solid #354156;background:#1b2230;color:#fff;margin-bottom:14px;font-family:inherit}
textarea{font-family:ui-monospace,monospace;font-size:0.85rem}
button,.btn{display:block;width:100%;box-sizing:border-box;text-align:center;text-decoration:none;padding:14px;font-size:1rem;font-weight:600;border:0;border-radius:10px;background:#4fa3ff;color:#08121f;cursor:pointer}
.btn.secondary{background:#253145;color:#f3f6fb}
.err{color:#ff8a80}
</style>
</head>
<body>
<main>
<h1>$escapedTitle</h1>
$exportHtml
<p>$intro</p>
$errorHtml
<form method="post" action="/$token">
$fieldHtml
<button type="submit">Send to TV</button>
</form>
</main>
</body>
</html>"""
    }

    /** Copies with `execCommand`, since browsers keep the newer clipboard API for https pages. */
    private fun renderReport(text: String): String = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Tellypad</title>
<style>
body{font-family:system-ui,-apple-system,sans-serif;background:#10141c;color:#f3f6fb;margin:0;padding:24px;display:flex;justify-content:center}
main{width:100%;max-width:640px}
h1{font-size:1.35rem;margin:0 0 8px}
p{color:#b6c0d2;margin:0 0 16px;line-height:1.4}
button,a{display:block;width:100%;box-sizing:border-box;padding:14px;font-size:1rem;font-weight:600;text-align:center;text-decoration:none;border:0;border-radius:10px;background:#4fa3ff;color:#08121f;margin-bottom:14px}
a{background:#253145;color:#f3f6fb}
textarea{width:100%;box-sizing:border-box;height:60vh;padding:14px;font-family:ui-monospace,monospace;font-size:.75rem;border-radius:10px;border:1px solid #354156;background:#1b2230;color:#f3f6fb}
</style>
</head>
<body>
<main>
<h1>${escapeHtml(title)}</h1>
<p>It can name apps on your TV, so read it before you share it.</p>
<button type="button" id="copy">Copy</button>
<a href="/$token/${BugReport.FILENAME}" download>Download</a>
<textarea id="report" readonly>
${escapeHtml(text)}</textarea>
<script>
document.getElementById('copy').addEventListener('click', function () {
  var report = document.getElementById('report');
  report.focus();
  report.setSelectionRange(0, report.value.length);
  this.textContent = document.execCommand('copy') ? 'Copied' : 'Press and hold the text to copy it';
});
</script>
</main>
</body>
</html>"""

    private fun renderMultiForm(items: List<PhoneFormField>, error: String?): String {
        val escapedTitle = escapeHtml(title)
        val errorHtml = error?.let { "<p class=\"err\">${escapeHtml(it)}</p>" }.orEmpty()
        val cards = items.joinToString("\n") { field ->
            val name = escapeHtml(field.name)
            val label = escapeHtml(field.label)
            val desc = escapeHtml(field.description)
            val statusBadge = field.status?.takeIf { it.isNotBlank() }?.let {
                """<span class="status">${escapeHtml(it)}</span>"""
            }.orEmpty()
            val signupLink = field.signupUrl?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) }?.let { url ->
                """<a class="link" href="${escapeHtml(url)}" target="_blank" rel="noopener noreferrer">${escapeHtml(field.signupLabel)} &rarr;</a>"""
            }.orEmpty()
            val inputType = if (field.secret) "password" else "text"
            """<section class="card">
<div class="row"><h2>$label</h2>$statusBadge</div>
<p>$desc</p>
$signupLink
<input name="$name" type="$inputType" placeholder="Paste key (leave blank to keep current)" autocomplete="off" autocapitalize="none" spellcheck="false">
</section>"""
        }
        return """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Tellypad</title>
<style>
body{font-family:system-ui,-apple-system,sans-serif;background:#10141c;color:#f3f6fb;margin:0;padding:24px;display:flex;justify-content:center}
main{width:100%;max-width:480px}
h1{font-size:1.35rem;margin:0 0 8px}
h2{font-size:1.05rem;margin:0}
p{color:#b6c0d2;margin:6px 0 12px;line-height:1.4;font-size:.95rem}
.card{background:#161c28;border:1px solid #2b3648;border-radius:12px;padding:16px;margin-bottom:14px}
.row{display:flex;justify-content:space-between;align-items:center;gap:8px}
.status{font-size:.82rem;font-weight:600;color:#4fa3ff;background:#1f2c40;padding:3px 9px;border-radius:999px}
.link{display:inline-block;color:#4fa3ff;text-decoration:none;font-size:.9rem;font-weight:600;margin-bottom:10px}
input{width:100%;box-sizing:border-box;padding:12px;font-size:1rem;border-radius:10px;border:1px solid #354156;background:#1b2230;color:#fff;font-family:inherit}
button{display:block;width:100%;box-sizing:border-box;padding:14px;font-size:1rem;font-weight:600;border:0;border-radius:10px;background:#4fa3ff;color:#08121f;cursor:pointer;margin-top:6px}
.err{color:#ff8a80}
</style>
</head>
<body>
<main>
<h1>$escapedTitle</h1>
<p>Paste any keys you want to add or update. Blank fields keep their current key.</p>
$errorHtml
<form method="post" action="/$token">
$cards
<button type="submit">Send keys to TV</button>
</form>
</main>
</body>
</html>"""
    }

    private fun renderMultiDone(count: Int): String {
        val label = if (count == 1) "1 key sent to your TV" else "$count keys sent to your TV"
        return """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Tellypad</title>
<style>
body{font-family:system-ui,-apple-system,sans-serif;background:#10141c;color:#f3f6fb;margin:0;padding:24px;display:flex;justify-content:center}
main{width:100%;max-width:440px}
h1{font-size:1.35rem;margin:0 0 8px}
p{color:#b6c0d2;margin:0 0 16px;line-height:1.4}
a{display:block;width:100%;box-sizing:border-box;text-align:center;text-decoration:none;padding:14px;font-size:1rem;font-weight:600;border-radius:10px;background:#253145;color:#f3f6fb}
</style>
</head>
<body>
<main>
<h1>$label</h1>
<p>Tellypad is checking them on your TV now. You can close this tab or add more keys.</p>
<a href="/$token">Add or change another key</a>
</main>
</body>
</html>"""
    }

    private fun renderDone(): String = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Tellypad</title>
<style>
body{font-family:system-ui,-apple-system,sans-serif;background:#10141c;color:#f3f6fb;margin:0;padding:24px;display:flex;justify-content:center}
main{width:100%;max-width:440px}
h1{font-size:1.35rem;margin:0 0 8px}
p{color:#b6c0d2;margin:0;line-height:1.4}
</style>
</head>
<body>
<main>
<h1>Sent to your TV</h1>
<p>You can close this tab.</p>
</main>
</body>
</html>"""

    private fun writeResponse(socket: Socket, status: Int, reason: String, contentType: String, body: String, extraHeaders: List<String> = emptyList()) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            for (line in extraHeaders) append(line).append("\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        val out = socket.getOutputStream()
        out.write(header)
        out.write(bytes)
        out.flush()
    }

    companion object {
        private const val BACKLOG = 8
        private const val MAX_BODY_BYTES = 16 * 1024
        private const val READ_TIMEOUT_MILLIS = 10_000
        private const val MAX_CLIENTS = 16
        /** The first byte of every https connection. */
        private const val TLS_HANDSHAKE = 0x16
        internal const val MAX_HEAD_BYTES = 16 * 1024

        fun newToken(): String {
            val bytes = ByteArray(12)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        internal fun parseFormValue(body: String): String? = try {
            var found = ""
            for (pair in body.split('&')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val key = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                if (key == "value") {
                    found = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                    break
                }
            }
            found
        } catch (e: IllegalArgumentException) {
            TellypadLog.failure(e, "phone: invalid form encoding")
            null
        }

        internal fun parseFormFields(body: String): Map<String, String>? = try {
            val out = LinkedHashMap<String, String>()
            for (pair in body.split('&')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val key = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                val value = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                out[key] = value
            }
            out
        } catch (e: IllegalArgumentException) {
            TellypadLog.failure(e, "phone: invalid multi-field form encoding")
            null
        }

        private fun escapeHtml(text: String): String = buildString(text.length) {
            for (ch in text) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(ch)
                }
            }
        }

        /** The request line and headers, or null when they don't end within [MAX_HEAD_BYTES]. */
        private fun readHead(input: InputStream): List<String>? {
            val lines = mutableListOf<String>()
            val line = ByteArrayOutputStream()
            repeat(MAX_HEAD_BYTES) {
                val b = input.read()
                if (b < 0 || b == '\n'.code) {
                    if (line.size() > 0) lines += line.toString(StandardCharsets.UTF_8.name())
                    if (b < 0 || line.size() == 0) return lines
                    line.reset()
                } else if (b != '\r'.code) {
                    line.write(b)
                }
            }
            return null
        }

        private fun readExact(input: InputStream, length: Int): ByteArray? {
            val data = ByteArray(length)
            var offset = 0
            while (offset < length) {
                val n = input.read(data, offset, length - offset)
                if (n < 0) return null
                offset += n
            }
            return data
        }
    }
}
