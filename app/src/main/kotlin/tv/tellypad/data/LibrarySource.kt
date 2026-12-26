package tv.tellypad.data

import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import tv.tellypad.core.LibraryItem
import tv.tellypad.core.MediaServerConfig
import tv.tellypad.core.PersonalLibrary
import tv.tellypad.core.TellypadLog
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Searches the user's own Plex, Jellyfin, or Emby library. */
interface LibrarySource {
    /** @throws IOException if the server can't be reached, or [LibraryTokenRefusedException] if the token is rejected. */
    suspend fun search(query: String): List<LibraryItem>
}

class LibraryTokenRefusedException : IOException("The media server refused the token")

/** HTTP client for a configured [MediaServerConfig]. Never logs the URL, query, or token. */
open class HttpLibrarySource(
    private val config: MediaServerConfig,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : LibrarySource {
    override suspend fun search(query: String): List<LibraryItem> {
        val request = PersonalLibrary.searchRequest(config, query) ?: return emptyList()
        if (!request.headers.values.all(::isHeaderSafe)) {
            TellypadLog.warning("library: the %s token has a character that can't be sent", safe(config.kind.name))
            throw LibraryTokenRefusedException()
        }
        val body = runInterruptible(dispatcher) { fetch(request) }
        return try {
            PersonalLibrary.parse(config.kind, body)
        } catch (e: SerializationException) {
            throw IOException("${config.kind.label} answer wasn't readable: ${e.javaClass.simpleName}")
        }
    }

    protected open fun fetch(request: PersonalLibrary.Request): String {
        val connection = URL(request.url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = TIMEOUT_MILLIS
            connection.readTimeout = TIMEOUT_MILLIS
            request.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                // Never log the address or token.
                TellypadLog.warning("library: %s answered HTTP %s", safe(config.kind.name), safe(code))
                throw if (code == HttpURLConnection.HTTP_UNAUTHORIZED || code == HttpURLConnection.HTTP_FORBIDDEN) {
                    LibraryTokenRefusedException()
                } else {
                    IOException("HTTP $code")
                }
            }
            return connection.inputStream.use { it.readUpTo(MAX_BYTES).decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 3_000
        const val MAX_BYTES = 2 * 1024 * 1024
    }
}
