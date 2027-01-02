package tv.tellypad.core

import kotlinx.serialization.Serializable
import java.util.IdentityHashMap
import java.util.Optional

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
    /** True when the app marked this title as already purchased (`AVAILABILITY_PURCHASED`). */
    val owned: Boolean = false,
    /** Matching local `PreviewPrograms` keys absorbed when blending with TMDB, so hiding suppresses both. */
    val aliasKeys: List<String> = emptyList(),
    /** Creator or channel name from `PreviewPrograms.COLUMN_AUTHOR`, when present. */
    val author: String? = null,
    /** True when this video recommendation is a Short. */
    val isShort: Boolean = false,
)

/**
 * Pure-Kotlin builder for Home's Movies and Shows recommendation rows.
 *
 * Combines on-device `PreviewPrograms` rows shared by installed apps with optional opt-in TMDB
 * recommendations seeded from Followed series, Continue watching, and Watch later, filtered to
 * Your services.
 */
object Recommendations {
    const val MAX_ITEMS = 100

    /** Maximum TMDB recommendations fetched on an initial refresh per kind (Movies or Shows). */
    const val MAX_ITEMS_PER_KIND = 20

    /** Maximum TMDB recommendations kept cached on disk per kind after loading more while scrolling. */
    const val MAX_CACHED_PER_KIND = 60

    /** Number of new TMDB recommendations to load per scroll-triggered batch. */
    const val LOAD_MORE_BATCH = 15

    /** Trigger loading more Shows or Movies when focus is within this many cards of the end. */
    const val LOAD_MORE_THRESHOLD = 6

    /** Refresh TMDB recommendations at most once every six hours, matching Followed series. */
    const val TMDB_REFRESH_MILLIS = 6L * 60 * 60 * 1000

    /** Cap the number of seeds queried per kind per refresh to keep TMDB traffic modest. */
    const val MAX_TMDB_SEEDS = 5

    /** Cap the number of TMDB recommendation candidates whose details/providers we look up. */
    const val MAX_TMDB_CANDIDATES = 24

    /** Cap the number of TMDB candidates looked up per kind (Movies or Shows). */
    const val MAX_TMDB_CANDIDATES_PER_KIND = 24

    /** Cap non-owned on-device PreviewPrograms items per app per kind so one noisy app doesn't dominate. */
    const val MAX_LOCAL_PER_APP = 10

    fun needsTmdbRefresh(checkedAtMillis: Long, nowMillis: Long): Boolean =
        checkedAtMillis == 0L || nowMillis - checkedAtMillis >= TMDB_REFRESH_MILLIS

    /** True when [focusedIndex] is within [threshold] items of the end of a [totalCount]-item list. */
    fun shouldLoadMore(
        focusedIndex: Int,
        totalCount: Int,
        threshold: Int = LOAD_MORE_THRESHOLD,
    ): Boolean = totalCount > 0 && focusedIndex >= 0 && totalCount - 1 - focusedIndex <= threshold

    /**
     * Appends [incoming] recommendations after [existing], skipping any already present by [hideKey],
     * [RecommendedTitle.key], or normalized title within the same kind, and skipping [excludedKeys].
     * Preserves the exact order of [existing] so nothing already on screen moves.
     */
    fun appendUnique(
        existing: List<RecommendedTitle>,
        incoming: List<RecommendedTitle>,
        excludedKeys: Set<String> = emptySet(),
    ): List<RecommendedTitle> {
        if (incoming.isEmpty()) return existing
        val seenKeys = HashSet<String>(existing.size * 2)
        val seenNames = HashSet<Pair<Boolean, List<String>>>(existing.size)
        for (item in existing) {
            seenKeys += item.key
            seenKeys += hideKey(item)
            seenKeys += item.aliasKeys
            if (!isVideo(item)) {
                seenNames += isMovie(item) to Search.words(item.title)
            }
        }
        val added = ArrayList<RecommendedTitle>(incoming.size)
        for (item in incoming) {
            val hKey = hideKey(item)
            if (item.key in excludedKeys || hKey in excludedKeys) continue
            if (item.key in seenKeys || hKey in seenKeys) continue
            val nameKey = if (!isVideo(item)) isMovie(item) to Search.words(item.title) else null
            if (nameKey != null && nameKey in seenNames) continue
            seenKeys += item.key
            seenKeys += hKey
            seenKeys += item.aliasKeys
            if (nameKey != null) seenNames += nameKey
            added += item
        }
        return if (added.isEmpty()) existing else existing + added
    }

