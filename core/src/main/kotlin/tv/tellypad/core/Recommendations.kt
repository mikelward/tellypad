package tv.tellypad.core

import kotlinx.serialization.Serializable

/** One recommended film or show on Home's Recommendations row. */
@Serializable
data class RecommendedTitle(
    /** Stable key for Compose and focus restoration (for example `rec/shared/movie/...` or `rec/tmdb/tv/123`). */
    val key: String,
    val title: String,
    val packageName: String,
    val serviceName: String,
    val art: String? = null,
    val directLink: String? = null,
    val year: String? = null,
    val rowName: String? = null,
    val profileId: String? = null,
    val regionCountry: String? = null,
    val regionName: String? = null,
    val regionIcon: String? = null,
    /** TMDB ID (such as `tv/123`) when the recommendation came from TMDB. */
    val tmdbId: String? = null,
    /** Wikidata QID from TMDB `external_ids` for direct-link lookup on open, if known. */
    val wikidataId: String? = null,
)

/**
 * Pure-Kotlin builder for Home's single scrolling Recommendations row.
 *
 * Combines on-device `PreviewPrograms` rows shared by installed apps with optional opt-in TMDB
 * recommendations seeded from Followed series and filtered to Your services.
 */
object Recommendations {
    const val MAX_ITEMS = 20

    /** Refresh TMDB recommendations at most once every six hours, matching Followed series. */
    const val TMDB_REFRESH_MILLIS = 6L * 60 * 60 * 1000

    /** Cap the number of followed series queried per refresh to keep TMDB traffic modest. */
    const val MAX_TMDB_SEEDS = 5

    /** Cap the number of TMDB recommendation candidates whose details/providers we look up. */
    const val MAX_TMDB_CANDIDATES = 15

    fun needsTmdbRefresh(checkedAtMillis: Long, nowMillis: Long): Boolean =
        checkedAtMillis == 0L || nowMillis - checkedAtMillis >= TMDB_REFRESH_MILLIS

    /** Normalized cache key for a Continue watching title used to remember its resolved TMDB ID. */
    fun watchingSeedKey(title: String): String = Search.words(title).joinToString(" ")

    /**
     * Picks the best TMDB ID for a Continue watching [item] from TMDB [results], requiring a
     * normalized title match and preferring TV series when [item] is marked as a new/next episode.
     */
    fun matchWatchingSeed(item: WatchItem, results: List<Title>): String? {
        val exact = results.filter { Titles.sameName(it.name, item.title) }
        if (exact.isEmpty()) return null
        val preferred = if (item.isNew) {
            exact.firstOrNull { it.id.startsWith("tv/") } ?: exact.first()
        } else {
            exact.first()
        }
        return preferred.id
    }

    /**
     * Ranks raw TMDB recommendation lists returned for multiple seeds (followed series and
     * Continue watching), falling back to [trending] when seeds don't fill [limit]. Excludes
     * already-followed series, [excludedIds] (such as Continue watching seeds), and titles in
     * [watching].
     */
    fun selectTmdbCandidates(
        perSeed: List<List<Title>>,
        followedIds: Set<String>,
        watching: List<WatchItem> = emptyList(),
        trending: List<Title> = emptyList(),
        excludedIds: Set<String> = emptySet(),
        limit: Int = MAX_TMDB_CANDIDATES,
    ): List<Title> {
        if (limit <= 0) return emptyList()
        val skipIds = if (excludedIds.isEmpty()) followedIds else followedIds + excludedIds
        val counts = LinkedHashMap<String, Int>()
        val byId = LinkedHashMap<String, Title>()
        for (list in perSeed) {
            val seenInSeed = HashSet<String>()
            for (title in list) {
                if (title.id in skipIds || !seenInSeed.add(title.id)) continue
                if (watching.any { Titles.sameName(it.title, title.name) }) continue
                counts[title.id] = (counts[title.id] ?: 0) + 1
                byId.putIfAbsent(title.id, title)
            }
        }
        val ranked = byId.values
            .sortedWith(
                compareByDescending<Title> { counts[it.id] ?: 0 }
                    .thenByDescending { it.popularity }
                    .thenByDescending { it.score ?: 0.0 },
            )
            .take(limit)
            .toMutableList()
        if (ranked.size < limit && trending.isNotEmpty()) {
            val pickedIds = ranked.mapTo(HashSet()) { it.id }
            for (title in trending) {
                if (ranked.size >= limit) break
                if (title.id in skipIds || !pickedIds.add(title.id)) continue
                if (watching.any { Titles.sameName(it.title, title.name) }) continue
                ranked += title
            }
        }
        return ranked
    }

    /** Stable identifier stored when a user hides a recommendation from Home. */
    fun hideKey(item: RecommendedTitle): String = item.tmdbId ?: item.key

