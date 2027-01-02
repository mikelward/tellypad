package tv.tellypad.core

import kotlinx.serialization.Serializable

/** Something part-way through, or the next episode of it. */
@Serializable
data class WatchItem(
    val packageName: String,
    val title: String,
    val positionMillis: Long = 0,
    /** Zero when the app doesn't say. */
    val durationMillis: Long = 0,
    /** When it was last watched, or became next. */
    val at: Long = 0,
    /** A new or next episode, not one that's part-way through. */
    val isNew: Boolean = false,
    /** Where its picture is, if the app gave one. */
    val art: String? = null,
    /** What the app says opens it, if it says. */
    val link: String? = null,
    /** Channel or creator name (such as a YouTube channel), when the playback session provides one. */
    val channel: String? = null,
    /** Whether it's a film, not a show. Null when the app doesn't say. */
    val isMovie: Boolean? = null,
    /** True when the app shared this item as saved to its own watchlist (`WATCH_NEXT_TYPE_WATCHLIST`). */
    val isWatchlist: Boolean = false,
) {
    /** The same show stays the same item as it's watched. */
    val key: String get() = "$packageName/$title"

    /**
     * What removing it remembers: its [key] and, for a YouTube video that says which it is, its ID,
     * as YouTube and Tellypad can name one video differently.
     */
    val hideKeys: Set<String> get() = setOfNotNull(key, YouTubeVideos.idOf(this)?.let { "$packageName#$it" })

    /** From 0 to 1, or null when there's nothing to show. */
    val progress: Float?
        get() = if (isNew || isWatchlist || durationMillis <= 0 || positionMillis <= 0) null else (positionMillis.toFloat() / durationMillis).coerceAtMost(1f)

    /** Null when the app doesn't say. */
    val minutesLeft: Int?
        get() = if (progress == null) null else ((durationMillis - positionMillis + 59_999) / 60_000).coerceAtLeast(1).toInt()
}

/** A row of the list that apps share with Android TV, as it was read. Null where it says nothing. */
data class SharedRow(
    val packageName: String?,
    val title: String?,
    val browsable: Long? = null,
    val type: Long? = null,
    val positionMillis: Long? = null,
    val durationMillis: Long? = null,
    val engagedAt: Long? = null,
    val poster: String? = null,
    val thumbnail: String? = null,
    val link: String? = null,
    /** What kind of thing it is, as in [SharedCatalog]. */
    val programType: Long? = null,
)

object Watching {
    // Android's TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_*; the others are next and new episodes.
    private const val TYPE_CONTINUE = 0L
    private const val TYPE_WATCHLIST = 3L

    /** What [row] says is part-watched or in an app's shared watchlist. Null if it names nothing or is hidden. */
    fun read(row: SharedRow): WatchItem? {
        val packageName = row.packageName?.trim()?.ifEmpty { null } ?: return null
        val title = row.title?.trim()?.ifEmpty { null } ?: return null
        if (row.browsable == 0L) return null
        val isWatchlist = row.type == TYPE_WATCHLIST
        val link = row.link?.trim()?.ifEmpty { null }
        val rawArt = row.poster?.trim()?.ifEmpty { null } ?: row.thumbnail?.trim()?.ifEmpty { null }
        val art = rawArt?.let { YouTubeVideos.normalizeArtUri(it) ?: it }
            ?: if (YouTubeVideos.isYouTubePackage(packageName)) YouTubeVideos.extractVideoId(link)?.let(YouTubeVideos::thumbnailUrl) else null
        return WatchItem(
            packageName = packageName,
            title = title,
            positionMillis = if (isWatchlist) 0 else row.positionMillis ?: 0,
            durationMillis = row.durationMillis ?: 0,
            at = row.engagedAt ?: 0,
            isNew = !isWatchlist && (row.type ?: TYPE_CONTINUE) != TYPE_CONTINUE,
            art = art,
            link = link,
            isMovie = when (row.programType) {
                SharedCatalog.TYPE_MOVIE -> true
                SharedCatalog.TYPE_TV_SERIES, SharedCatalog.TYPE_TV_SEASON, SharedCatalog.TYPE_TV_EPISODE -> false
                else -> null
            },
            isWatchlist = isWatchlist,
        )
    }

    const val MAX_ITEMS = 20

