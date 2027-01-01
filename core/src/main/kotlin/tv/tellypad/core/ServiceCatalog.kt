package tv.tellypad.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Sort order for a service's catalog rows. */
enum class CatalogSort { POPULAR, NEW, TOP_RATED }

/** Curated genres that map to TMDB movie and TV genre IDs for `/discover`. */
enum class CatalogGenre(
    /** TMDB `with_genres` value for `/discover/movie` (`|` = OR), or null if unsupported. */
    val movieGenreIds: String?,
    /** TMDB `with_genres` value for `/discover/tv` (`|` = OR), or null if unsupported. */
    val tvGenreIds: String?,
) {
    ACTION(movieGenreIds = "28|12", tvGenreIds = "10759"),
    ANIMATION(movieGenreIds = "16", tvGenreIds = "16"),
    COMEDY(movieGenreIds = "35", tvGenreIds = "35"),
    CRIME(movieGenreIds = "80", tvGenreIds = "80"),
    DOCUMENTARY(movieGenreIds = "99", tvGenreIds = "99"),
    DRAMA(movieGenreIds = "18", tvGenreIds = "18"),
    FAMILY(movieGenreIds = "10751", tvGenreIds = "10751|10762"),
    HORROR(movieGenreIds = "27", tvGenreIds = null),
    SCI_FI_FANTASY(movieGenreIds = "878|14", tvGenreIds = "10765"),
    THRILLER(movieGenreIds = "53|9648", tvGenreIds = "9648"),
    ;

    fun genreIds(isMovie: Boolean): String? = if (isMovie) movieGenreIds else tvGenreIds
}

/** A watch provider entry returned by TMDB's `/watch/providers/{movie|tv}` endpoint. */
data class WatchProvider(val id: Int, val name: String)

/** One title in a service's catalog together with the option that opens it in that app/region. */
data class CatalogEntry(
    val title: Title,
    val option: WatchOption,
    /** Stable Compose key that stays unchanged if an on-TV entry is later enriched by TMDB. */
    val stableKey: String = title.id,
)

/** One named on-TV preview row published by the streaming app itself (e.g. "Trending on iPlayer"). */
data class CatalogNamedRow(
    val name: String,
    val entries: List<CatalogEntry>,
)

/** Named on-TV rows, plus Films and Shows shown for one streaming service. */
data class CatalogSections(
    val namedRows: List<CatalogNamedRow> = emptyList(),
    val films: List<CatalogEntry> = emptyList(),
    val shows: List<CatalogEntry> = emptyList(),
) {
    val isEmpty: Boolean get() = namedRows.isEmpty() && films.isEmpty() && shows.isEmpty()
}

/**
 * Pure-Kotlin helpers for browsing a streaming service's catalog: matching TMDB provider IDs via
 * [Services], building `/discover` parameters, and merging TMDB results with on-device
 * [SharedProgram] rows.
 */
object ServiceCatalog {
    const val MAX_PER_ROW = 20

    /** Minimum TMDB votes required when sorting by newest release so unvoted stubs don't flood the row. */
    private const val NEW_MIN_VOTES = 10

    /** Minimum TMDB votes required when sorting by top rated so obscure titles with a handful of votes don't dominate. */
    private const val TOP_RATED_MIN_VOTES = 200

    /** What viewers give something worth suggesting, out of 10. */
    private const val WELL_RATED_SCORE = 7

    /** Whether [packageName] can open a browsable catalog (known TMDB service or on-TV shared rows). */
    fun canBrowse(packageName: String, sharedPrograms: List<SharedProgram> = emptyList()): Boolean =
        canBrowse(packageName, sharedPrograms.filterNot { it.isClip }.mapTo(HashSet()) { it.packageName })

    /** Whether [packageName] can open a browsable catalog (known TMDB service or a package in [sharedPackages]). */
    fun canBrowse(packageName: String, sharedPackages: Set<String>): Boolean =
        Services.forPackage(packageName)?.providerNames?.isNotEmpty() == true || packageName in sharedPackages