    /** Normalized cache key for a Continue watching title used to remember its resolved TMDB ID. */
    fun watchingSeedKey(title: String): String = Search.words(title).joinToString(" ")

    /**
     * Picks the best TMDB ID for a Continue watching [item] from TMDB [results], requiring a
     * normalized title match and preferring TV series when [item] is marked as a new/next episode.
     */
    fun matchWatchingSeed(item: WatchItem, results: List<Title>): String? {
        val exact = results.filter { Titles.sameName(it.name, item.title) }
        if (exact.isEmpty()) return null
        val preferred = when {
            item.isMovie == true -> exact.firstOrNull { it.id.startsWith("movie/") } ?: exact.first()
            item.isMovie == false || item.isNew -> exact.firstOrNull { it.id.startsWith("tv/") } ?: exact.first()
            else -> exact.first()
        }
        return preferred.id
    }

    /**
     * Ranks raw TMDB recommendation lists returned for multiple seeds (followed series, Continue
     * watching, and Watch later), falling back to [trending] when seeds don't fill [limit]. Excludes
     * already-followed series, [excludedIds] (such as seed IDs), and titles in [watching].
     */
    fun selectTmdbCandidates(
        perSeed: List<List<Title>>,
        followedIds: Set<String>,
        watching: List<WatchItem> = emptyList(),
        trending: List<Title> = emptyList(),
        excludedIds: Set<String> = emptySet(),
        limit: Int = MAX_TMDB_CANDIDATES,
        ageRange: ProfileAgeRange = ProfileAgeRange.ALL,
    ): List<Title> {
        if (limit <= 0) return emptyList()
        val skipIds = if (excludedIds.isEmpty()) followedIds else followedIds + excludedIds
        val counts = LinkedHashMap<String, Int>()
        val byId = LinkedHashMap<String, Title>()
        for (list in perSeed) {
            val seenInSeed = HashSet<String>()
            for (title in list) {
                if (title.id in skipIds || !seenInSeed.add(title.id)) continue
                if (!AgeRatings.allowsCandidate(title, ageRange)) continue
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
                if (!AgeRatings.allowsCandidate(title, ageRange)) continue
                if (watching.any { Titles.sameName(it.title, title.name) }) continue
                ranked += title
            }
        }
        return ranked
    }

    /** Stable identifier stored when a user hides a recommendation from Home. */
    fun hideKey(item: RecommendedTitle): String = item.tmdbId ?: item.key

    /** All identifiers to store when hiding [item], including any absorbed local `PreviewPrograms` keys. */
    fun hideKeys(item: RecommendedTitle): Set<String> = buildSet {
        add(hideKey(item))
        addAll(item.aliasKeys)
    }

    /** True for movie recommendations (from TMDB or on-device PreviewPrograms), false for TV shows or videos. */
    fun isMovie(item: RecommendedTitle): Boolean =
        item.tmdbId?.startsWith("movie/") == true || item.key.startsWith("rec/shared/movie/")

    /** True for video recommendations (such as YouTube `TYPE_CLIP` rows from Android TV `PreviewPrograms`). */
    fun isVideo(item: RecommendedTitle): Boolean =
        item.key.startsWith("rec/shared/video/") || YouTubeVideos.isYouTubePackage(item.packageName)

