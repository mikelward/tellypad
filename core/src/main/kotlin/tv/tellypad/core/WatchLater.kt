package tv.tellypad.core

import kotlinx.serialization.Serializable

/**
 * Something saved for later: put off from Home, or saved from Search. It keeps what it takes to draw
 * and open it, as where it came from may have dropped it by then.
 */
@Serializable
data class LaterItem(
    /** What it is, the same wherever it's saved from. See [WatchLater.key]. */
    val key: String,
    val title: String,
    /** Such as the episode, or the YouTube channel. */
    val detail: String? = null,
    val art: String? = null,
    /** The app that opens it, or null if none of the user's does. */
    val packageName: String? = null,
    val serviceName: String? = null,
    val link: String? = null,
    val profileId: String? = null,
    val regionCountry: String? = null,
    val regionName: String? = null,
    val regionIcon: String? = null,
    val tmdbId: String? = null,
    val wikidataId: String? = null,
    val youTubeId: String? = null,
    /** How it stood in Continue watching. */
    val watching: WatchItem? = null,
    val savedAt: Long = 0,
    /** Started, so it's off the list, but remembered so the row it came from doesn't show it again. */
    val done: Boolean = false,
) {
    val focusKey: String get() = "later:$key"

    /** None of the user's apps had it when it was saved. One may by now, so opening it looks again. */
    val needsSearch: Boolean get() = packageName == null && youTubeId == null

    fun toYouTubeVideo(): YouTubeVideo? =
        youTubeId?.let { YouTubeVideo(id = it, title = title, channel = detail.orEmpty(), thumbnail = art) }

    /** As a card, and for opening it the way recommendations open. */
    fun toRecommendedTitle(): RecommendedTitle = RecommendedTitle(
        key = focusKey,
        title = title,
        packageName = packageName.orEmpty(),
        serviceName = listOfNotNull(detail, serviceName).joinToString(" · "),
        art = art,
        directLink = link,
        profileId = profileId,
        regionCountry = regionCountry,
        regionName = regionName,
        regionIcon = regionIcon,
        tmdbId = tmdbId,
        wikidataId = wikidataId,
    )
}

/** Rules for things saved for later. */
object WatchLater {
    const val MAX_ITEMS = 100

    /** How many each row on Home shows. The rest are on Watch later's own page. */
    const val MAX_UP_NEXT = 10

    /** How many started to remember. */
    const val MAX_DONE = 200

    fun key(item: WatchItem): String = "watching:${item.key}"
    fun key(update: FollowedUpdate): String = "episode:${update.series.tmdbId}:${update.episode.code}"
    fun key(item: RecommendedTitle): String {
        if (Recommendations.isVideo(item) && YouTubeVideos.isYouTubePackage(item.packageName)) {
            val videoId = YouTubeVideos.extractVideoId(item.directLink) ?: YouTubeVideos.extractVideoId(item.art)
            if (videoId != null) return videoKey(videoId)
        }
        return titleKey(Recommendations.hideKey(item).removePrefix("rec/"))
    }
    fun titleKey(id: String): String = "title:$id"
    fun videoKey(id: String): String = "video:$id"

    fun from(item: WatchItem) = LaterItem(
        key = key(item),
        title = item.title,
        art = item.art,
        packageName = item.packageName,
        youTubeId = YouTubeVideos.idOf(item),
        watching = item,
    )

    fun from(update: FollowedUpdate) = update.series.let {
        LaterItem(
            key = key(update),
            title = it.name,
            detail = update.episode.code,
            art = it.art,
            packageName = it.packageName,
            serviceName = it.serviceName,
            profileId = it.profileId,
            regionCountry = it.regionCountry,
            regionName = it.regionName,
            regionIcon = it.regionIcon,
            tmdbId = it.tmdbId,
            wikidataId = it.wikidataId,
        )
    }

    fun from(item: RecommendedTitle) = LaterItem(
        key = key(item),
        title = item.title,
        art = item.art,
        packageName = item.packageName,
        serviceName = item.serviceName,
        link = item.directLink,
        profileId = item.profileId,
        regionCountry = item.regionCountry,
        regionName = item.regionName,
        regionIcon = item.regionIcon,
        youTubeId = if (YouTubeVideos.isYouTubePackage(item.packageName)) {
            YouTubeVideos.extractVideoId(item.directLink) ?: YouTubeVideos.extractVideoId(item.art)
        } else {
            null
        },
        tmdbId = item.tmdbId,
        wikidataId = item.wikidataId,
    )

