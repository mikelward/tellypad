package tv.tellypad.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** A film or show, as TMDB lists it. */
data class Title(
    /** Such as `movie/123`, which is also its address in TMDB's API. */
    val id: String,
    val name: String,
    val year: String? = null,
    val art: String? = null,
    /** Viewers' score out of 10; null when too few have voted to mean anything. */
    val score: Double? = null,
    val details: TitleDetails? = null,
    val popularity: Double = 0.0,
    val votes: Int = 0,
    /** Full ISO release or first-air date (`YYYY-MM-DD`), when known. */
    val releaseDate: String? = null,
    /** What it's about, in a few sentences. */
    val overview: String? = null,
    /** TMDB genre IDs (such as 27 for Horror), when present in the TMDB response. */
    val genreIds: Set<Int> = emptySet(),
)

data class TitleDetails(
    val offers: List<Offer> = emptyList(),
    /** Age ratings by country, such as `GB` to `15`. */
    val ages: Map<String, String> = emptyMap(),
    /** Wikidata entity ID (such as `Q25188`) from TMDB `external_ids`, if known. */
    val wikidataId: String? = null,
    /** IMDb ID (such as `tt1375666`) from TMDB `external_ids`, if known. */
    val imdbId: String? = null,
    /** Full ISO date of the most recent aired episode (`YYYY-MM-DD`) for TV series, when known. */
    val lastAirDate: String? = null,
    /** Most recently aired TV episode from TMDB `last_episode_to_air`, if any. */
    val lastEpisode: EpisodeInfo? = null,
    /** Next scheduled TV episode from TMDB `next_episode_to_air`, if any. */
    val nextEpisode: EpisodeInfo? = null,
    /** How long a film is, or one episode of a show when they're all about the same. */
    val runtimeMinutes: Int? = null,
    /** What it's about, in a few sentences. */
    val overview: String? = null,
    /** TMDB genre IDs from the title's `genres` list. */
    val genreIds: Set<Int> = emptySet(),
)

/** A page of titles, out of [pages]. */
data class TitlePage(val titles: List<Title> = emptyList(), val pages: Int = 0)

/** A service that has a title in [country]. */
data class Offer(val provider: String, val country: String, val included: Boolean)

/** A Tellyport region an app can open in: ISO country code, display name, optional profile ID, and optional icon. */
data class AppRegion(
    val country: String,
    val name: String = "",
    val profileId: String? = null,
    val icon: String? = null,
)

/** Somewhere to watch a title that this TV can open. */
data class WatchOption(
    val serviceName: String,
    val packageName: String,
    val country: String,
    val included: Boolean,
    val regionName: String? = null,
    val profileId: String? = null,
    /** Direct Android intent URI shared by the app on this TV (for example from PreviewPrograms). */
    val directLink: String? = null,
    val regionIcon: String? = null,
    /** True when the title is in the user's own personal media library (Plex, Jellyfin, or Emby). */
    val owned: Boolean = false,
)

/** What this TV can watch things with. */
data class Watchable(
    /** The TV's own country. */
    val home: String,
    /** The user's services that are installed, by [Service.id], with the app that opens each. */
    val packages: Map<String, String> = emptyMap(),
    /** The names those apps go by on this TV. */
    val names: Map<String, String> = emptyMap(),
    /** Regions for apps Tellyport opens in another region, by package name (one or more per app). */
    val appRegions: Map<String, List<AppRegion>> = emptyMap(),
    /** Currently active Tellyport country, if any; used to prefer options that avoid a region switch. */
    val activeCountry: String? = null,
    /** Currently active Tellyport profile ID, if any; breaks ties when two profiles share a country. */
    val activeProfileId: String? = null,
    /** Add-on channels the user subscribes to inside another service, by [AddonChannel.id]. */
    val channels: Set<String> = emptySet(),
    /** The plans the user says they have, by [Plan.id]. */
    val plans: Set<String> = emptySet(),
    /** The apps of the user's services, the ones they put higher first. */
    val appOrder: List<String> = emptyList(),
) {
    /** Where [packageName] comes in the user's order. Lower is better, and apps not in it are last. */
    fun rank(packageName: String): Int = appOrder.indexOf(packageName).let { if (it < 0) appOrder.size else it }
}

object Titles {
    const val MAX_RESULTS = 20

    /**
     * [options] in the groups to list them in: the ones in [direct], which open the title itself, then
     * the rest, which search for it, each in the order given. One group if they're all of one kind.
     */
    fun byLink(options: List<WatchOption>, direct: Set<WatchOption>): List<List<WatchOption>> =
        options.partition { it in direct }.toList().filter { it.isNotEmpty() }

