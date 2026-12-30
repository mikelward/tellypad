package tv.tellypad.data

import android.net.Uri
import android.util.LruCache
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import tv.tellypad.core.CatalogGenre
import tv.tellypad.core.CatalogSort
import tv.tellypad.core.StreamingAvailability
import tv.tellypad.core.StreamingLink
import tv.tellypad.core.TellypadLog
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Looks up direct streaming links and service catalogs using an optional Streaming Availability API key. */
interface StreamingLinksSource {
    suspend fun links(tmdbId: String): List<StreamingLink> = emptyList()
    suspend fun deepLink(tmdbId: String, packageName: String, country: String? = null): String?
    suspend fun deepLinks(tmdbId: String, packageNames: Set<String>, country: String? = null): Map<String, String> =
        packageNames.mapNotNull { pkg -> deepLink(tmdbId, pkg, country)?.let { pkg to it } }.toMap()
    suspend fun cachedCatalog(
        serviceId: String,
        country: String,
        plans: Set<String> = emptySet(),
        sort: CatalogSort = CatalogSort.POPULAR,
        genre: CatalogGenre? = null,
    ): StreamingAvailability.StreamingCatalog? = null
    suspend fun catalog(
        serviceId: String,
        country: String,
        plans: Set<String> = emptySet(),
        sort: CatalogSort = CatalogSort.POPULAR,
        genre: CatalogGenre? = null,
    ): StreamingAvailability.StreamingCatalog? = null
}

/**
 * Streaming Availability API v4 client (`api.movieofthenight.com/v4`) using the user's own
 * `X-API-Key`, caching parsed links in memory by TMDB ID and Browse catalog responses on disk
 * for 24 hours so regular browsing stays well within the free monthly quota.
 */
