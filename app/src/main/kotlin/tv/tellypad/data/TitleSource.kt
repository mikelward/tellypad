package tv.tellypad.data

import android.net.Uri
import android.util.LruCache
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import tv.tellypad.core.CatalogSort
import tv.tellypad.core.ServiceCatalog
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.Title
import tv.tellypad.core.TitleDetails
import tv.tellypad.core.TitlePage
import tv.tellypad.core.Tmdb
import tv.tellypad.core.WatchProvider
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** Films and shows discovered for a streaming service in a region. */
data class DiscoveredCatalog(
    val films: List<Title> = emptyList(),
    val shows: List<Title> = emptyList(),
    /** True when either films or shows failed while the other succeeded, so the UI can offer Try again. */
    val partialFailure: Boolean = false,
)

/** Finds films and shows online. */
interface TitleSource {
    /** @throws IOException if it can't be reached, or [KeyRefusedException] if it won't take the key. */
    suspend fun search(query: String): List<Title>

    /** @throws IOException as [search] does. */
    suspend fun details(id: String): TitleDetails

    /** Fetches fresh details, bypassing any in-memory cache. @throws IOException as [search] does. */
    suspend fun freshDetails(id: String): TitleDetails = details(id)

    /** @throws IOException as [search] does. */
    suspend fun discover(
        serviceId: String,
        country: String,
        plans: Set<String> = emptySet(),
        sort: CatalogSort = CatalogSort.POPULAR,
        genre: tv.tellypad.core.CatalogGenre? = null,
    ): DiscoveredCatalog = DiscoveredCatalog()

    /**
     * A page of the well-rated films, or else shows, on any of [serviceIds] in [country], or
     * on the add-on [channels] bought inside them.
     * @throws IOException as [search] does.
     */
    suspend fun wellRated(
        serviceIds: Set<String>,
        country: String,
        plans: Set<String>,
        channels: Set<String>,
        isMovie: Boolean,
        page: Int,
    ): TitlePage = TitlePage()

    /** TMDB recommendations for a given title [id] (such as `tv/123`). @throws IOException as [search] does. */
    suspend fun recommendations(id: String): List<Title> = emptyList()

    /** Weekly trending films and shows on TMDB. @throws IOException as [search] does. */
    suspend fun trending(): List<Title> = emptyList()

    /** Weekly trending films on TMDB. @throws IOException as [search] does. */
    suspend fun trendingMovies(): List<Title> = trending().filter { it.id.startsWith("movie/") }

    /** Weekly trending shows on TMDB. @throws IOException as [search] does. */
    suspend fun trendingShows(): List<Title> = trending().filter { it.id.startsWith("tv/") }
}

class KeyRefusedException : IOException("The key was refused")

/**
 * Whether [value] can go in an HTTP header: printable ASCII only. Android throws an
 * [IllegalArgumentException] for anything else, such as the "…" of a shortened token.
 */
internal fun isHeaderSafe(value: String): Boolean = value.all { it in ' '..'~' }