    /** Shorter things are songs, trailers and clips, which nobody goes back to finish. */
    const val MIN_DURATION_MILLIS = 10L * 60 * 1000
    private const val MIN_WATCHED_MILLIS = 60_000L
    private const val FINISHED = 0.95

    /**
     * The Continue watching row, latest first. [shared] is what apps tell the TV; [seen], what
     * Tellypad saw playing, fills in for the apps that tell it nothing, and for YouTube, which
     * leaves out what its other accounts watch. Something in both shows once, as it was last
     * watched. [hidden] holds what the user removed and when, by [hideKeys], until they
     * watch it again.
     */
    fun row(shared: List<WatchItem>, seen: List<WatchItem>, installed: Set<String>, hidden: Map<String, Long>): List<WatchItem> {
        val continueShared = shared.filterNot { it.isWatchlist }
        val sharing = continueShared.mapTo(HashSet()) { it.packageName }
        val all = (continueShared + seen.filter { it.packageName !in sharing || YouTubeVideos.sharesOneAccount(it.packageName) })
            .filter { it.packageName in installed && it.title.isNotBlank() }
        return all
            .sortedByDescending { it.at }
            .fold(emptyList(), ::addOnce)
            .filter { item -> hideKeys(item, all).all { item.at > (hidden[it] ?: Long.MIN_VALUE) } }
            .take(MAX_ITEMS)
    }

    /**
     * Items apps shared as their own watchlist (`WATCH_NEXT_TYPE_WATCHLIST`), latest first,
     * filtered to [installed] apps and excluding anything removed in [hidden] until updated.
     */
    fun watchlist(shared: List<WatchItem>, installed: Set<String>, hidden: Map<String, Long>): List<WatchItem> {
        val all = shared.filter { it.isWatchlist && it.packageName in installed && it.title.isNotBlank() }
        return all
            .sortedByDescending { it.at }
            .fold(emptyList(), ::addOnce)
            .filter { item -> hideKeys(item, all).all { item.at > (hidden[it] ?: Long.MIN_VALUE) } }
    }

    /** The [WatchItem.hideKeys] of [item] and of every copy of it in [among], as [row] shows them as one. */
    fun hideKeys(item: WatchItem, among: List<WatchItem>): Set<String> =
        (among.filter { isSame(item, it) } + item).flatMapTo(LinkedHashSet()) { it.hideKeys }

    /** [row] with [item], or, if it's there already, with whatever only [item] knew about it. */
    private fun addOnce(row: List<WatchItem>, item: WatchItem): List<WatchItem> {
        val at = row.indexOfFirst { isSame(it, item) }
        if (at < 0) return row + item
        val latest = row[at]
        val filled = latest.copy(
            art = latest.art ?: item.art,
            link = latest.link ?: item.link,
            channel = latest.channel ?: item.channel,
            isMovie = latest.isMovie ?: item.isMovie,
        )
        return row.toMutableList().also { it[at] = filled }
    }

    /** By name, or for YouTube by video ID where both have one. */
    internal fun isSame(a: WatchItem, b: WatchItem): Boolean {
        if (a.key == b.key) return true
        if (a.packageName != b.packageName || !YouTubeVideos.sharesOneAccount(a.packageName)) return false
        val first = YouTubeVideos.idOf(a)
        val second = YouTubeVideos.idOf(b)
        return if (first != null && second != null) first == second else Titles.sameName(a.title, b.title)
    }

    /**
     * Resolves artwork for a playback session from any explicit artwork URIs, falling back to a
     * YouTube thumbnail derived from [mediaUri] or [mediaId] for YouTube apps.
     */
    fun mediaArt(
        packageName: String,
        artUris: List<String?>,
        mediaUri: String? = null,
        mediaId: String? = null,
    ): String? {
        artUris.firstNotNullOfOrNull { YouTubeVideos.normalizeArtUri(it) }?.let { return it }
        if (YouTubeVideos.isYouTubePackage(packageName)) {
            YouTubeVideos.extractVideoId(mediaUri, mediaId)?.let { return YouTubeVideos.thumbnailUrl(it) }
        }
        return null
    }

    /**
     * Resolves a direct watch link for a YouTube playback session from [mediaUri], [mediaId], or
     * any `i.ytimg.com` artwork URI.
     */
    fun mediaLink(
        packageName: String,
        artUris: List<String?>,
        mediaUri: String? = null,
        mediaId: String? = null,
    ): String? {
        if (!YouTubeVideos.isYouTubePackage(packageName)) return null
        val id = YouTubeVideos.extractVideoId(mediaUri, mediaId)
            ?: artUris.firstNotNullOfOrNull { YouTubeVideos.extractVideoId(it) }
            ?: return null
        return YouTubeVideos.watchUrl(id)
    }

