package tv.tellypad.data

import android.util.LruCache
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.WikidataLinks
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/** Looks up direct app deep-links for a film or show. */
interface DirectLinkSource {
    /** Returns a direct deep-link URL for [packageName], or null if unavailable. */
    suspend fun deepLink(wikidataId: String, packageName: String, isMovie: Boolean): String?

    /** The direct links there are for a title in [packageNames], by package. */
    suspend fun deepLinks(wikidataId: String, packageNames: Set<String>, isMovie: Boolean): Map<String, String> =
        packageNames.mapNotNull { app -> deepLink(wikidataId, app, isMovie)?.let { app to it } }.toMap()
}

/**
 * Queries Wikidata's public `wbgetentities` API lazily when the user chooses to open a TMDB title
 * in a supported streaming app, caching claims in memory, capping total lookup time at
 * [timeoutMillis], and returning null on any error or timeout so opening falls back to in-app search.
 */
open class WikidataSource(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMillis: Long = TOTAL_TIMEOUT_MILLIS,
    private val socketTimeoutMillis: Int = timeoutMillis.coerceAtLeast(100L).toInt(),
) : DirectLinkSource {
    private val cache = LruCache<String, Map<String, String>>(100)

    override suspend fun deepLink(wikidataId: String, packageName: String, isMovie: Boolean): String? {
        if (!WikidataLinks.supportsPackage(packageName)) return null
        val claims = claims(wikidataId) ?: return null
        return WikidataLinks.deepLinkFor(packageName, claims, isMovie).also {
            if (it == null) TellypadLog.event("links: Wikidata has no link to the title in this app")
        }
    }

    /** Asks once for all of them, so with no answer it's one wait and not one for each app. */
    override suspend fun deepLinks(wikidataId: String, packageNames: Set<String>, isMovie: Boolean): Map<String, String> {
        val supported = packageNames.filter(WikidataLinks::supportsPackage)
        if (supported.isEmpty()) return emptyMap()
        val claims = claims(wikidataId) ?: return emptyMap()
        val links = supported.mapNotNull { app -> WikidataLinks.deepLinkFor(app, claims, isMovie)?.let { app to it } }.toMap()
        TellypadLog.event("links: %s of %s apps have a link to the title", safe(links.size), safe(packageNames.size))
        return links
    }

    private suspend fun claims(wikidataId: String): Map<String, String>? {
        val qid = wikidataId.trim()
        if (!WikidataLinks.isValidQid(qid)) return null
        return cache.get(qid) ?: fetchClaims(qid)?.also { cache.put(qid, it) }
    }

    protected open fun endpointFor(qid: String): String = WikidataLinks.entityUrl(qid)

    private suspend fun fetchClaims(qid: String): Map<String, String>? {
        val address = endpointFor(qid)
        val active = AtomicReference<HttpURLConnection?>()
        var timedOut = true
        val result = withTimeoutOrNull(timeoutMillis) {
            suspendCancellableCoroutine { cont ->
                val worker = CoroutineScope(dispatcher).launch {
                    val parsed = try {
                        WikidataLinks.parseClaims(fetch(address, active), qid)
                    } catch (e: IOException) {
                        TellypadLog.failure(e, "links: couldn't reach Wikidata")
                        null
                    } catch (e: SerializationException) {
                        // Its message quotes the answer, so only its type is logged.
                        TellypadLog.warning("links: Wikidata answer wasn't readable (%s)", safe(e.javaClass.simpleName))
                        null
                    }
                    timedOut = false
                    if (cont.isActive) cont.resume(parsed)
                }
                cont.invokeOnCancellation {
                    worker.cancel()
                    CoroutineScope(dispatcher).launch {
                        active.getAndSet(null)?.disconnect()
                    }
                }
            }
        }
        if (timedOut) {
            TellypadLog.warning("links: Wikidata lookup timed out after %sms", safe(timeoutMillis))
        }
        return result
    }

    protected open fun fetch(address: String, active: AtomicReference<HttpURLConnection?> = AtomicReference()): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        active.set(connection)
        try {
            connection.connectTimeout = socketTimeoutMillis
            connection.readTimeout = socketTimeoutMillis
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                TellypadLog.warning("links: Wikidata answered HTTP %s", safe(code))
                throw IOException("HTTP $code")
            }
            return connection.inputStream.use { it.readUpTo(MAX_BYTES).decodeToString() }
        } finally {
            active.compareAndSet(connection, null)
            connection.disconnect()
        }
    }

    private companion object {
        const val TOTAL_TIMEOUT_MILLIS = 1_000L
        const val MAX_BYTES = 2 * 1024 * 1024
        const val USER_AGENT = "Tellypad/1.0 (https://github.com/mikelward/tellypad)"
    }
}
