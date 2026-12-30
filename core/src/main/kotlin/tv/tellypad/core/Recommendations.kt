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

    /**
     * Builds Home recommendations from on-device [programs] shared by installed apps:
     * - Keeps only installed apps in [appNames] that are enabled in [allowedServicePackages]
     *   (or outside the known-services list), and only included (non-paid) rows.
     * - Excludes titles already in [watching] (Continue watching).
     * - Deduplicates same-title entries across apps, preferring items with artwork, a direct link,
     *   and a higher-ranked app in [appOrder].
     * - Interleaves round-robin across apps (ordered by [appOrder]) so one app does not dominate
     *   the row, preferring items with artwork within each app.
     */
    fun fromSharedCatalog(
        programs: List<SharedProgram>,
        watching: List<WatchItem>,
        appNames: Map<String, String>,
        allowedServicePackages: Set<String>? = null,
        appOrder: List<String> = emptyList(),
        appRegions: Map<String, List<AppRegion>> = emptyMap(),
        limit: Int = MAX_ITEMS,
    ): List<RecommendedTitle> {
        if (programs.isEmpty() || limit <= 0) return emptyList()
        val rankByPkg = appOrder.withIndex().associate { (index, pkg) -> pkg to index }
        fun rank(pkg: String): Int = rankByPkg[pkg] ?: appOrder.size

        val eligible = programs.filter { program ->
            program.included &&
                program.packageName in appNames &&
                (
                    allowedServicePackages == null ||
                        Services.forPackage(program.packageName) == null ||
                        program.packageName in allowedServicePackages
                    ) &&
                watching.none { Titles.sameName(it.title, program.title) }
        }
        if (eligible.isEmpty()) return emptyList()

        // Deduplicate across apps by normalized title words, media kind, and year.
        val deduped = LinkedHashMap<List<Any?>, SharedProgram>()
        for (program in eligible) {
            val words = Search.words(program.title)
            if (words.isEmpty()) continue
            val dedupKey = listOf(words, program.isMovie, program.year)
            val existing = deduped[dedupKey]
            if (existing == null || isBetterDuplicate(program, existing, ::rank)) {
                deduped[dedupKey] = program
            }
        }

        // Group by app, keeping apps in user order (dock/most-used first) and items with art first.
        val byApp = deduped.values
            .groupBy { it.packageName }
            .entries
            .sortedWith(compareBy<Map.Entry<String, List<SharedProgram>>>({ rank(it.key) }, { appNames[it.key].orEmpty() }))
            .map { (_, items) ->
                items.sortedBy { it.art == null }.toMutableList()
            }

        // Round-robin across apps so one chatty app doesn't crowd out the rest.
        val interleaved = ArrayList<SharedProgram>(minOf(deduped.size, limit))
        var round = 0
        while (interleaved.size < limit) {
            var added = false
            for (bucket in byApp) {
                if (round < bucket.size) {
                    interleaved += bucket[round]
                    added = true
                    if (interleaved.size >= limit) break
                }
            }
            if (!added) break
            round++
        }

        return interleaved.map { program ->
            val slug = Search.words(program.title).joinToString("-")
            val kind = if (program.isMovie) "movie" else "tv"
            val key = if (program.year != null) {
                "rec/shared/$kind/${program.packageName}/$slug/${program.year}"
            } else {
                "rec/shared/$kind/${program.packageName}/$slug"
            }
            val region = appRegions[program.packageName]?.singleOrNull()
            RecommendedTitle(
                key = key,
                title = program.title,
                packageName = program.packageName,
                serviceName = appNames.getValue(program.packageName),
                art = program.art,
                directLink = program.link,
                year = program.year,
                rowName = program.rowName,
                profileId = region?.profileId,
                regionCountry = region?.country?.ifBlank { null },
                regionName = region?.name?.ifBlank { null },
                regionIcon = region?.icon?.trim()?.ifEmpty { null },
            )
        }
    }

    /**
     * Ranks raw TMDB recommendation lists returned for multiple followed series:
     * excludes already-followed series and titles in [watching], counts how many seeds suggested
     * each title, and sorts by seed-overlap count descending, then popularity and viewer score.
     */
    fun selectTmdbCandidates(
        perSeed: List<List<Title>>,
        followedIds: Set<String>,
        watching: List<WatchItem> = emptyList(),
        limit: Int = MAX_TMDB_CANDIDATES,
    ): List<Title> {
        if (perSeed.isEmpty() || limit <= 0) return emptyList()
        val counts = LinkedHashMap<String, Int>()
        val byId = LinkedHashMap<String, Title>()
        for (list in perSeed) {
            val seenInSeed = HashSet<String>()
            for (title in list) {
                if (title.id in followedIds || !seenInSeed.add(title.id)) continue
                if (watching.any { Titles.sameName(it.title, title.name) }) continue
                counts[title.id] = (counts[title.id] ?: 0) + 1
                byId.putIfAbsent(title.id, title)
            }
        }
        return byId.values
            .sortedWith(
                compareByDescending<Title> { counts[it.id] ?: 0 }
                    .thenByDescending { it.popularity }
                    .thenByDescending { it.score ?: 0.0 },
            )
            .take(limit)
    }

    /**
     * Converts detailed TMDB recommendation candidates into [RecommendedTitle]s, keeping only titles
     * included on at least one of the user's installed services in [watchable].
     */
    fun fromTmdbCandidates(
        detailed: List<Title>,
        followedIds: Set<String>,
        watching: List<WatchItem>,
        watchable: Watchable,
        limit: Int = MAX_ITEMS,
    ): List<RecommendedTitle> {
        if (detailed.isEmpty() || limit <= 0) return emptyList()
        val seenIds = HashSet<String>()
        val out = ArrayList<RecommendedTitle>(minOf(detailed.size, limit))
        for (title in detailed) {
            if (out.size >= limit) break
            if (title.id in followedIds || !seenIds.add(title.id)) continue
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
     * is already in [watching].
     */
    fun blend(
        local: List<RecommendedTitle>,
        tmdb: List<RecommendedTitle>,
        watching: List<WatchItem> = emptyList(),
        allowedTmdbPackages: Set<String>? = null,
        followedIds: Set<String> = emptySet(),
        followedSeries: List<FollowedSeries> = emptyList(),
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
        val keptLocal = local.filter { item ->
            !isFollowed(item) && watching.none { Titles.sameName(it.title, item.title) }
        }
        val keptTmdb = ArrayList<RecommendedTitle>(tmdb.size)
        for (item in tmdb) {
            if (isFollowed(item)) continue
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

    private fun isBetterDuplicate(
        candidate: SharedProgram,
        existing: SharedProgram,
        rank: (String) -> Int,
    ): Boolean {
        val candidateHasArt = candidate.art != null
        val existingHasArt = existing.art != null
        if (candidateHasArt != existingHasArt) return candidateHasArt

        val candidateHasLink = candidate.link != null
        val existingHasLink = existing.link != null
        if (candidateHasLink != existingHasLink) return candidateHasLink

        return rank(candidate.packageName) < rank(existing.packageName)
    }
}