    /**
     * Regions the user can browse for an app: its mapped Tellyport regions first, followed by
     * every other configured Tellyport profile so the user can browse another country's catalog
     * and launch the app through Tellyport in that country. When the app has no mapped regions
     * and Tellyport has profiles, the TV's [homeCountry] is included first (unless already covered
     * by a profile) so the user can also browse without switching region.
     */
    fun availableRegions(
        mapped: List<AppRegion>,
        allProfiles: List<AppRegion>,
        homeCountry: String,
    ): List<AppRegion> {
        val validMapped = mapped.filter { it.country.isNotBlank() }
        val validProfiles = allProfiles.filter { it.country.isNotBlank() }
        if (validMapped.isEmpty() && validProfiles.isEmpty()) return emptyList()
        val seenIds = HashSet<String>()
        val seenPairs = HashSet<Pair<String, String>>()
        val result = mutableListOf<AppRegion>()
        fun addUnique(region: AppRegion) {
            val id = region.profileId?.takeIf { it.isNotBlank() }
            if (id != null && !seenIds.add(id)) return
            val pair = region.country to region.name
            if (id == null && !seenPairs.add(pair)) return
            if (id != null) seenPairs.add(pair)
            result += region
        }
        if (validMapped.isEmpty() && homeCountry.isNotBlank() && validProfiles.none { it.country == homeCountry }) {
            addUnique(AppRegion(country = homeCountry, name = homeCountry, profileId = null))
        }
        validMapped.forEach(::addUnique)
        validProfiles.forEach(::addUnique)
        return result
    }