/** TMDB, with the user's own [key]: either the short API key or the long read access token. */
open class TmdbSource(
    private val key: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = "https://api.themoviedb.org/3/",
) : TitleSource {
    private val known = LruCache<String, TitleDetails>(200)
    private val providers = ConcurrentHashMap<String, List<WatchProvider>>()

    /** Checks whether [key] is accepted by TMDB without sending any user query. */
    suspend fun verify(): KeyCheckResult = try {
        get("configuration", emptyMap()) { }
        KeyCheckResult.WORKING
    } catch (e: KeyRefusedException) {
        TellypadLog.failure(e, "titles: TMDB key check refused")
        KeyCheckResult.REFUSED
    } catch (e: IOException) {
        TellypadLog.failure(e, "titles: TMDB key check failed")
        KeyCheckResult.UNREACHABLE
    }

    override suspend fun search(query: String): List<Title> = coroutineScope {
        val params = mapOf("query" to query, "include_adult" to "false")
        suspend fun fetchPart(path: String, read: (String) -> List<Title>): Pair<List<Title>?, IOException?> = try {
            get(path, params, read) to null
        } catch (e: IOException) {
            TellypadLog.failure(e, "titles: %s failed", safe(path))
            null to e
        }
        val movies = async { fetchPart("search/movie", Tmdb::searchMovies) }
        val shows = async { fetchPart("search/tv", Tmdb::searchShows) }
        val (movieList, movieError) = movies.await()
        val (showList, showError) = shows.await()
        val authError = listOfNotNull(movieError, showError).firstOrNull { it is KeyRefusedException }
        if (authError != null) throw authError
        if (movieList == null && showList == null) throw (movieError ?: showError!!)
        Tmdb.rank(query, movieList.orEmpty() + showList.orEmpty())
    }

    override suspend fun details(id: String): TitleDetails = known.get(id) ?: freshDetails(id)

    override suspend fun freshDetails(id: String): TitleDetails = get(
        id,
        mapOf("append_to_response" to if (id.startsWith("movie/")) "watch/providers,release_dates,external_ids" else "watch/providers,content_ratings,external_ids"),
        Tmdb::details,
    ).also { known.put(id, it) }

    override suspend fun recommendations(id: String): List<Title> {
        val read = if (id.startsWith("movie/")) Tmdb::searchMovies else Tmdb::searchShows
        return get("$id/recommendations", emptyMap(), read).take(tv.tellypad.core.Titles.MAX_RESULTS)
    }

    override suspend fun trending(): List<Title> = get("trending/all/week", emptyMap(), Tmdb::search)

    override suspend fun trendingMovies(): List<Title> = get("trending/movie/week", emptyMap(), Tmdb::searchMovies)

    override suspend fun trendingShows(): List<Title> = get("trending/tv/week", emptyMap(), Tmdb::searchShows)

    override suspend fun discover(
        serviceId: String,
        country: String,
        plans: Set<String>,
        sort: CatalogSort,
        genre: tv.tellypad.core.CatalogGenre?,
    ): DiscoveredCatalog = coroutineScope {
        suspend fun discoverKind(isMovie: Boolean): Pair<List<Title>?, IOException?> {
            if (genre != null && genre.genreIds(isMovie) == null) return emptyList<Title>() to null
            val kind = if (isMovie) "movie" else "tv"
            val read = if (isMovie) Tmdb::searchMovies else Tmdb::searchShows
            return try {
                val list = providersFor(kind, country)
                val ids = ServiceCatalog.providerIdsForService(serviceId, country, list, plans)
                if (ids.isEmpty()) return emptyList<Title>() to null
                val included = get("discover/$kind", ServiceCatalog.discoverParams(ids, country, isMovie, sort, genre = genre), read)
                val titles = included.ifEmpty {
                    get("discover/$kind", ServiceCatalog.discoverParams(ids, country, isMovie, sort, includeRentBuy = true, genre = genre), read)
                }
                titles.take(ServiceCatalog.MAX_PER_ROW) to null
            } catch (e: IOException) {
                TellypadLog.failure(e, "catalog: discover/%s failed", safe(kind))
                null to e
            }
        }
        val filmsJob = async { discoverKind(isMovie = true) }
        val showsJob = async { discoverKind(isMovie = false) }
        val (films, filmsError) = filmsJob.await()
        val (shows, showsError) = showsJob.await()
        val authError = listOfNotNull(filmsError, showsError).firstOrNull { it is KeyRefusedException }
        if (authError != null) throw authError
        if (films == null && shows == null) throw (filmsError ?: showsError!!)
        DiscoveredCatalog(
            films = films.orEmpty(),
            shows = shows.orEmpty(),
            partialFailure = filmsError != null || showsError != null,
        )
    }

    override suspend fun wellRated(
        serviceIds: Set<String>,
        country: String,
        plans: Set<String>,
        channels: Set<String>,
        isMovie: Boolean,
        page: Int,
    ): TitlePage {
        val kind = if (isMovie) "movie" else "tv"
        val providers = providersFor(kind, country)
        val ids = ServiceCatalog.providerIdsForServices(serviceIds, channels, country, providers, plans)
        if (ids.isEmpty()) return TitlePage()
        return get("discover/$kind", ServiceCatalog.wellRatedParams(ids, country, isMovie, page)) { Tmdb.page(it, isMovie) }
    }

    private suspend fun providersFor(kind: String, country: String): List<WatchProvider> {
        val cacheKey = "$kind:$country"
        return providers[cacheKey] ?: get(
            "watch/providers/$kind",
            mapOf("watch_region" to country),
            ServiceCatalog::parseProviders,
        ).also { providers[cacheKey] = it }
    }

    private suspend fun <T> get(path: String, parameters: Map<String, String>, read: (String) -> T): T {
        val isToken = key.length > SHORT_KEY_LENGTH
        if (isToken && !isHeaderSafe(key)) {
            TellypadLog.warning("titles: the TMDB token has a character that can't be sent")
            throw KeyRefusedException()
        }
        val address = Uri.parse(baseUrl).buildUpon().appendEncodedPath(path).apply {
            parameters.forEach { (name, value) -> appendQueryParameter(name, value) }
            if (!isToken) appendQueryParameter("api_key", key)
        }.build().toString()
        // Interrupted when the user types on, so an answer nobody wants isn't waited for.
        // Both HTTP fetch and JSON parsing run off the main thread.
        return runInterruptible(dispatcher) {
            val answer = fetch(address, if (isToken) "Bearer $key" else null)
            try {
                read(answer)
            } catch (e: SerializationException) {
                // Its message quotes the answer, so neither it nor the answer goes any further.
                throw IOException("TMDB's answer wasn't readable: ${e.javaClass.simpleName}")
            }
        }
    }

    protected open fun fetch(address: String, authorization: String?): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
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