    fun from(video: YouTubeVideo) = LaterItem(
        key = videoKey(video.id),
        title = video.title,
        detail = video.channel,
        art = video.thumbnail,
        youTubeId = video.id,
    )

    fun from(title: Title, option: WatchOption?) = LaterItem(
        key = titleKey(title.id),
        title = title.name,
        art = title.art,
        packageName = option?.packageName,
        serviceName = option?.serviceName,
        link = option?.directLink,
        profileId = option?.profileId,
        regionCountry = option?.country?.ifBlank { null },
        regionName = option?.regionName,
        regionIcon = option?.regionIcon,
        tmdbId = title.id.takeIf { it.startsWith("movie/") || it.startsWith("tv/") },
        wikidataId = title.details?.wikidataId,
    )

    /**
     * Converts Android TV shared watchlist items (`WATCH_NEXT_TYPE_WATCHLIST`) into [LaterItem]s,
     * skipping anything already in [watching] (Continue watching) or already saved/finished in
     * [existingLater] unless the app updated the watchlist entry after it was dealt with.
     */
    fun fromSharedWatchlist(
        items: List<WatchItem>,
        existingLater: List<LaterItem>,
        watching: List<WatchItem>,
    ): List<LaterItem> {
        if (items.isEmpty()) return emptyList()
        return items.mapNotNull { item ->
            val candidate = from(item).copy(savedAt = item.at)
            if (watching.any { isSame(candidate, it) }) return@mapNotNull null
            val existing = existingLater.firstOrNull { it.key == candidate.key || isSame(it, item) }
            if (existing != null && (!existing.done || item.at <= existing.savedAt)) return@mapNotNull null
            candidate
        }
    }

    /**
     * Records hide timestamps for any shared watchlist item in [shared] that has been started in
     * [watching], so completing playback keeps it off Watch later until the app updates its row.
     */
    fun hideStartedWatchlist(
        hidden: Map<String, Long>,
        shared: List<WatchItem>,
        watching: List<WatchItem>,
        nowMillis: Long,
    ): Map<String, Long> {
        val watchlist = shared.filter { it.isWatchlist }
        if (watchlist.isEmpty() || watching.isEmpty()) return hidden
        var next = hidden
        for (item in watchlist) {
            val candidate = from(item)
            val played = watching.firstOrNull { !it.isNew && isSame(candidate, it) && (it.at > item.at || (Watching.isFinished(it) && it.at >= item.at)) }
                ?: continue
            val hideAt = if (Watching.isFinished(played)) maxOf(nowMillis, item.at, played.at) else item.at
            val keys = Watching.hideKeys(item, watchlist)
            if (keys.any { (next[it] ?: Long.MIN_VALUE) < hideAt }) {
                next = next + keys.associateWith { hideAt }
            }
        }
        return next
    }

    /** [items] with [item] saved now, replacing any earlier save of it. */
    fun save(items: List<LaterItem>, item: LaterItem, nowMillis: Long): List<LaterItem> {
        // Later than what's shown: a newer report of it, from before now, may already be saved.
        val at = maxOf(nowMillis, item.watching?.at ?: 0)
        return trim(listOf(item.copy(savedAt = at, done = false)) + items.filter { it.key != item.key })
    }

    /** Takes [key] out, so it goes back to where it was if it's still there. */
    fun remove(items: List<LaterItem>, key: String): List<LaterItem> = items.filter { it.key != key }

    /** Deals with what's been started since it was saved: it's in Continue watching now. */
    fun finishStarted(items: List<LaterItem>, watching: List<WatchItem>): List<LaterItem> =
        if (items.none { startedSince(it, watching) }) items else trim(items.map { if (startedSince(it, watching)) it.copy(done = true) else it })

    /** Advances [LaterItem.savedAt] for an already-playing session so its own updates don't clear the save. */
    fun preserveActiveSession(items: List<LaterItem>, played: WatchItem): List<LaterItem> =
        items.map {
            if (!it.done && !played.isNew && played.at > it.savedAt && isSame(it, played)) it.copy(savedAt = played.at) else it
        }

    /** Which saves were dealt with by being started. One saved again since is another save. */
    fun started(items: List<LaterItem>): Set<Pair<String, Long>> =
        items.filter { it.done }.mapTo(HashSet()) { it.key to it.savedAt }

    /** [items] as they were when only [known] had been started, so nothing moves while something's being chosen. */
    fun asOf(items: List<LaterItem>, known: Set<Pair<String, Long>>): List<LaterItem> =
        items.map { if (it.done && (it.key to it.savedAt) !in known) it.copy(done = false) else it }

