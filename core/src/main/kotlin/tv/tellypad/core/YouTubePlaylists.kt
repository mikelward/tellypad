package tv.tellypad.core

import java.net.URI
import java.net.URISyntaxException

/**
 * Per-profile Unlisted or Public YouTube playlist support using YouTube's 0-quota public Atom feed
 * (`https://www.youtube.com/feeds/videos.xml?playlist_id=<id>`). YouTube blocks the built-in `WL`
 * Watch Later playlist from both RSS and the Data API, so users link an Unlisted playlist instead.
 */
object YouTubePlaylists {
    /** How often to refresh a linked playlist's RSS feed. */
    const val REFRESH_INTERVAL_MILLIS = 60L * 60 * 1000L

    /** Maximum videos cached from a playlist's RSS feed (YouTube returns up to 15). */
    const val MAX_CACHED_VIDEOS = 15

    private val playlistIdPattern = Regex("^[A-Za-z0-9_-]{13,64}$")
    private val builtInPrivateLists = setOf("WL", "LL", "HL")

    sealed interface ParseResult {
        data class Valid(val playlistId: String) : ParseResult
        data object BuiltInWatchLater : ParseResult
        data object Invalid : ParseResult
    }

    fun isValidPlaylistId(id: String): Boolean =
        playlistIdPattern.matches(id) && id.uppercase() !in builtInPrivateLists

    /**
     * Parses a bare YouTube playlist ID (`PL...`) or a YouTube URL containing a `list=` query
     * parameter. Rejects YouTube's private built-in lists (`WL`, `LL`, `HL`) with a distinct result
     * so Settings can explain why an Unlisted playlist is needed.
     */
    fun parse(raw: String): ParseResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ParseResult.Invalid
        val candidate = extractListParam(trimmed) ?: trimmed
        if (candidate.uppercase() in builtInPrivateLists) return ParseResult.BuiltInWatchLater
        return if (isValidPlaylistId(candidate)) ParseResult.Valid(candidate) else ParseResult.Invalid
    }

    private fun extractListParam(input: String): String? {
        if ("://" !in input && !input.contains("youtube.com", ignoreCase = true) && !input.contains("youtu.be", ignoreCase = true)) {
            return null
        }
        val normalized = if ("://" in input) input else "https://$input"
        val uri = try {
            URI(normalized)
        } catch (e: URISyntaxException) {
            TellypadLog.failure(e, "youtube-playlist: malformed playlist link")
            return null
        } catch (e: IllegalArgumentException) {
            TellypadLog.failure(e, "youtube-playlist: malformed playlist link")
            return null
        }
        val host = uri.host?.lowercase() ?: return null
        val isYouTubeHost = host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")
        if (!isYouTubeHost) return null
        val query = uri.rawQuery ?: return null
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val key = pair.substring(0, eq)
            if (key == "list") {
                return pair.substring(eq + 1).trim().takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    /** Public YouTube Atom feed URL for [playlistId]. Requires a validated playlist ID. */
    fun feedUrl(playlistId: String): String {
        require(isValidPlaylistId(playlistId)) { "Invalid YouTube playlist ID" }
        return "https://www.youtube.com/feeds/videos.xml?playlist_id=$playlistId"
    }

    fun needsRefresh(checkedAtMillis: Long, nowMillis: Long): Boolean =
        checkedAtMillis <= 0L || (nowMillis - checkedAtMillis) >= REFRESH_INTERVAL_MILLIS

    /**
     * Returns playlist video IDs that [item] finished watching, so finished playlist videos stay
     * out of Watch later after leaving Continue watching.
     */
    fun completedVideoIds(
        item: WatchItem,
        videos: List<YouTubeChannelVideo>,
        previous: WatchItem? = null,
    ): Set<String> {
        if (videos.isEmpty() || !YouTubeVideos.isYouTubePackage(item.packageName) || !Watching.isFinished(item)) {
            return emptySet()
        }
        val videoId = listOf(item.link, item.art, previous?.link, previous?.art)
            .firstNotNullOfOrNull { YouTubeVideos.extractVideoId(it) }
        if (videoId != null) {
            return if (videos.any { it.id == videoId }) setOf(videoId) else emptySet()
        }
        if (item.title.isBlank()) return emptySet()
        return videos.filter { Titles.sameName(item.title, it.title) }.mapTo(LinkedHashSet()) { it.id }
    }

    /**
     * Converts cached playlist [videos] into [LaterItem]s for Home's Watch later row, excluding
     * videos already in [existingLater] (waiting or done), in [hiddenVideoIds], or already in
     * [watching].
     */
    fun toLaterItems(
        videos: List<YouTubeChannelVideo>,
        playlistName: String?,
        existingLater: List<LaterItem>,
        watching: List<WatchItem>,
        hiddenVideoIds: Set<String>,
    ): List<LaterItem> {
        if (videos.isEmpty()) return emptyList()
        val existingKeys = existingLater.mapTo(HashSet()) { it.key }
        val watchingYouTube = watching.filter { YouTubeVideos.isYouTubePackage(it.packageName) }
        val watchingIds = HashSet<String>()
        val unidentifiedWatching = ArrayList<WatchItem>()
        for (item in watchingYouTube) {
            val id = YouTubeVideos.extractVideoId(item.link) ?: YouTubeVideos.extractVideoId(item.art)
            if (id != null) watchingIds += id else unidentifiedWatching += item
        }
        val subtitle = playlistName?.trim()?.ifEmpty { null } ?: "YouTube"
        return videos.asSequence()
            .filter { video ->
                video.id !in hiddenVideoIds &&
                    WatchLater.videoKey(video.id) !in existingKeys &&
                    video.id !in watchingIds &&
                    unidentifiedWatching.none { Titles.sameName(it.title, video.title) }
            }
            .map { video ->
                WatchLater.from(
                    YouTubeVideo(
                        id = video.id,
                        title = video.title,
                        channel = subtitle,
                        thumbnail = video.thumbnail ?: YouTubeVideos.thumbnailUrl(video.id),
                    ),
                ).copy(savedAt = video.publishedAtMillis)
            }
            .toList()
    }
}
