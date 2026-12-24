package tv.tellypad.data

import android.net.Uri
import android.util.LruCache
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.Title
import tv.tellypad.core.TitleDetails
import tv.tellypad.core.Tmdb
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Finds films and shows online. */
interface TitleSource {
    /** @throws IOException if it can't be reached, or [KeyRefusedException] if it won't take the key. */
    suspend fun search(query: String): List<Title>

    /** @throws IOException as [search] does. */
    suspend fun details(id: String): TitleDetails
}

class KeyRefusedException : IOException("The key was refused")

/** TMDB, with the user's own [key]: either the short API key or the long read access token. */
open class TmdbSource(private val key: String, private val dispatcher: CoroutineDispatcher = Dispatchers.IO) : TitleSource {
    private val known = LruCache<String, TitleDetails>(200)

    override suspend fun search(query: String): List<Title> =
        get("search/multi", mapOf("query" to query, "include_adult" to "false"), Tmdb::search)

    override suspend fun details(id: String): TitleDetails = known.get(id) ?: get(
        id,
        mapOf("append_to_response" to if (id.startsWith("movie/")) "watch/providers,release_dates" else "watch/providers,content_ratings"),
        Tmdb::details,
    ).also { known.put(id, it) }

    private suspend fun <T> get(path: String, parameters: Map<String, String>, read: (String) -> T): T {
        val isToken = key.length > SHORT_KEY_LENGTH
        val address = Uri.parse("https://api.themoviedb.org/3/").buildUpon().appendEncodedPath(path).apply {
            parameters.forEach { (name, value) -> appendQueryParameter(name, value) }
            if (!isToken) appendQueryParameter("api_key", key)
        }.build().toString()
        // Interrupted when the user types on, so an answer nobody wants isn't waited for.
        val answer = runInterruptible(dispatcher) { fetch(address, if (isToken) "Bearer $key" else null) }
        return try {
            read(answer)
        } catch (e: SerializationException) {
            // Its message quotes the answer, so neither it nor the answer goes any further.
            throw IOException("TMDB's answer wasn't readable: ${e.javaClass.simpleName}")
        }
    }

    protected open fun fetch(address: String, authorization: String?): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MILLIS
            connection.readTimeout = TIMEOUT_MILLIS
            connection.setRequestProperty("Accept", "application/json")
            if (authorization != null) connection.setRequestProperty("Authorization", authorization)
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                // Never the address: it has the key and the search in it.
                TellypadLog.warning("titles: TMDB answered HTTP %s", safe(code))
                throw if (code == HttpURLConnection.HTTP_UNAUTHORIZED) KeyRefusedException() else IOException("HTTP $code")
            }
            return connection.inputStream.use { it.readUpTo(MAX_BYTES).decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val SHORT_KEY_LENGTH = 32
        const val TIMEOUT_MILLIS = 5_000
        const val MAX_BYTES = 4 * 1024 * 1024
    }
}
