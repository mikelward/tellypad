package tv.tellypad.core

/** What **Pick for me** picks: anything, or one kind of thing. */
enum class PickKind { ANYTHING, VIDEO, SHOW, MOVIE }

/** Where a pick came from. All but [SERVICES] are the user's own lists. */
enum class PickSource { UP_NEXT, WATCH_LATER, SERVICES }

/** Something **Pick for me** can suggest. */
data class Pick(
    val item: LaterItem,
    val source: PickSource,
    /** Null when it isn't known, so it's only ever picked for [PickKind.ANYTHING]. */
    val kind: PickKind?,
    /** TMDB's ID for it, if known. */
    val tmdbId: String? = item.tmdbId,
    /** How long it takes to watch, or what's left of it. Null when it isn't known. */
    val minutes: Int? = null,
    /** [minutes] is what's left. */
    val isTimeLeft: Boolean = false,
    val year: String? = null,
    val overview: String? = null,
) {
    /** Nothing is known to open it until TMDB says which service has it. See [Picks.withDetails]. */
    val needsService: Boolean get() = item.packageName == null && item.youTubeId == null

    fun isKind(wanted: PickKind): Boolean = wanted == PickKind.ANYTHING || kind == wanted

    fun isShorterThan(limit: Int?): Boolean = limit == null || (minutes != null && minutes < limit)

    /** Likely the same thing, wherever it's from. A film and a video about it can share a name. */
    internal val sameness: Pair<Boolean, List<String>> get() = (kind == PickKind.VIDEO) to Search.words(item.title)
}

/** Rules for **Pick for me**: the user's own lists first, then well-rated titles on their services. */
object Picks {
    /**
     * Everything the user has lined up that can be picked, each once. Games aren't: they're on when
     * they're on. Nor are episodes that aren't out yet, or anything in [watching], as the user has
     * already picked that.
     */
    fun own(
        watching: List<WatchItem>,
        following: List<FollowedUpdate>,
        videos: List<FollowedYouTubeUpdate>,
        recommendations: List<RecommendedTitle>,
        later: List<LaterItem>,
        /** TMDB IDs already looked up for Continue watching, by [Recommendations.watchingSeedKey]. */
        watchingIds: Map<String, String> = emptyMap(),
    ): List<Pick> {
        val underway = watching.map { pick(WatchLater.from(it), PickSource.UP_NEXT, watchingIds) }.toSet()
        val listed = listed(following, videos, recommendations, later, watchingIds)
        return (underway + listed).groupBy { it.sameness }.values
            .flatMap { sameName -> sameName.apart { it.kind }.flatMap { sameKind -> sameKind.apart { it.tmdbId } } }
            .filterNot { same -> same.any { it in underway } }
            .map(::merged)
    }

    private fun listed(
        following: List<FollowedUpdate>,
        videos: List<FollowedYouTubeUpdate>,
        recommendations: List<RecommendedTitle>,
        later: List<LaterItem>,
        watchingIds: Map<String, String>,
    ): List<Pick> = buildList {
        following.filter { it.kind == FollowedUpdate.Kind.NEW }.forEach { add(pick(WatchLater.from(it), PickSource.UP_NEXT)) }
        videos.forEach { add(pick(WatchLater.from(it.toYouTubeVideo()), PickSource.UP_NEXT)) }
        recommendations.forEach { add(pick(WatchLater.from(it), PickSource.UP_NEXT).copy(year = it.year)) }
        later.forEach { add(pick(it, PickSource.WATCH_LATER, watchingIds)) }
    }

    /** Things with one name, split where [known] says they differ. If it doesn't, they're taken to be the same. */
    private fun List<Pick>.apart(known: (Pick) -> Any?): Collection<List<Pick>> =
        if (mapNotNull(known).distinct().size > 1) groupBy(known).values else listOf(this)