    /** A new episode's time is when it came out, so it doesn't say the show was started. */
    private fun startedSince(item: LaterItem, watching: List<WatchItem>) =
        !item.done && watching.any { !it.isNew && it.at > item.savedAt && isSame(item, it) }

    /** Whether [played] is [item]: by video ID or clip link identity where both have one, or else by name. */
    private fun isSame(item: LaterItem, played: WatchItem): Boolean {
        // Without an app, it's a film or show that no service had.
        val onYouTube = item.youTubeId != null || (item.packageName != null && YouTubeVideos.isYouTubePackage(item.packageName))
        // A film and a video about it can share a name.
        if (onYouTube != YouTubeVideos.isYouTubePackage(played.packageName)) return false
        val saved = item.youTubeId ?: item.watching?.let(YouTubeVideos::idOf)
        val playedId = YouTubeVideos.idOf(played)
        if (saved != null && playedId != null) return saved == playedId
        if (item.key.startsWith("title:shared/video/")) {
            if (item.packageName != null && item.packageName != played.packageName) return false
            val savedClipId = SharedCatalog.clipIdentity(
                item.packageName ?: played.packageName,
                item.link ?: item.watching?.link,
                item.art,
            )
            val playedClipId = SharedCatalog.clipIdentity(played.packageName, played.link, played.art)
            if (savedClipId != null && playedClipId != null) return savedClipId == playedClipId
        }
        return item.watching?.key == played.key || Titles.sameName(played.title, item.title)
    }

    private fun trim(items: List<LaterItem>): List<LaterItem> {
        val (done, waiting) = items.partition { it.done }
        return waiting.take(MAX_ITEMS) + done.take(MAX_DONE)
    }

    internal fun isVideo(item: LaterItem): Boolean =
        item.youTubeId != null ||
            item.key.startsWith("title:shared/video/") ||
            item.packageName?.let(YouTubeVideos::isYouTubePackage) == true

    /** What [item] is, or null if that isn't known. [watchingIds] are TMDB IDs by [Recommendations.watchingSeedKey]. */
    fun kind(item: LaterItem, watchingIds: Map<String, String>): PickKind? = kind(item, tmdbId(item, watchingIds))

    internal fun tmdbId(item: LaterItem, watchingIds: Map<String, String>): String? =
        item.tmdbId ?: item.watching?.takeUnless { isVideo(item) }?.let { watchingIds[Recommendations.watchingSeedKey(it.title)] }

    /** What [item] is, or null if that isn't known. */
    internal fun kind(item: LaterItem, tmdbId: String? = item.tmdbId): PickKind? {
        val isMovie = item.watching?.isMovie
        return when {
            tmdbId?.startsWith("tv/") == true -> PickKind.SHOW
            tmdbId?.startsWith("movie/") == true -> PickKind.MOVIE
            item.key.startsWith("title:rec/shared/movie/") || item.key.startsWith("title:shared/movie/") -> PickKind.MOVIE
            item.key.startsWith("title:rec/shared/tv/") || item.key.startsWith("title:shared/tv/") -> PickKind.SHOW
            isVideo(item) -> PickKind.VIDEO
            isMovie != null -> if (isMovie) PickKind.MOVIE else PickKind.SHOW
            item.watching?.isNew == true -> PickKind.SHOW
            else -> null
        }
    }

    /** [items] split into videos, shows, films and what isn't known to be any of them, without those there are none of. */
    fun byKind(items: List<LaterItem>, watchingIds: Map<String, String> = emptyMap()): List<Pair<PickKind?, List<LaterItem>>> {
        val kinds = items.groupBy { kind(it, watchingIds) }
        return listOf(PickKind.VIDEO, PickKind.SHOW, PickKind.MOVIE, null).mapNotNull { kind -> kinds[kind]?.let { kind to it } }
    }

    /** What's saved for later, the latest saved first. Leaves out anything whose app is gone. */
    fun waiting(items: List<LaterItem>, watching: List<WatchItem>, installed: Set<String>): List<LaterItem> = items
        .filter { !it.done && (it.packageName == null || it.packageName in installed) && !startedSince(it, watching) }
        .sortedByDescending { it.savedAt }

    /** Continue watching without what's been put off, unless it's been watched since, or was started and now has a new episode. */
    fun withoutPutOff(watching: List<WatchItem>, items: List<LaterItem>): List<WatchItem> {
        fun isPutOff(played: WatchItem, item: LaterItem) =
            (item.key == key(played) || item.watching?.let { Watching.isSame(it, played) } == true) &&
                (played.at <= item.savedAt || (played.isNew && !item.done))
        return watching.filter { played -> items.none { isPutOff(played, it) } }
    }
}