    /**
     * Converts on-device [PreviewPrograms] rows into [RecommendedTitle]s for Home, keeping only
     * included or purchased rows from installed apps in [allowedServicePackages] (when known).
     * Purchased items come first; remaining items are ranked by metadata quality (artwork, direct
     * link, release year, non-episode) and interleaved round-robin across apps with a per-app cap
     * so one noisy app doesn't flood Home.
     */
    fun fromSharedPrograms(
        programs: List<SharedProgram>,
        appNames: Map<String, String>,
        appRegions: Map<String, List<AppRegion>> = emptyMap(),
        allowedServicePackages: Set<String>? = null,
        maxPerApp: Int? = null,
    ): List<RecommendedTitle> {
        if (programs.isEmpty()) return emptyList()
        val eligible = programs.filter { program ->
            (program.included || program.owned) &&
                program.packageName in appNames &&
                (
                    allowedServicePackages == null ||
                        Services.forPackage(program.packageName) == null ||
                        program.packageName in allowedServicePackages
                    )
        }
        if (eligible.isEmpty()) return emptyList()

        fun toRecommended(program: SharedProgram): RecommendedTitle {
            val kind = when {
                program.isClip -> "video"
                program.isMovie -> "movie"
                else -> "tv"
            }
            val clipId = if (program.isClip) {
                SharedCatalog.clipIdentity(program.packageName, program.link, program.art)
            } else {
                null
            }
            val slug = Search.words(program.title).joinToString("-")
            val key = when {
                clipId != null -> "rec/shared/video/${program.packageName}/$clipId"
                program.year != null -> "rec/shared/$kind/${program.packageName}/$slug/${program.year}"
                else -> "rec/shared/$kind/${program.packageName}/$slug"
            }
            val region = appRegions[program.packageName]?.singleOrNull()
            return RecommendedTitle(
                key = key,
                title = program.title,
                packageName = program.packageName,
                serviceName = appNames[program.packageName] ?: program.packageName,
                art = program.art,
                directLink = program.link,
                year = program.year,
                rowName = program.rowName,
                profileId = region?.profileId,
                regionCountry = region?.country?.ifBlank { null },
                regionName = region?.name?.ifBlank { null },
                regionIcon = region?.icon?.trim()?.ifEmpty { null },
                owned = program.owned,
                author = program.author,
                isShort = program.isShort,
            )
        }

        fun qualityScore(program: SharedProgram): Int =
            (if (!program.art.isNullOrBlank()) 2 else 0) +
                (if (!program.link.isNullOrBlank()) 2 else 0) +
                (if (!program.year.isNullOrBlank()) 1 else 0) +
                (if (!program.isEpisode) 1 else 0)

        fun rankKind(items: List<SharedProgram>): List<RecommendedTitle> {
            val (owned, regular) = items.partition { it.owned }
            val rankedOwned = owned.sortedByDescending(::qualityScore).map(::toRecommended)
            if (regular.isEmpty() || (maxPerApp != null && maxPerApp <= 0)) return rankedOwned
            val byApp = regular.groupBy { it.packageName }
                .values
                .map { appItems ->
                    val sorted = appItems.sortedByDescending(::qualityScore)
                    (if (maxPerApp != null) sorted.take(maxPerApp) else sorted).iterator()
                }
            val interleaved = ArrayList<RecommendedTitle>(regular.size)
            var progressed = true
            while (progressed) {
                progressed = false
                for (iter in byApp) {
                    if (iter.hasNext()) {
                        interleaved += toRecommended(iter.next())
                        progressed = true
                    }
                }
            }
            return rankedOwned + interleaved
        }

        val (videos, media) = eligible.partition { it.isClip }
        val (movies, shows) = media.partition { it.isMovie }
        return rankKind(shows) + rankKind(movies) + rankKind(videos)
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
        hiddenIds: Set<String> = emptySet(),
        limit: Int = MAX_ITEMS,
        ageRange: ProfileAgeRange = ProfileAgeRange.ALL,
    ): List<RecommendedTitle> {
        if (detailed.isEmpty() || limit <= 0) return emptyList()
        val seenIds = HashSet<String>()
        val out = ArrayList<RecommendedTitle>(minOf(detailed.size, limit))
        for (title in detailed) {
            if (out.size >= limit) break
            if (title.id in followedIds || title.id in hiddenIds || !seenIds.add(title.id)) continue
            if (!AgeRatings.allowsTitle(title, ageRange, preferredCountry = watchable.home)) continue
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
     * Blends on-device [local] recommendations and opt-in [tmdb] recommendations, ranking:
     * 1. Purchased (`owned = true`) titles first (whether from local rows or matched to TMDB).
     * 2. TMDB recommendations that also appear in an app's on-device row (boosted for relevance,
     *    inheriting the direct link when from the same app).
     * 3. Remaining TMDB recommendations.
     * 4. Remaining on-device [local] recommendations (ranked below TMDB).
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
        maxLocalPerApp: Int? = null,
    ): List<RecommendedTitle> {
        if (limit <= 0) return emptyList()
        val allFollowedIds = if (followedSeries.isEmpty()) {
            followedIds
        } else {
            followedIds + followedSeries.map { it.tmdbId }
        }
        // Every title is compared with many others, and getting its words is slow enough on a TV to hold Home up.
        val wordsByTitle = HashMap<String, List<String>>()
        fun wordsOf(title: String): List<String> = wordsByTitle.getOrPut(title) { Search.words(title) }
        val followedWords = followedSeries.mapTo(HashSet()) { wordsOf(it.name) }
        val watched = WatchedIndex(watching, ::wordsOf)
        fun videoIdOf(item: RecommendedTitle): String? =
            if (isVideo(item) && YouTubeVideos.isYouTubePackage(item.packageName)) {
                YouTubeVideos.extractVideoId(item.directLink) ?: YouTubeVideos.extractVideoId(item.art)
            } else {
                null
            }
        val clipIds = IdentityHashMap<RecommendedTitle, Optional<String>>()
        fun clipIdOf(item: RecommendedTitle): String? = clipIds.getOrPut(item) {
            Optional.ofNullable(if (isVideo(item)) SharedCatalog.clipIdentity(item.packageName, item.directLink, item.art) else null)
        }.orElse(null)
        fun isFollowed(item: RecommendedTitle): Boolean {
            val id = item.tmdbId
            if (id != null) return id in allFollowedIds
            if (isMovie(item) || isVideo(item)) return false
            return wordsOf(item.title) in followedWords
        }
        fun isHidden(item: RecommendedTitle): Boolean =
            hiddenIds.isNotEmpty() && (hideKey(item) in hiddenIds || item.key in hiddenIds)
        fun sameTitle(a: RecommendedTitle, b: RecommendedTitle): Boolean {
            if (isVideo(a) != isVideo(b)) return false
            if (isVideo(a)) {
                val idA = clipIdOf(a)
                val idB = clipIdOf(b)
                if (idA != null && idB != null) {
                    return if (YouTubeVideos.isYouTubePackage(a.packageName) && YouTubeVideos.isYouTubePackage(b.packageName)) {
                        idA == idB
                    } else {
                        a.packageName == b.packageName && idA == idB
                    }
                }
            }
            return wordsOf(a.title) == wordsOf(b.title) &&
                isMovie(a) == isMovie(b) &&
                (a.year == null || b.year == null || a.year == b.year)
        }
        fun isWatching(item: RecommendedTitle): Boolean {
            val vid = videoIdOf(item)
            if (vid != null) return watched.hasVideo(vid, item.title)
            if (isVideo(item)) return watched.hasClip(item.packageName, clipIdOf(item), item.title)
            return watched.hasTitle(item.title)
        }

        val keptLocal = local.filter { item ->
            !isFollowed(item) && !isHidden(item) && !isWatching(item)
        }
        val consumedLocal = HashSet<Int>()
        val ownedMerged = mutableListOf<RecommendedTitle>()
        val boostedTmdb = mutableListOf<RecommendedTitle>()
        val plainTmdb = mutableListOf<RecommendedTitle>()
        val seenTmdb = mutableListOf<RecommendedTitle>()

        for (item in tmdb) {
            if (isFollowed(item) || isHidden(item)) continue
            if (allowedTmdbPackages != null && item.packageName !in allowedTmdbPackages) continue
            if (watchable != null && !matchesWatchableRegion(item, watchable)) continue
            if (watched.hasTitle(item.title)) continue
            if (seenTmdb.any { sameTitle(it, item) }) continue
            seenTmdb += item

            val matchingLocalIndices = keptLocal.indices.filter { idx -> sameTitle(keptLocal[idx], item) }
            if (matchingLocalIndices.isNotEmpty()) {
                matchingLocalIndices.forEach { consumedLocal += it }
                val matchedLocal = matchingLocalIndices.map { keptLocal[it] }
                val matchedKeys = matchedLocal.map { it.key }
                val bestLocal = matchedLocal.firstOrNull { it.owned }
                    ?: matchedLocal.firstOrNull { it.packageName == item.packageName }
                    ?: matchedLocal.first()
                val enriched = when {
                    bestLocal.owned -> item.copy(
                        packageName = bestLocal.packageName,
                        serviceName = bestLocal.serviceName,
                        directLink = bestLocal.directLink ?: item.directLink,
                        art = item.art ?: bestLocal.art,
                        profileId = bestLocal.profileId,
                        regionCountry = bestLocal.regionCountry,
                        regionName = bestLocal.regionName,
                        regionIcon = bestLocal.regionIcon,
                        owned = true,
                        aliasKeys = (item.aliasKeys + matchedKeys).distinct(),
                    )
                    bestLocal.packageName == item.packageName -> item.copy(
                        directLink = item.directLink ?: bestLocal.directLink,
                        art = item.art ?: bestLocal.art,
                        aliasKeys = (item.aliasKeys + matchedKeys).distinct(),
                    )
                    else -> item.copy(aliasKeys = (item.aliasKeys + matchedKeys).distinct())
                }
                if (enriched.owned) {
                    ownedMerged += enriched
                } else {
                    boostedTmdb += enriched
                }
            } else if (item.owned) {
                ownedMerged += item
            } else {
                plainTmdb += item
            }
        }

        val remainingLocal = mutableListOf<RecommendedTitle>()
        for (idx in keptLocal.indices) {
            if (idx in consumedLocal) continue
            val candidate = keptLocal[idx]
            val dupIndex = remainingLocal.indexOfFirst { sameTitle(it, candidate) }
            if (dupIndex < 0) {
                remainingLocal += candidate
            } else {
                val existing = remainingLocal[dupIndex]
                val preferred = if (!existing.owned && candidate.owned) candidate else existing
                val absorbed = if (preferred === candidate) existing else candidate
                val mergedAliases = (preferred.aliasKeys + absorbed.key + absorbed.aliasKeys)
                    .filterNot { it == preferred.key }
                    .distinct()
                remainingLocal[dupIndex] = preferred.copy(
                    art = preferred.art ?: absorbed.art,
                    year = preferred.year ?: absorbed.year,
                    aliasKeys = mergedAliases,
                )
            }
        }
        val (ownedLocal, rawPlainLocal) = remainingLocal.partition { it.owned }
        val plainLocal = if (maxLocalPerApp == null) {
            rawPlainLocal
        } else if (maxLocalPerApp <= 0) {
            emptyList()
        } else {
            val perApp = HashMap<String, Int>()
            rawPlainLocal.filter { item ->
                val count = perApp[item.packageName] ?: 0
                if (count < maxLocalPerApp) {
                    perApp[item.packageName] = count + 1
                    true
                } else {
                    false
                }
            }
        }

        return buildList(minOf(ownedMerged.size + ownedLocal.size + boostedTmdb.size + plainTmdb.size + plainLocal.size, limit)) {
            addAll(ownedMerged)
            addAll(ownedLocal)
            addAll(boostedTmdb)
            addAll(plainTmdb)
            addAll(plainLocal)
        }.take(limit)
    }