    /**
     * Best link to resume [item]: its explicit [WatchItem.link], or for YouTube items without one,
     * a watch URL derived from its `i.ytimg.com` thumbnail address.
     */
    fun resumeLink(item: WatchItem): String? {
        item.link?.trim()?.ifEmpty { null }?.let { return it }
        if (YouTubeVideos.isYouTubePackage(item.packageName)) {
            YouTubeVideos.extractVideoId(item.art)?.let { return YouTubeVideos.watchUrl(it) }
        }
        return null
    }

    /** True when [item] has a known duration and has been watched to completion (95%+). */
    fun isFinished(item: WatchItem): Boolean =
        item.durationMillis > 0 && item.positionMillis >= item.durationMillis * FINISHED

    /** Episodes are mostly shorter than this, and films longer. */
    private const val MIN_FILM_MILLIS = 60L * 60 * 1000

    /** How many finished videos and films are remembered. An app's rows have moved on long before that many. */
    const val MAX_FINISHED = 200

    /**
     * [finished] after [item] was seen playing: with it first, if it's a video or film that was watched to the end,
     * as the app that recommended it can go on doing so. Videos count however short they are. Few apps say
     * what's a film, so anything as long as one is taken for one unless [isMovie] says not.
     */
    fun recordFinished(finished: List<WatchItem>, item: WatchItem, isMovie: Boolean? = item.isMovie): List<WatchItem> {
        val isVideo = SharedCatalog.isVideoClipPackage(item.packageName)
        val isFilm = !isVideo && (isMovie ?: (item.durationMillis >= MIN_FILM_MILLIS))
        if (item.title.isBlank() || !(isVideo || isFilm) || !isFinished(item)) return finished
        // Only what tells which it was.
        val kept = WatchItem(item.packageName, item.title, at = item.at, link = item.link, isMovie = if (isFilm) true else null)
        val others = finished.filterNot { it.packageName == kept.packageName && it.title == kept.title && (it.link == kept.link || it.link == null) }
        return (listOf(kept) + others).take(MAX_FINISHED)
    }

    /** Whether enough of [item] has played to say it was started: a minute, or half of something shorter than two. */
    fun isStarted(item: WatchItem): Boolean =
        item.positionMillis >= if (item.durationMillis > 0) minOf(MIN_WATCHED_MILLIS, item.durationMillis / 2) else MIN_WATCHED_MILLIS

    /** [seen] after [item] was seen playing: updated, dropped once finished, or unchanged if it isn't worth keeping. */
    fun record(seen: List<WatchItem>, item: WatchItem): List<WatchItem> {
        if (item.title.isBlank() || item.durationMillis < MIN_DURATION_MILLIS) return seen
        val previous = seen.find { it.key == item.key }
        val merged = item.copy(
            art = item.art ?: previous?.art,
            link = item.link ?: previous?.link,
            channel = item.channel ?: previous?.channel,
        )
        val others = seen.filter { it.key != item.key }
        return when {
            isFinished(merged) -> others
            merged.positionMillis < MIN_WATCHED_MILLIS -> seen
            else -> (listOf(merged) + others).sortedByDescending { it.at }.take(MAX_ITEMS)
        }
    }

    /** Pre-indexed lookup over [finished] so background flows can mark cards in O(F + N). */
    private class FinishedIndex(finished: List<WatchItem>) {
        val youTubeIds: Set<String>
        val youTubeTitleOnlyWords: Set<List<String>>
        val clipIdentities: Set<Pair<String, String>>
        val identityLessPackageTitleWords: Set<Pair<String, List<String>>>
        val packageTitleWords: Set<Pair<String, List<String>>>
        val movieTitleWords: Set<List<String>>

