package tv.tellypad.data

import android.net.Uri
import android.util.LruCache
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import tv.tellypad.core.ExternalRatings
import tv.tellypad.core.OmdbRatings
import tv.tellypad.core.OmdbResult
import tv.tellypad.core.TellypadLog
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Thrown when OMDb says the key's lookups for today are used up. */
class OmdbLimitReachedException : IOException("OMDb daily limit reached")

/** Looks up IMDb, Rotten Tomatoes, and Metacritic ratings by IMDb ID. */
interface RatingsSource {
    /** Returns cached ratings immediately without I/O, or null if not yet fetched / absent. */
    fun cached(imdbId: String): ExternalRatings? = null

    /** Fetches ratings for [imdbId], returning [OmdbResult.NotFound] on transient network errors. */
    suspend fun ratings(imdbId: String): OmdbResult
}

/** OMDb API client using the user's own [key], caching answers in memory by IMDb ID. */
open class OmdbSource(
    private val key: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMillis: Int = TIMEOUT_MILLIS,
    private val baseUrl: String = "https://www.omdbapi.com/",
) : RatingsSource {
    private val cache = LruCache<String, OmdbResult>(CACHE_SIZE)

    override fun cached(imdbId: String): ExternalRatings? =
        (cache.get(imdbId) as? OmdbResult.Found)?.ratings

    /** Checks whether [key] is accepted by OMDb using a fixed IMDb ID (no user query leaves the TV). */
    suspend fun verify(): KeyCheckResult {
        val address = Uri.parse(baseUrl).buildUpon()
            .appendQueryParameter("i", VERIFY_IMDB_ID)
            .appendQueryParameter("apikey", key)
            .build()
            .toString()
        return try {
            when (runInterruptible(dispatcher) { OmdbRatings.parse(fetch(address)) }) {
                is OmdbResult.Found, OmdbResult.NotFound -> KeyCheckResult.WORKING
                OmdbResult.KeyRefused -> KeyCheckResult.REFUSED
                OmdbResult.LimitReached -> KeyCheckResult.QUOTA_EXCEEDED
            }
        } catch (e: KeyRefusedException) {
            TellypadLog.failure(e, "omdb: key check refused")
            KeyCheckResult.REFUSED
        } catch (e: OmdbLimitReachedException) {
            TellypadLog.failure(e, "omdb: key check hit daily limit")
            KeyCheckResult.QUOTA_EXCEEDED
        } catch (e: SerializationException) {
            TellypadLog.warning("omdb: key check unreadable response (%s)", safe(e.javaClass.simpleName))
            KeyCheckResult.UNREACHABLE
        } catch (e: IOException) {
            TellypadLog.failure(e, "omdb: key check failed")
            KeyCheckResult.UNREACHABLE
        }
    }

    override suspend fun ratings(imdbId: String): OmdbResult {
        if (!OmdbRatings.isValidImdbId(imdbId)) return OmdbResult.NotFound
        cache.get(imdbId)?.let { return it }
        val address = Uri.parse(baseUrl).buildUpon()
            .appendQueryParameter("i", imdbId)
            .appendQueryParameter("apikey", key)
            .build()
            .toString()
        val result = try {
            runInterruptible(dispatcher) {
                val body = fetch(address)
                OmdbRatings.parse(body)
            }
        } catch (e: KeyRefusedException) {
            TellypadLog.failure(e, "omdb: API key refused")
            OmdbResult.KeyRefused
        } catch (e: OmdbLimitReachedException) {
            TellypadLog.failure(e, "omdb: daily limit reached")
            OmdbResult.LimitReached
        } catch (e: SerializationException) {
            // Its message quotes the answer, so only its type is logged.
            TellypadLog.warning("omdb: unreadable response (%s)", safe(e.javaClass.simpleName))
            return OmdbResult.NotFound
        } catch (e: IOException) {
            TellypadLog.failure(e, "omdb: lookup failed")
            return OmdbResult.NotFound
        }
        if (result is OmdbResult.Found || result is OmdbResult.NotFound) {
            cache.put(imdbId, result)
        }
        return result
    }

    protected open fun fetch(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                // OMDb answers 401 both for a wrong key and for one that's used up for today.
                val body = connection.errorStream?.use { it.readUpTo(MAX_BYTES).decodeToString() }.orEmpty()
                throw if (isLimitReached(body)) OmdbLimitReachedException() else KeyRefusedException()
            }
            if (code != HttpURLConnection.HTTP_OK) {
                // Never log the address: it contains the user's OMDb API key.
                TellypadLog.warning("omdb: answered HTTP %s", safe(code))
                throw IOException("HTTP $code")
            }
            return connection.inputStream.use { it.readUpTo(MAX_BYTES).decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    private fun isLimitReached(body: String): Boolean = try {
        OmdbRatings.parse(body) == OmdbResult.LimitReached
    } catch (e: SerializationException) {
        // Its message quotes the answer, so only its type is logged.
        TellypadLog.warning("omdb: unreadable refusal (%s)", safe(e.javaClass.simpleName))
        false
    }

    private companion object {
        const val CACHE_SIZE = 200
        const val TIMEOUT_MILLIS = 5_000
        const val MAX_BYTES = 256 * 1024
        const val VERIFY_IMDB_ID = "tt0111161"
    }
}