    /** What's in [watching], looked up rather than gone through for each recommendation. */
    private class WatchedIndex(watching: List<WatchItem>, private val wordsOf: (String) -> List<String>) {
        private val titles = watching.mapTo(HashSet()) { wordsOf(it.title) }
        private val videoIds = HashSet<String>()
        private val titlesWithoutVideoId = HashSet<List<String>>()
        private val packageTitles = HashSet<Pair<String, List<String>>>()
        private val clipIds = HashSet<Pair<String, String>>()
        private val packageTitlesWithoutClipId = HashSet<Pair<String, List<String>>>()

        init {
            for (item in watching) {
                val words = wordsOf(item.title)
                YouTubeVideos.idOf(item)?.let(videoIds::add) ?: titlesWithoutVideoId.add(words)
                packageTitles += item.packageName to words
                val clipId = SharedCatalog.clipIdentity(item.packageName, item.link, item.art)
                if (clipId != null) clipIds += item.packageName to clipId else packageTitlesWithoutClipId += item.packageName to words
            }
        }

        fun hasTitle(title: String): Boolean = wordsOf(title) in titles

        /** By ID where both have one, or else by title. */
        fun hasVideo(id: String, title: String): Boolean = id in videoIds || wordsOf(title) in titlesWithoutVideoId