        init {
            val ytIds = HashSet<String>()
            val ytTitles = HashSet<List<String>>()
            val clipIds = HashSet<Pair<String, String>>()
            val idLessPkgTitles = HashSet<Pair<String, List<String>>>()
            val pkgTitles = HashSet<Pair<String, List<String>>>()
            val movieTitles = HashSet<List<String>>()
            for (item in finished) {
                val words = Search.words(item.title)
                if (words.isNotEmpty()) {
                    pkgTitles += item.packageName to words
                    if (item.isMovie == true) movieTitles += words
                }
                if (YouTubeVideos.isYouTubePackage(item.packageName)) {
                    val id = YouTubeVideos.idOf(item)
                    if (id != null) ytIds += id else if (words.isNotEmpty()) ytTitles += words
                } else if (SharedCatalog.isVideoClipPackage(item.packageName)) {
                    val id = SharedCatalog.clipIdentity(item.packageName, item.link, item.art)
                    if (id != null) {
                        clipIds += item.packageName to id
                    } else if (words.isNotEmpty()) {
                        idLessPkgTitles += item.packageName to words
                    }
                }
            }
            youTubeIds = ytIds
            youTubeTitleOnlyWords = ytTitles
            clipIdentities = clipIds
            identityLessPackageTitleWords = idLessPkgTitles
            packageTitleWords = pkgTitles
            movieTitleWords = movieTitles
        }

        private fun matchesPackageItem(packageName: String, title: String, link: String?, art: String?): Boolean {
            if (SharedCatalog.isVideoClipPackage(packageName)) {
                val id = SharedCatalog.clipIdentity(packageName, link, art)
                if (id != null) {
                    return (packageName to id) in clipIdentities ||
                        (identityLessPackageTitleWords.isNotEmpty() && (packageName to Search.words(title)) in identityLessPackageTitleWords)
                }
            }
            return (packageName to Search.words(title)) in packageTitleWords
        }

        fun matchesUpload(videoId: String, title: String): Boolean =
            videoId in youTubeIds || (youTubeTitleOnlyWords.isNotEmpty() && Search.words(title) in youTubeTitleOnlyWords)

        fun matchesRecommendation(rec: RecommendedTitle): Boolean {
            if (YouTubeVideos.isYouTubePackage(rec.packageName)) {
                val videoId = YouTubeVideos.extractVideoId(rec.directLink) ?: YouTubeVideos.extractVideoId(rec.art)
                if (videoId != null) return matchesUpload(videoId, rec.title)
            }
            if (!Recommendations.isVideo(rec) && !Recommendations.isMovie(rec)) return false
            return matchesPackageItem(rec.packageName, rec.title, rec.directLink, rec.art)
        }

        fun matchesLater(item: LaterItem): Boolean {
            if (WatchLater.kind(item) == PickKind.SHOW) return false
            item.youTubeId?.let { return matchesUpload(it, item.title) }
            val watching = item.watching
            if (watching != null) {
                return matchesPackageItem(watching.packageName, watching.title, watching.link ?: item.link, watching.art ?: item.art)
            }
            val pkg = item.packageName
            if (pkg != null) {
                return matchesPackageItem(pkg, item.title, item.link, item.art)
            }
            // App-less Watch later saves come from film/show search; never match finished videos.
            return Search.words(item.title) in movieTitleWords
        }
    }

    /** Returns YouTube video IDs from [uploads] that match a finished item in [finished]. */
    fun finishedUploadIds(uploads: List<FollowedYouTubeUpdate>, finished: List<WatchItem>): Set<String> {
        if (uploads.isEmpty() || finished.isEmpty()) return emptySet()
        val index = FinishedIndex(finished)
        return uploads.mapNotNullTo(HashSet()) { u ->
            u.video.id.takeIf { index.matchesUpload(it, u.video.title) }
        }
    }

    /** Returns [RecommendedTitle.key] values from [recommendations] that match a finished item in [finished]. */
    fun finishedRecommendationKeys(recommendations: List<RecommendedTitle>, finished: List<WatchItem>): Set<String> {
        if (recommendations.isEmpty() || finished.isEmpty()) return emptySet()
        val index = FinishedIndex(finished)
        return recommendations.mapNotNullTo(HashSet()) { rec ->
            rec.key.takeIf { index.matchesRecommendation(rec) }
        }
    }

    /** Returns [LaterItem.key] values from [items] that match a finished item in [finished]. */
    fun finishedLaterKeys(items: List<LaterItem>, finished: List<WatchItem>): Set<String> {
        if (items.isEmpty() || finished.isEmpty()) return emptySet()
        val index = FinishedIndex(finished)
        return items.mapNotNullTo(HashSet()) { item ->
            item.key.takeIf { index.matchesLater(item) }
        }
    }
}