    /**
     * Converts detailed TMDB recommendation candidates into [RecommendedTitle]s, keeping only titles
     * included on at least one of the user's installed services in [watchable].
     */
    fun fromTmdbCandidates(
        detailed: List<Title>,
        followedIds: Set<String>,
        watching: List<WatchItem>,
        watchable: Watchable,
        hiddenIds: Set<String> = emptySet(),
        limit: Int = MAX_ITEMS,
    ): List<RecommendedTitle> {
        if (detailed.isEmpty() || limit <= 0) return emptyList()
        val seenIds = HashSet<String>()
        val out = ArrayList<RecommendedTitle>(minOf(detailed.size, limit))
        for (title in detailed) {
            if (out.size >= limit) break
            if (title.id in followedIds || title.id in hiddenIds || !seenIds.add(title.id)) continue
            if (watching.any { Titles.sameName(it.title, title.name) }) continue
            val option = Titles.options(title, watchable).firstOrNull { it.included } ?: continue
            out += RecommendedTitle(
                key = "rec/tmdb/${title.id}",
                title = title.name,
                packageName = option.packageName,
                serviceName = option.serviceName,
                art = title.art,
                year = title.year,
                profileId = option.profileId,
                regionCountry = option.country.ifBlank { null },
                regionName = option.regionName,
                regionIcon = option.regionIcon,
                tmdbId = title.id,
                wikidataId = title.details?.wikidataId,
            )
        }
        return out
    }

    /**
     * Blends on-device [local] recommendations and opt-in [tmdb] recommendations into one single
     * scrolling row, keeping [local] items (which carry direct links from the apps) first and
     * deduplicating any TMDB item that shares a name (and compatible year) with a local item or
     * is already in [watching] or [hiddenIds].
     */
    fun blend(
        local: List<RecommendedTitle>,
        tmdb: List<RecommendedTitle>,
        watching: List<WatchItem> = emptyList(),
        allowedTmdbPackages: Set<String>? = null,
        followedIds: Set<String> = emptySet(),
        followedSeries: List<FollowedSeries> = emptyList(),
        hiddenIds: Set<String> = emptySet(),
        watchable: Watchable? = null,
        limit: Int = MAX_ITEMS,
    ): List<RecommendedTitle> {
        if (limit <= 0) return emptyList()
        val allFollowedIds = if (followedSeries.isEmpty()) {
            followedIds
        } else {
            followedIds + followedSeries.map { it.tmdbId }
        }
        fun isFollowed(item: RecommendedTitle): Boolean {
            val id = item.tmdbId
            if (id != null) return id in allFollowedIds
            return followedSeries.any { Titles.sameName(it.name, item.title) }
        }
        fun isHidden(item: RecommendedTitle): Boolean =
            hiddenIds.isNotEmpty() && (hideKey(item) in hiddenIds || item.key in hiddenIds)
        val keptLocal = local.filter { item ->
            !isFollowed(item) && !isHidden(item) && watching.none { Titles.sameName(it.title, item.title) }
        }
        val keptTmdb = ArrayList<RecommendedTitle>(tmdb.size)
        for (item in tmdb) {
            if (isFollowed(item) || isHidden(item)) continue
            if (allowedTmdbPackages != null && item.packageName !in allowedTmdbPackages) continue
            if (watchable != null && !matchesWatchableRegion(item, watchable)) continue
            if (watching.any { Titles.sameName(it.title, item.title) }) continue
            val dupOfLocal = keptLocal.any { existing ->
                Titles.sameName(existing.title, item.title) &&
                    (existing.year == null || item.year == null || existing.year == item.year)
            }
            val dupOfTmdb = keptTmdb.any { existing ->
                Titles.sameName(existing.title, item.title) &&
                    (existing.year == null || item.year == null || existing.year == item.year)
            }
            if (!dupOfLocal && !dupOfTmdb) {
                keptTmdb += item
            }
        }
        val result = ArrayList<RecommendedTitle>(minOf(keptLocal.size + keptTmdb.size, limit))
        var i = 0
        var j = 0
        while (result.size < limit && (i < keptLocal.size || j < keptTmdb.size)) {
            if (i < keptLocal.size) {
                result += keptLocal[i++]
            }
            if (result.size < limit && j < keptTmdb.size) {
                result += keptTmdb[j++]
            }
        }
        return result
    }

    private fun matchesWatchableRegion(item: RecommendedTitle, watchable: Watchable): Boolean {
        val mapped = watchable.appRegions[item.packageName].orEmpty().filter { it.country.isNotBlank() }
        return if (mapped.isEmpty()) {
            item.profileId == null && (item.regionCountry == null || item.regionCountry == watchable.home)
        } else {
            mapped.any { it.profileId == item.profileId && (item.regionCountry == null || it.country == item.regionCountry) }
        }
    }
}