        /** As [hasVideo], within one app. */
        fun hasClip(packageName: String, id: String?, title: String): Boolean {
            val named = packageName to wordsOf(title)
            return if (id == null) named in packageTitles else (packageName to id) in clipIds || named in packageTitlesWithoutClipId
        }
    }

    /**
     * Filters and blends on-device clip recommendations for Home's Videos (and optional Shorts) row,
     * excluding videos already present in [uploads], [watchLater] (including finished saves),
     * [watching], [hiddenVideoIds], or [hiddenIds]. Matches by video ID whenever extractable
     * (ignoring title renames), preserves distinct videos that share a title, and restricts clips
     * with a known channel/author to at most one per channel when more than
     * [YouTubeChannels.ONE_PER_CHANNEL_THRESHOLD] total clips exist in a group.
     */
    fun blendVideos(
        local: List<RecommendedTitle>,
        watching: List<WatchItem> = emptyList(),
        uploads: List<FollowedYouTubeUpdate> = emptyList(),
        watchLater: List<LaterItem> = emptyList(),
        hiddenVideoIds: Set<String> = emptySet(),
        hiddenIds: Set<String> = emptySet(),
        watchable: Watchable? = null,
        limit: Int = MAX_ITEMS,
        maxLocalPerApp: Int? = MAX_ITEMS_PER_KIND,
        includeShorts: Boolean = true,
    ): List<RecommendedTitle> {
        if (local.isEmpty() || limit <= 0) return emptyList()
        val shownVideoIds = buildSet {
            addAll(hiddenVideoIds)
            uploads.forEach { add(it.video.id) }
            watchLater.forEach { item ->
                item.youTubeId?.let(::add)
                item.watching?.let(YouTubeVideos::idOf)?.let(::add)
            }
            watching.forEach { item ->
                YouTubeVideos.idOf(item)?.let(::add)
            }
        }
        val shownUploadTitles by lazy { uploads.mapTo(HashSet()) { Search.words(it.video.title) } }
        val filtered = local.filter { rec ->
            if (rec.isShort && !includeShorts) return@filter false
            if (!YouTubeVideos.isYouTubePackage(rec.packageName)) return@filter true
            val vid = YouTubeVideos.extractVideoId(rec.directLink) ?: YouTubeVideos.extractVideoId(rec.art)
            if (vid != null) {
                vid !in shownVideoIds
            } else {
                Search.words(rec.title) !in shownUploadTitles
            }
        }
        val blended = blend(
            local = filtered,
            tmdb = emptyList(),
            watching = watching,
            hiddenIds = hiddenIds,
            watchable = watchable,
            limit = Int.MAX_VALUE,
            maxLocalPerApp = null,
        )
        val diversified = capOnePerChannelIfMany(blended)
        val cappedPerApp = when {
            maxLocalPerApp == null -> diversified
            maxLocalPerApp <= 0 -> diversified.filter { it.owned }
            else -> {
                val perApp = HashMap<String, Int>()
                diversified.filter { item ->
                    if (item.owned) return@filter true
                    val count = perApp[item.packageName] ?: 0
                    if (count < maxLocalPerApp) {
                        perApp[item.packageName] = count + 1
                        true
                    } else {
                        false
                    }
                }
            }
        }
        return cappedPerApp.take(limit)
    }

    /**
     * When more than [threshold] clips exist, restricts clips with a known channel ([RecommendedTitle.author])
     * to at most one per `(packageName, author)`. If fewer than [threshold] survive that pass, fills
     * up to [threshold] from remaining clips so sparse rows don't shrink below [threshold].
     */
    private fun capOnePerChannelIfMany(
        items: List<RecommendedTitle>,
        threshold: Int = YouTubeChannels.ONE_PER_CHANNEL_THRESHOLD,
    ): List<RecommendedTitle> {
        if (items.size <= threshold) return items
        val seenChannels = HashSet<Pair<String, String>>()
        val pass1 = ArrayList<RecommendedTitle>(items.size)
        val overflow = ArrayList<RecommendedTitle>()
        for (item in items) {
            val authorKey = item.author?.trim()?.lowercase()?.ifEmpty { null }
            if (authorKey == null || seenChannels.add(item.packageName to authorKey)) {
                pass1 += item
            } else {
                overflow += item
            }
        }
        return if (pass1.size >= threshold || overflow.isEmpty()) {
            pass1
        } else {
            pass1 + overflow.take(threshold - pass1.size)
        }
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
