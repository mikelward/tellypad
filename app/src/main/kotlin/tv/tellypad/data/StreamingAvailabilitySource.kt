package tv.tellypad.data

import android.net.Uri
import android.util.LruCache
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import tv.tellypad.core.StreamingAvailability
import tv.tellypad.core.StreamingLink
import tv.tellypad.core.TellypadLog
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Looks up direct streaming links by TMDB ID using an optional Streaming Availability API key. */
interface StreamingLinksSource {
    suspend fun links(tmdbId: String): List<StreamingLink> = emptyList()
    suspend fun deepLink(tmdbId: String, packageName: String, country: String? = null): String?
    suspend fun deepLinks(tmdbId: String, packageNames: Set<String>, country: String? = null): Map<String, String> =
        packageNames.mapNotNull { pkg -> deepLink(tmdbId, pkg, country)?.let { pkg to it } }.toMap()
}

/**
 * Streaming Availability API v4 client (`api.movieofthenight.com/v4`) using the user's own
 * `X-API-Key`, caching parsed links in memory by TMDB ID so each title uses at most one request.
 */
open class StreamingAvailabilitySource(
    private val key: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMillis: Int = TIMEOUT_MILLIS,
    private val baseUrl: String = "https://api.movieofthenight.com/v4/",
) : StreamingLinksSource {
    private val cache = LruCache<String, List<StreamingLink>>(CACHE_SIZE)

    /** Checks whether [key] is accepted via `GET genres` without sending any user query. */
    suspend fun verify(): KeyCheckResult {
        if (!isHeaderSafe(key)) return KeyCheckResult.REFUSED
        val address = Uri.parse(baseUrl).buildUpon().appendPath("genres").build().toString()
        return try {
            runInterruptible(dispatcher) { fetch(address) }
            KeyCheckResult.WORKING
        } catch (e: KeyRefusedException) {
            TellypadLog.failure(e, "streaming_availability: key check refused")
            KeyCheckResult.REFUSED
        } catch (e: QuotaExceededException) {
            TellypadLog.failure(e, "streaming_availability: key check hit quota")
            KeyCheckResult.QUOTA_EXCEEDED
        } catch (e: IOException) {
            TellypadLog.failure(e, "streaming_availability: key check failed")
            KeyCheckResult.UNREACHABLE
        }
    }

    override suspend fun links(tmdbId: String): List<StreamingLink> = linksFor(tmdbId).orEmpty()

    override suspend fun deepLink(tmdbId: String, packageName: String, country: String?): String? {
        val links = linksFor(tmdbId) ?: return null
        return StreamingAvailability.bestLinkFor(links, packageName, country)
    }

    override suspend fun deepLinks(tmdbId: String, packageNames: Set<String>, country: String?): Map<String, String> {
        if (packageNames.isEmpty()) return emptyMap()
        val links = linksFor(tmdbId) ?: return emptyMap()
        return packageNames.mapNotNull { pkg ->
            StreamingAvailability.bestLinkFor(links, pkg, country)?.let { pkg to it }
        }.toMap()
    }

    private suspend fun linksFor(tmdbId: String): List<StreamingLink>? {
        if (!StreamingAvailability.isValidTmdbId(tmdbId) || !isHeaderSafe(key)) return null
        cache.get(tmdbId)?.let { return it }
        val parts = tmdbId.split("/")
        val address = Uri.parse(baseUrl).buildUpon()
            .appendPath("shows")
            .appendPath(parts[0])
            .appendPath(parts[1])
            .appendQueryParameter("series_granularity", "show")
            .build()
            .toString()
        return try {
            val parsed = runInterruptible(dispatcher) {
                val body = fetch(address)
                if (body == null) emptyList() else StreamingAvailability.parseLinks(body)
            }
            cache.put(tmdbId, parsed)
            parsed
        } catch (e: KeyRefusedException) {
            TellypadLog.failure(e, "streaming_availability: API key refused")
            null
        } catch (e: QuotaExceededException) {
            TellypadLog.failure(e, "streaming_availability: monthly quota exceeded")
            null
        } catch (e: SerializationException) {
            TellypadLog.warning("streaming_availability: unreadable response (%s)", safe(e.javaClass.simpleName))
            null
        } catch (e: IOException) {
            TellypadLog.failure(e, "streaming_availability: lookup failed")
            null
        }
    }

    protected open fun fetch(address: String): String? {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = timeoutMillis
        connection.readTimeout = timeoutMillis
        connection.setRequestProperty("X-API-Key", key)
        connection.setRequestProperty("Accept", "application/json")
        return try {
            when (val code = connection.responseCode) {
                200 -> connection.inputStream.bufferedReader().use { it.readText() }
                404 -> null
                401, 403 -> throw KeyRefusedException()
                429 -> throw QuotaExceededException()
                else -> throw IOException("Streaming Availability returned HTTP $code")
            }
        } finally {
            connection.disconnect()
        }
    }

    class QuotaExceededException : IOException("Streaming Availability quota exceeded")

    companion object {
        private const val CACHE_SIZE = 200
        private const val TIMEOUT_MILLIS = 5_000
    }
}
