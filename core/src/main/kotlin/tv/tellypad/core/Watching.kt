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
}