open class StreamingAvailabilitySource(
    private val key: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMillis: Int = TIMEOUT_MILLIS,
    private val baseUrl: String = "https://api.movieofthenight.com/v4/",
    private val cacheDir: File? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : StreamingLinksSource {
    private val cache = LruCache<String, List<StreamingLink>>(CACHE_SIZE)
    private val countryLinkCache = LruCache<Pair<String, String>, List<StreamingLink>>(CACHE_SIZE)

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
        val links = linksForCountryOrGlobal(tmdbId, country) ?: return null
        return StreamingAvailability.bestLinkFor(links, packageName, country)
    }

    override suspend fun deepLinks(tmdbId: String, packageNames: Set<String>, country: String?): Map<String, String> {
        if (packageNames.isEmpty()) return emptyMap()
        val links = linksForCountryOrGlobal(tmdbId, country) ?: return emptyMap()
        return packageNames.mapNotNull { pkg ->
            StreamingAvailability.bestLinkFor(links, pkg, country)?.let { pkg to it }
        }.toMap()
    }

    private suspend fun linksForCountryOrGlobal(tmdbId: String, country: String?): List<StreamingLink>? {
        val normalized = country?.trim()?.uppercase()?.takeIf { it.length == 2 }
        if (normalized != null) {
            cache.get(tmdbId)?.let { return it }
            countryLinkCache.get(tmdbId to normalized)?.let { return it }
        }
        return linksFor(tmdbId)
    }

    override suspend fun cachedCatalog(
        serviceId: String,
        country: String,
        plans: Set<String>,
        sort: CatalogSort,
        genre: CatalogGenre?,
    ): StreamingAvailability.StreamingCatalog? {
        val catalogFilter = StreamingAvailability.apiCatalogFilter(serviceId, plans) ?: return null
        val normalizedCountry = country.trim().lowercase().takeIf { it.length == 2 } ?: return null
        val orderBy = StreamingAvailability.apiOrderBy(sort)
        val genreId = genre?.let(StreamingAvailability::apiGenreId)
        val cacheKey = catalogFilter.replace(',', '_').replace('.', '_')

        val filmsCached = readCachedCatalog(catalogCacheFile(normalizedCountry, cacheKey, orderBy, genreId, "movie"))?.catalog
        val showsCached = readCachedCatalog(catalogCacheFile(normalizedCountry, cacheKey, orderBy, genreId, "series"))?.catalog
        if (filmsCached == null && showsCached == null) return null
        filmsCached?.let { primeCountryLinks(normalizedCountry, it) }
        showsCached?.let { primeCountryLinks(normalizedCountry, it) }
        val combinedLinks = LinkedHashMap<String, List<StreamingLink>>().apply {
            filmsCached?.linksByTmdbId?.let(::putAll)
            showsCached?.linksByTmdbId?.let(::putAll)
        }
        return StreamingAvailability.StreamingCatalog(
            films = filmsCached?.films.orEmpty(),
            shows = showsCached?.shows.orEmpty(),
            linksByTmdbId = combinedLinks,
        ).takeUnless { it.isEmpty }
    }

    override suspend fun catalog(
        serviceId: String,
        country: String,
        plans: Set<String>,
        sort: CatalogSort,
        genre: CatalogGenre?,
    ): StreamingAvailability.StreamingCatalog? {
        if (!isHeaderSafe(key)) throw KeyRefusedException()
        val catalogFilter = StreamingAvailability.apiCatalogFilter(serviceId, plans) ?: return null
        val normalizedCountry = country.trim().lowercase().takeIf { it.length == 2 } ?: return null
        val orderBy = StreamingAvailability.apiOrderBy(sort)
        val genreId = genre?.let(StreamingAvailability::apiGenreId)
        val cacheKey = catalogFilter.replace(',', '_').replace('.', '_')

        val filmsResult = fetchCatalogKind(normalizedCountry, catalogFilter, cacheKey, orderBy, genreId, showType = "movie")
        val showsResult = fetchCatalogKind(normalizedCountry, catalogFilter, cacheKey, orderBy, genreId, showType = "series")

        val films = filmsResult.getOrNull()?.films.orEmpty()
        val shows = showsResult.getOrNull()?.shows.orEmpty()
        if (films.isEmpty() && shows.isEmpty()) {
            filmsResult.exceptionOrNull()?.let { throw it }
            showsResult.exceptionOrNull()?.let { throw it }
        }
        val combinedLinks = LinkedHashMap<String, List<StreamingLink>>().apply {
            filmsResult.getOrNull()?.linksByTmdbId?.let(::putAll)
            showsResult.getOrNull()?.linksByTmdbId?.let(::putAll)
        }
        return StreamingAvailability.StreamingCatalog(
            films = films,
            shows = shows,
            linksByTmdbId = combinedLinks,
            partialFailure = filmsResult.isFailure || showsResult.isFailure,
        )
    }

    private suspend fun fetchCatalogKind(
        normalizedCountry: String,
        catalogFilter: String,
        cacheKey: String,
        orderBy: String,
        genreId: String?,
        showType: String,
    ): Result<StreamingAvailability.StreamingCatalog?> {
        val cacheFile = catalogCacheFile(normalizedCountry, cacheKey, orderBy, genreId, showType)
        val cached = readCachedCatalog(cacheFile)
        if (cached != null && !cached.stale) {
            primeCountryLinks(normalizedCountry, cached.catalog)
            return Result.success(cached.catalog)
        }

        val builder = Uri.parse(baseUrl).buildUpon()
            .appendPath("shows")
            .appendPath("search")
            .appendPath("filters")
            .appendQueryParameter("country", normalizedCountry)
            .appendQueryParameter("catalogs", catalogFilter)
            .appendQueryParameter("show_type", showType)
            .appendQueryParameter("order_by", orderBy)
            .appendQueryParameter("order_direction", "desc")
            .appendQueryParameter("series_granularity", "show")
        if (genreId != null) {
            builder.appendQueryParameter("genres", genreId)
        }
        val address = builder.build().toString()
        return try {
            val parsed = runInterruptible(dispatcher) {
                val body = fetch(address) ?: return@runInterruptible null
                val result = StreamingAvailability.parseCatalog(body)
                writeCachedCatalog(cacheFile, body)
                result
            }
            if (parsed != null) {
                primeCountryLinks(normalizedCountry, parsed)
                Result.success(parsed)
            } else {
                Result.success(cached?.catalog?.also { primeCountryLinks(normalizedCountry, it) })
            }
        } catch (e: KeyRefusedException) {
            TellypadLog.failure(e, "streaming_availability: catalog API key refused")
            cached?.catalog?.also { primeCountryLinks(normalizedCountry, it) }?.let(Result.Companion::success)
                ?: Result.failure(e)
        } catch (e: QuotaExceededException) {
            TellypadLog.failure(e, "streaming_availability: catalog monthly quota exceeded")
            cached?.catalog?.also { primeCountryLinks(normalizedCountry, it) }?.let(Result.Companion::success)
                ?: Result.failure(e)
        } catch (e: SerializationException) {
            val sanitized = IOException("Streaming Availability catalog wasn't readable: ${e.javaClass.simpleName}")
            TellypadLog.failure(sanitized, "streaming_availability: catalog unreadable response")
            cached?.catalog?.also { primeCountryLinks(normalizedCountry, it) }?.let(Result.Companion::success)
                ?: Result.failure(sanitized)
        } catch (e: IOException) {
            TellypadLog.failure(e, "streaming_availability: catalog lookup failed")
            cached?.catalog?.also { primeCountryLinks(normalizedCountry, it) }?.let(Result.Companion::success)
                ?: Result.failure(e)
        }
    }

    private data class CachedCatalog(val catalog: StreamingAvailability.StreamingCatalog, val stale: Boolean)

    private fun catalogCacheFile(country: String, catalogKey: String, orderBy: String, genreId: String?, showType: String): File? {
        val dir = cacheDir ?: return null
        val sub = File(dir, CATALOG_CACHE_DIR)
        val name = "${country}_${catalogKey}_${orderBy}_${genreId ?: "all"}_$showType.json"
        return File(sub, name)
    }

    private suspend fun readCachedCatalog(file: File?): CachedCatalog? {
        if (file == null) return null
        return runInterruptible(dispatcher) {
            if (!file.isFile) return@runInterruptible null
            try {
                val age = now() - file.lastModified()
                val body = file.readText()
                val parsed = StreamingAvailability.parseCatalog(body)
                CachedCatalog(parsed, stale = age < 0L || age >= CATALOG_TTL_MILLIS)
            } catch (e: IOException) {
                TellypadLog.failure(e, "streaming_availability: couldn't read cached catalog")
                null
            } catch (e: SerializationException) {
                TellypadLog.failure(IOException("Cached catalog wasn't readable: ${e.javaClass.simpleName}"), "streaming_availability: unreadable cached catalog")
                null
            }
        }
    }

    private fun writeCachedCatalog(file: File?, body: String) {
        if (file == null) return
        try {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(body)
            if (!temp.renameTo(file)) {
                file.writeText(body)
                temp.delete()
            }
        } catch (e: IOException) {
            TellypadLog.failure(e, "streaming_availability: couldn't write catalog cache")
        }
    }

    private fun primeCountryLinks(country: String, catalog: StreamingAvailability.StreamingCatalog) {
        val normalized = country.trim().uppercase()
        for ((tmdbId, links) in catalog.linksByTmdbId) {
            countryLinkCache.put(tmdbId to normalized, links)
        }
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
        private const val CATALOG_CACHE_DIR = "streaming_availability_catalog"
        const val CATALOG_TTL_MILLIS = 24L * 60 * 60 * 1000L
    }
}