    /**
     * Where to watch [title], best first: included before renting or buying, then without a region
     * switch before with one, then in the user's order. One entry per app and region.
     */
    fun options(title: Title, watchable: Watchable): List<WatchOption> {
        val currentCountry = watchable.activeCountry?.takeIf { it.isNotBlank() } ?: watchable.home
        val currentProfile = watchable.activeProfileId?.takeIf { it.isNotBlank() }
        fun regionsFor(packageName: String): List<AppRegion> {
            val mapped = watchable.appRegions[packageName].orEmpty().filter { it.country.isNotBlank() }
            return mapped.ifEmpty { listOf(AppRegion(watchable.home)) }
        }
        return title.details?.offers.orEmpty()
            .flatMap { offer ->
                val direct = Services.forProvider(offer.provider, offer.country, watchable.plans).flatMap { service ->
                    val packageName = watchable.packages[service.id] ?: return@flatMap emptyList()
                    regionsFor(packageName).filter { it.country == offer.country }.map { region ->
                        WatchOption(
                            serviceName = watchable.names[packageName] ?: service.name,
                            packageName = packageName,
                            country = offer.country,
                            included = offer.included,
                            regionName = region.name.ifBlank { null },
                            profileId = region.profileId,
                            regionIcon = region.icon?.trim()?.ifEmpty { null },
                        )
                    }
                }
                val viaChannel = Services.channelsForProvider(offer.provider).flatMap { channel ->
                    if (channel.id !in watchable.channels) return@flatMap emptyList()
                    val packageName = watchable.packages[channel.hostServiceId] ?: return@flatMap emptyList()
                    val hostName = watchable.names[packageName] ?: channel.hostServiceId
                    regionsFor(packageName).filter { it.country == offer.country }.map { region ->
                        WatchOption(
                            serviceName = "${channel.name} ($hostName)",
                            packageName = packageName,
                            country = offer.country,
                            included = offer.included,
                            regionName = region.name.ifBlank { null },
                            profileId = region.profileId,
                            regionIcon = region.icon?.trim()?.ifEmpty { null },
                        )
                    }
                }
                direct + viaChannel
            }
            .sortedWith(
                compareBy<WatchOption>(
                    { !it.included },
                    { it.country != currentCountry },
                    { currentProfile != null && it.profileId != currentProfile },
                    { watchable.rank(it.packageName) },
                ),
            )
            .distinctBy { Triple(it.packageName, it.country, it.profileId) }
    }

    /** Two names for the same thing, give or take capitals, accents and punctuation. */
    fun sameName(a: String, b: String): Boolean = Search.words(a) == Search.words(b)
}

/** Reads TMDB's answers. Anything missing or of the wrong kind is left out rather than guessed. */
object Tmdb {
    /** Fewer votes than this say little. */
    private const val ENOUGH_VOTES = 10
    private const val RATING_BOOST_MIN_VOTES = 50
    private const val PICTURES = "https://image.tmdb.org/t/p/w300"
    private const val LARGE_PICTURES = "https://image.tmdb.org/t/p/w780"

    /** The same picture larger, or [address] itself if it isn't one of TMDB's. */
    fun largePicture(address: String): String =
        if (address.startsWith("$PICTURES/")) LARGE_PICTURES + address.removePrefix(PICTURES) else address

    /** @throws kotlinx.serialization.SerializationException if [json] isn't an answer from TMDB. */
    fun search(json: String): List<Title> = read(json).list("results").mapNotNull { item ->
        val type = item.text("media_type")?.takeIf { it == "movie" || it == "tv" } ?: return@mapNotNull null
        parseTitle(item, type)
    }.take(Titles.MAX_RESULTS)

    /** @throws kotlinx.serialization.SerializationException if [json] isn't an answer from TMDB. */
    fun searchMovies(json: String): List<Title> = searchTyped(json, "movie")

    /** @throws kotlinx.serialization.SerializationException if [json] isn't an answer from TMDB. */
    fun searchShows(json: String): List<Title> = searchTyped(json, "tv")

    /** @throws kotlinx.serialization.SerializationException if [json] isn't an answer from TMDB. */
    fun page(json: String, isMovie: Boolean): TitlePage =
        TitlePage(searchTyped(json, if (isMovie) "movie" else "tv"), (read(json)["total_pages"] as? JsonPrimitive)?.intOrNull ?: 0)

    private fun searchTyped(json: String, type: String): List<Title> =
        read(json).list("results").mapNotNull { item -> parseTitle(item, type) }