    /** @throws SerializationException if [json] isn't a JSON object from TMDB. */
    fun parseProviders(json: String): List<WatchProvider> {
        val root = Json.parseToJsonElement(json) as? JsonObject
            ?: throw SerializationException("Not a JSON object")
        val results = (root["results"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        return results.mapNotNull { item ->
            val id = (item["provider_id"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val name = (item["provider_name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            WatchProvider(id, name)
        }
    }

    /** Returns the distinct TMDB provider IDs that map to [serviceId] in [country]. */
    fun providerIdsForService(
        serviceId: String,
        country: String,
        providers: List<WatchProvider>,
        plans: Set<String> = emptySet(),
    ): List<Int> = providers
        .filter { provider -> Services.forProvider(provider.name, country, plans).any { it.id == serviceId } }
        .map { it.id }
        .distinct()
        .sorted()

    /** The TMDB provider IDs in [country] of all of [serviceIds], and of the add-on [channels] bought inside them. */
    fun providerIdsForServices(
        serviceIds: Set<String>,
        channels: Set<String>,
        country: String,
        providers: List<WatchProvider>,
        plans: Set<String> = emptySet(),
    ): List<Int> = providers.filter { provider ->
        Services.forProvider(provider.name, country, plans).any { it.id in serviceIds } ||
            Services.channelsForProvider(provider.name).any { it.id in channels && it.hostServiceId in serviceIds }
    }.map { it.id }.distinct().sorted()

    /** Query parameters for TMDB's `/discover/movie` or `/discover/tv` endpoint. */
    fun discoverParams(
        providerIds: List<Int>,
        country: String,
        isMovie: Boolean,
        sort: CatalogSort,
        includeRentBuy: Boolean = false,
        genre: CatalogGenre? = null,
    ): Map<String, String> = buildMap {
        put("watch_region", country)
        put("with_watch_providers", providerIds.joinToString("|"))
        put("include_adult", "false")
        if (!includeRentBuy) put("with_watch_monetization_types", "flatrate|free|ads")
        put(
            "sort_by",
            when (sort) {
                CatalogSort.POPULAR -> "popularity.desc"
                CatalogSort.NEW -> if (isMovie) "primary_release_date.desc" else "first_air_date.desc"
                CatalogSort.TOP_RATED -> "vote_average.desc"
            },
        )
        when (sort) {
            CatalogSort.NEW -> put("vote_count.gte", NEW_MIN_VOTES.toString())
            CatalogSort.TOP_RATED -> put("vote_count.gte", TOP_RATED_MIN_VOTES.toString())
            CatalogSort.POPULAR -> Unit
        }
        genre?.genreIds(isMovie)?.let { put("with_genres", it) }
    }

    /** The well-rated titles **Pick for me** picks from, a [page] at a time. */
    fun wellRatedParams(providerIds: List<Int>, country: String, isMovie: Boolean, page: Int): Map<String, String> =
        discoverParams(providerIds, country, isMovie, CatalogSort.POPULAR) + mapOf(
            "vote_average.gte" to WELL_RATED_SCORE.toString(),
            "vote_count.gte" to TOP_RATED_MIN_VOTES.toString(),
            "page" to page.toString(),
        )

    /**
     * Builds the Films and Shows rows for [packageName] in [country], enriching TMDB discover
     * titles with on-TV [sharedPrograms] direct links when they match and appending any extra
     * on-TV programs for the same app (omitted when filtering by [genre], since on-TV rows lack
     * genre metadata).
     */
    fun build(
        packageName: String,
        serviceName: String,
        country: String,
        regionName: String? = null,
        profileId: String? = null,
        tmdbFilms: List<Title> = emptyList(),
        tmdbShows: List<Title> = emptyList(),
        sharedPrograms: List<SharedProgram> = emptyList(),
        sort: CatalogSort = CatalogSort.POPULAR,
        genre: CatalogGenre? = null,
        regionIcon: String? = null,
    ): CatalogSections {
        val cleanRegion = regionName?.trim()?.ifBlank { null }
        val cleanIcon = regionIcon?.trim()?.ifBlank { null }
        val appShared = sharedPrograms.filter { it.packageName == packageName && !it.isClip }.let { list ->
            if (sort == CatalogSort.NEW) list.sortedByDescending { it.releaseDate ?: it.year ?: "" } else list
        }
        val appendUnmatchedShared = genre == null && sort != CatalogSort.TOP_RATED
        val namedRows = if (appendUnmatchedShared) {
            buildNamedRows(
                packageName = packageName,
                serviceName = serviceName,
                country = country,
                regionName = cleanRegion,
                profileId = profileId,
                shared = appShared.filter { !it.rowName.isNullOrBlank() },
            )
        } else {
            emptyList()
        }
        val films = mergeRow(
            packageName = packageName,
            serviceName = serviceName,
            country = country,
            regionName = cleanRegion,
            profileId = profileId,
            regionIcon = cleanIcon,
            tmdbTitles = tmdbFilms,
            shared = appShared.filter { it.isMovie },
            isMovie = true,
            appendUnmatchedShared = appendUnmatchedShared,
        )
        val shows = mergeRow(
            packageName = packageName,
            serviceName = serviceName,
            country = country,
            regionName = cleanRegion,
            profileId = profileId,
            regionIcon = cleanIcon,
            tmdbTitles = tmdbShows,
            shared = appShared.filter { !it.isMovie },
            isMovie = false,
            appendUnmatchedShared = appendUnmatchedShared,
        )
        return CatalogSections(namedRows = namedRows, films = films, shows = shows)
    }

    private fun buildNamedRows(
        packageName: String,
        serviceName: String,
        country: String,
        regionName: String?,
        profileId: String?,
        shared: List<SharedProgram>,
    ): List<CatalogNamedRow> {
        val grouped = LinkedHashMap<String, MutableList<CatalogEntry>>()
        for (program in shared) {
            val rowName = program.rowName?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val list = grouped.getOrPut(rowName) { mutableListOf() }
            if (list.size >= MAX_PER_ROW) continue
            val kind = if (program.isMovie) "movie" else "tv"
            val slug = Search.words(program.title).joinToString("-")
            val sharedId = if (program.year != null) {
                "shared/$kind/$packageName/$slug/${program.year}"
            } else {
                "shared/$kind/$packageName/$slug"
            }
            list += CatalogEntry(
                title = Title(
                    id = sharedId,
                    name = program.title,
                    year = program.year,
                    art = program.art,
                ),
                option = WatchOption(
                    serviceName = serviceName,
                    packageName = packageName,
                    country = country,
                    included = program.included,
                    regionName = regionName,
                    profileId = profileId,
                    directLink = program.link,
                    owned = program.owned,
                ),
                stableKey = "row/$rowName/$sharedId",
            )
        }
        return grouped.entries.map { (name, entries) -> CatalogNamedRow(name, entries) }
    }

    private fun mergeRow(
        packageName: String,
        serviceName: String,
        country: String,
        regionName: String?,
        profileId: String?,
        regionIcon: String?,
        tmdbTitles: List<Title>,
        shared: List<SharedProgram>,
        isMovie: Boolean,
        appendUnmatchedShared: Boolean,
    ): List<CatalogEntry> {
        val entries = tmdbTitles.distinctBy { it.id }.take(MAX_PER_ROW).map { title ->
            CatalogEntry(
                title = title,
                option = WatchOption(
                    serviceName = serviceName,
                    packageName = packageName,
                    country = country,
                    included = true,
                    regionName = regionName,
                    profileId = profileId,
                    regionIcon = regionIcon,
                ),
            )
        }.toMutableList()

        val kind = if (isMovie) "movie" else "tv"
        for (program in shared) {
            val matchIndex = findMatchIndex(entries, program)
            if (matchIndex >= 0) {
                val current = entries[matchIndex]
                val updatedTitle = current.title.copy(
                    art = current.title.art ?: program.art,
                    year = current.title.year ?: program.year,
                )
                val nextLink = current.option.directLink ?: program.link
                val nextOwned = current.option.owned || program.owned
                val updatedOption = if (nextLink != current.option.directLink || nextOwned != current.option.owned) {
                    current.option.copy(directLink = nextLink, owned = nextOwned)
                } else {
                    current.option
                }
                entries[matchIndex] = CatalogEntry(updatedTitle, updatedOption)
            } else if (appendUnmatchedShared && program.rowName.isNullOrBlank() && entries.size < MAX_PER_ROW) {
                val slug = Search.words(program.title).joinToString("-")
                val sharedId = if (program.year != null) {
                    "shared/$kind/$packageName/$slug/${program.year}"
                } else {
                    "shared/$kind/$packageName/$slug"
                }
                entries += CatalogEntry(
                    title = Title(
                        id = sharedId,
                        name = program.title,
                        year = program.year,
                        art = program.art,
                    ),
                    option = WatchOption(
                        serviceName = serviceName,
                        packageName = packageName,
                        country = country,
                        included = program.included,
                        regionName = regionName,
                        profileId = profileId,
                        directLink = program.link,
                        regionIcon = regionIcon,
                        owned = program.owned,
                    ),
                )
            }
        }
        return entries
    }

    private fun findMatchIndex(entries: List<CatalogEntry>, program: SharedProgram): Int {
        val candidates = entries.indices.filter { Titles.sameName(entries[it].title.name, program.title) }
        return when {
            candidates.isEmpty() -> -1
            program.year != null -> {
                val exactYear = candidates.filter { entries[it].title.year == program.year }
                when {
                    exactYear.size == 1 -> exactYear.single()
                    exactYear.isEmpty() && candidates.size == 1 && entries[candidates.single()].title.year == null -> candidates.single()
                    else -> -1
                }
            }
            candidates.size == 1 -> candidates.single()
            else -> -1
        }
    }

    /**
     * Keeps every entry already [shown] in its place with its existing [CatalogEntry.stableKey]
     * when [incoming] discovery results arrive, enriching matching entries in place and appending
     * only new titles after them so nothing moves under the user's focus.
     */
    fun holdStill(shown: CatalogSections, incoming: CatalogSections): CatalogSections = CatalogSections(
        namedRows = holdStillNamedRows(shown.namedRows, incoming.namedRows),
        films = holdStillRow(shown.films, incoming.films),
        shows = holdStillRow(shown.shows, incoming.shows),
    )

    private fun holdStillNamedRows(
        shown: List<CatalogNamedRow>,
        incoming: List<CatalogNamedRow>,
    ): List<CatalogNamedRow> {
        if (shown.isEmpty()) return incoming
        val incomingByName = incoming.associateBy { it.name }
        val kept = shown.map { row ->
            val fresh = incomingByName[row.name]
            if (fresh != null) {
                row.copy(entries = holdStillRow(row.entries, fresh.entries))
            } else {
                row
            }
        }
        val keptNames = kept.mapTo(HashSet()) { it.name }
        val extra = incoming.filter { it.name !in keptNames }
        return kept + extra
    }

    private fun holdStillRow(shown: List<CatalogEntry>, incoming: List<CatalogEntry>): List<CatalogEntry> {
        if (shown.isEmpty()) return incoming
        val matchedIncoming = HashSet<Int>()
        val kept = shown.map { existing ->
            val matchIdx = findHoldStillMatch(existing.title, incoming, matchedIncoming)
            if (matchIdx != null) {
                matchedIncoming += matchIdx
                val fresh = incoming[matchIdx]
                existing.copy(
                    title = fresh.title.copy(
                        art = fresh.title.art ?: existing.title.art,
                        year = fresh.title.year ?: existing.title.year,
                    ),
                    option = fresh.option.copy(
                        directLink = existing.option.directLink ?: fresh.option.directLink,
                    ),
                    stableKey = existing.stableKey,
                )
            } else {
                existing
            }
        }
        val keptKeys = kept.mapTo(HashSet()) { it.stableKey }
        val extra = incoming.filterIndexed { idx, entry -> idx !in matchedIncoming && entry.stableKey !in keptKeys }
        return kept + extra.take(MAX_PER_ROW)
    }

    private fun findHoldStillMatch(existing: Title, incoming: List<CatalogEntry>, used: Set<Int>): Int? {
        val exactId = incoming.indices.firstOrNull { it !in used && incoming[it].title.id == existing.id }
        if (exactId != null) return exactId
        val candidates = incoming.indices.filter { it !in used && Titles.sameName(incoming[it].title.name, existing.name) }
        return when {
            candidates.isEmpty() -> null
            existing.year != null -> {
                val exactYear = candidates.filter { incoming[it].title.year == existing.year }
                when {
                    exactYear.size == 1 -> exactYear.single()
                    exactYear.isEmpty() && candidates.size == 1 && incoming[candidates.single()].title.year == null -> candidates.single()
                    else -> null
                }
            }
            candidates.size == 1 -> candidates.single()
            else -> null
        }
    }
}