    /** The first of [same], with what only the others know. */
    private fun merged(same: List<Pick>): Pick = same.first().copy(
        kind = same.firstNotNullOfOrNull { it.kind },
        tmdbId = same.firstNotNullOfOrNull { it.tmdbId },
        year = same.firstNotNullOfOrNull { it.year },
    )

    private fun pick(item: LaterItem, source: PickSource, watchingIds: Map<String, String> = emptyMap()): Pick {
        val watching = item.watching
        val isVideo = item.youTubeId != null || item.packageName?.let(YouTubeVideos::isYouTubePackage) == true
        val tmdbId = item.tmdbId ?: watching?.takeUnless { isVideo }?.let { watchingIds[Recommendations.watchingSeedKey(it.title)] }
        return Pick(
            item = item,
            source = source,
            kind = when {
                isVideo -> PickKind.VIDEO
                watching?.isMovie != null -> if (watching.isMovie) PickKind.MOVIE else PickKind.SHOW
                watching?.isNew == true -> PickKind.SHOW
                else -> tmdbId?.let(::kindOf)
            },
            tmdbId = tmdbId,
            minutes = watching?.let { it.minutesLeft ?: minutes(it.durationMillis) },
            isTimeLeft = watching?.minutesLeft != null,
        )
    }

    private fun minutes(millis: Long): Int? = if (millis <= 0) null else ((millis + 59_999) / 60_000).toInt()

    private fun kindOf(tmdbId: String): PickKind? = when {
        tmdbId.startsWith("movie/") -> PickKind.MOVIE
        tmdbId.startsWith("tv/") -> PickKind.SHOW
        else -> null
    }

    /**
     * [pick] with what [details] say of it: how long it is, what it's about, and what opens it if
     * nothing did. Null if none of the user's services has it.
     */
    fun withDetails(pick: Pick, details: TitleDetails, watchable: Watchable): Pick? {
        val id = pick.tmdbId ?: return pick
        val item = if (!pick.needsService) {
            pick.item.copy(wikidataId = pick.item.wikidataId ?: details.wikidataId)
        } else {
            val title = Title(id, pick.item.title, art = pick.item.art, details = details)
            val option = Titles.options(title, watchable).firstOrNull { it.included } ?: return null
            WatchLater.from(title, option).copy(savedAt = pick.item.savedAt)
        }
        return pick.copy(
            item = item,
            minutes = pick.minutes ?: details.runtimeMinutes,
            overview = pick.overview ?: details.overview,
        )
    }

    /** A title from the user's services, which nothing is known to open until [withDetails]. */
    fun fromServices(title: Title): Pick =
        pick(WatchLater.from(title, option = null), PickSource.SERVICES).copy(year = title.year, overview = title.overview)

    /** [titles] less what's in [own] or [watching], and what the user has saved, started, hidden or follows. */
    fun unseen(
        titles: List<Title>,
        own: List<Pick>,
        watching: List<WatchItem>,
        saved: List<LaterItem>,
        hiddenIds: Set<String>,
        followedIds: Set<String>,
    ): List<Title> {
        val names = (own + watching.map { pick(WatchLater.from(it), PickSource.UP_NEXT) }).mapTo(HashSet()) { it.sameness }
        val savedKeys = saved.mapTo(HashSet()) { it.key }
        return titles.filter {
            it.id !in hiddenIds && it.id !in followedIds && WatchLater.titleKey(it.id) !in savedKeys && (false to Search.words(it.name)) !in names
        }
    }

    /** The user's services by the country they open in, as TMDB lists each country's on its own. */
    fun servicesByCountry(watchable: Watchable): Map<String, Set<String>> = buildMap<String, MutableSet<String>> {
        watchable.packages.forEach { (service, packageName) ->
            val regions = watchable.appRegions[packageName].orEmpty().map { it.country }.filter { it.isNotBlank() }
            regions.ifEmpty { listOf(watchable.home) }.forEach { getOrPut(it) { mutableSetOf() } += service }
        }
    }
}