    private fun parseTitle(item: JsonObject, type: String): Title? {
        val id = (item["id"] as? JsonPrimitive)?.intOrNull ?: return null
        val votes = (item["vote_count"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0
        val popularity = (item["popularity"] as? JsonPrimitive)?.doubleOrNull?.coerceAtLeast(0.0) ?: 0.0
        val rawDate = item.text("release_date") ?: item.text("first_air_date")
        val releaseDate = ReleaseDates.normalizeIsoDate(rawDate)
        val genreIds = (item["genre_ids"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.intOrNull }
            .toSet()
        return Title(
            id = "$type/$id",
            name = item.text("title") ?: item.text("name") ?: return null,
            year = releaseDate?.take(4) ?: rawDate?.take(4),
            art = (item.text("backdrop_path") ?: item.text("poster_path"))?.let { PICTURES + it },
            score = (item["vote_average"] as? JsonPrimitive)?.doubleOrNull
                ?.takeIf { it > 0 && votes >= ENOUGH_VOTES },
            popularity = popularity,
            votes = votes,
            releaseDate = releaseDate,
            overview = item.text("overview"),
            genreIds = genreIds,
        )
    }

    /**
     * Ranks TMDB results for [query] by exact/prefix word match plus popularity, vote count, and
     * viewer score so popular prefix matches (e.g. "The Grinch" for "grin") beat obscure exact
     * matches, while keeping up to [Titles.MAX_RESULTS] distinct titles.
     */
    fun rank(query: String, titles: List<Title>): List<Title> {
        val queryWords = Search.words(query)
        return titles.distinctBy { it.id }
            .sortedByDescending { title -> relevanceScore(queryWords, title) }
            .take(Titles.MAX_RESULTS)
    }

    private fun relevanceScore(queryWords: List<String>, title: Title): Double {
        val titleWords = Search.words(title.name)
        val matchBonus = when {
            queryWords.isEmpty() -> 0.0
            titleWords == queryWords -> 6.0
            matchesAllWordsAsPrefixes(queryWords, titleWords) -> 3.0
            else -> 0.0
        }
        val voteBoost = kotlin.math.ln(1.0 + title.votes.coerceAtLeast(0)) * 2.0
        val popularityBoost = kotlin.math.ln(1.0 + title.popularity.coerceAtLeast(0.0))
        val ratingBoost = if (title.votes >= RATING_BOOST_MIN_VOTES && title.score != null) title.score * 0.3 else 0.0
        return matchBonus + voteBoost + popularityBoost + ratingBoost
    }

    private fun matchesAllWordsAsPrefixes(queryWords: List<String>, titleWords: List<String>): Boolean =
        queryWords.all { qw -> titleWords.any { tw -> tw.startsWith(qw) } }

    /** @throws kotlinx.serialization.SerializationException if [json] isn't an answer from TMDB. */
    fun details(json: String): TitleDetails {
        val answer = read(json)
        val countries = (answer["watch/providers"] as? JsonObject)?.get("results") as? JsonObject
        val offers = countries.orEmpty().flatMap { (country, ways) ->
            Ways.flatMap { (way, included) ->
                ways.list(way).mapNotNull { it.text("provider_name") }.map { Offer(it, country, included) }
            }
        }
        // Films have a rating for each kind of release; shows have one.
        val films = answer["release_dates"].list("results").mapNotNull { item ->
            val rating = item.list("release_dates").firstNotNullOfOrNull { it.text("certification") }
            item.text("iso_3166_1")?.let { country -> rating?.let { country to it } }
        }
        val shows = answer["content_ratings"].list("results").mapNotNull { item ->
            item.text("iso_3166_1")?.let { country -> item.text("rating")?.let { country to it } }
        }
        val externalIds = answer["external_ids"] as? JsonObject
        val wikidataId = externalIds?.text("wikidata_id")?.takeIf(WikidataLinks::isValidQid)
        val imdbId = externalIds?.text("imdb_id")?.takeIf(OmdbRatings::isValidImdbId)
        val lastAirDate = ReleaseDates.normalizeIsoDate(answer.text("last_air_date"))
        val lastEpisode = parseEpisode(answer["last_episode_to_air"] as? JsonObject)
        val nextEpisode = parseEpisode(answer["next_episode_to_air"] as? JsonObject)
        val genreIds = answer.list("genres")
            .mapNotNull { (it["id"] as? JsonPrimitive)?.intOrNull }
            .toSet()
        return TitleDetails(
            offers,
            (films + shows).toMap(),
            wikidataId = wikidataId,
            imdbId = imdbId,
            lastAirDate = lastAirDate,
            lastEpisode = lastEpisode,
            nextEpisode = nextEpisode,
            runtimeMinutes = runtime(answer),
            overview = answer.text("overview"),
            genreIds = genreIds,
        )
    }

    /** TMDB lists several lengths for a show whose episodes vary, and 0 for a film it doesn't know. */
    private fun runtime(answer: JsonObject): Int? {
        val minutes = answer["runtime"] ?: (answer["episode_run_time"] as? JsonArray)?.singleOrNull()
        return (minutes as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
    }

    private fun parseEpisode(item: JsonObject?): EpisodeInfo? {
        if (item == null) return null
        val season = (item["season_number"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: return null
        val episode = (item["episode_number"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: return null
        val airDate = ReleaseDates.normalizeIsoDate(item.text("air_date")) ?: return null
        return EpisodeInfo(season = season, episode = episode, name = item.text("name"), airDate = airDate)
    }

    /** Even a web page reads as JSON of a kind, such as a hotel's sign-in page in TMDB's place. */
    private fun read(json: String): JsonObject =
        Json.parseToJsonElement(json) as? JsonObject ?: throw SerializationException("Not a JSON object")

    private val Ways = listOf("flatrate" to true, "free" to true, "ads" to true, "rent" to false, "buy" to false)

    private fun JsonElement?.list(name: String): List<JsonObject> =
        ((this as? JsonObject)?.get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}
