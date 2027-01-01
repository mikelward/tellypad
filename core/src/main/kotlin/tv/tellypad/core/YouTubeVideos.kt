package tv.tellypad.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A video returned by the YouTube Data API v3 search endpoint. */
data class YouTubeVideo(
    val id: String,
    val title: String,
    val channel: String,
    val thumbnail: String?,
    /** Publish date (`YYYY-MM-DD`) parsed from YouTube's `snippet.publishedAt`, when known. */
    val publishedAt: String? = null,
    /** Public view count from `videos.list?part=statistics`, when known. */
    val viewCount: Long? = null,
    /** Public like count from `videos.list?part=statistics`, when known (creators can hide likes). */
    val likeCount: Long? = null,
    /** YouTube channel ID (`UC...`) from `snippet.channelId`, when known. */
    val channelId: String? = null,
) {
    val watchUrl: String get() = "https://www.youtube.com/watch?v=$id"
}

/** Public view and like counts for a YouTube video. */
data class YouTubeStatistics(
    val viewCount: Long? = null,
    val likeCount: Long? = null,
)

/** Ranked YouTube results split into primary videos and low-view videos folded behind More. */
data class RankedYouTubeVideos(
    val visible: List<YouTubeVideo>,
    val more: List<YouTubeVideo> = emptyList(),
)

/** Parses and ranks YouTube Data API v3 search, statistics, and error responses. */
object YouTubeVideos {
    /** Videos with fewer views than this are folded under More when higher-view matches exist. */
    const val MIN_VIEWS = 1_000L

    private val json = Json { ignoreUnknownKeys = true }
    private val validVideoId = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val standardVideoId = Regex("^[A-Za-z0-9_-]{11}$")
    private val watchParam = Regex("[?&]v=([A-Za-z0-9_-]{11})(?:[&#]|$)")
    private val pathVideoId = Regex("^https?://(?:(?:www|m)\\.)?(?:youtu\\.be/|youtube\\.com/(?:shorts|live|embed)/)([A-Za-z0-9_-]{11})(?:[/?#]|$)", RegexOption.IGNORE_CASE)
    private val thumbVideoId = Regex("^https?://(?:(?:i\\d*\\.)?ytimg\\.com|img\\.youtube\\.com)/vi(?:_webp)?/([A-Za-z0-9_-]{11})(?:/|$)", RegexOption.IGNORE_CASE)
    private val vndVideoId = Regex("^vnd\\.youtube:([A-Za-z0-9_-]{11})(?:[/?#]|$)", RegexOption.IGNORE_CASE)
    private val httpYouTubeArt = Regex("^http://((?:i\\d*\\.)?ytimg\\.com|img\\.youtube\\.com)/", RegexOption.IGNORE_CASE)
    private val htmlEntity = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")

    private val youtubePackages = setOf(
        "com.google.android.youtube.tv",
        "com.google.android.youtube",
        "com.google.android.youtube.kids",
        "com.google.android.apps.youtube.music",
        "com.google.android.youtube.tvunplugged",
        "com.google.android.apps.youtube.unplugged",
        "com.liskovsoft.smarttubetv.beta",
        "com.teamsmart.videomanager.tv",
    )

    fun isYouTubePackage(packageName: String): Boolean = packageName in youtubePackages

    /** Apps that share with the TV only what the TV's main account watches (seen on a real TV, 2026-12-31). */
    fun sharesOneAccount(packageName: String): Boolean =
        packageName == "com.google.android.youtube.tv" || packageName == "com.google.android.youtube"

    /** From its link alone: its picture may have been found by its title, so can be another video's. */
    fun idOf(item: WatchItem): String? = if (isYouTubePackage(item.packageName)) extractVideoId(item.link) else null

    fun isValidVideoId(id: String): Boolean = validVideoId.matches(id)

    private val shortUrl = Regex("^https?://(?:(?:www|m)\\.)?youtube\\.com/shorts/[A-Za-z0-9_-]{11}(?:[/?#]|$)", RegexOption.IGNORE_CASE)

    /** True when [url] is a YouTube Shorts link (`/shorts/<id>`). */
    fun isShortUrl(url: String?): Boolean = url != null && shortUrl.containsMatchIn(url.trim())

    /** Standard YouTube watch URL for [videoId]. */
    fun watchUrl(videoId: String): String = "https://www.youtube.com/watch?v=$videoId"

    /** Native 16:9 thumbnail (320x180, no black letterbox bars) guaranteed for every YouTube video. */
    fun thumbnailUrl(videoId: String): String = "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"

    /** Normalized cache key for a Continue watching YouTube video title. */
    fun watchingThumbnailCacheKey(title: String): String = title.trim().lowercase()

    /**
     * Extracts a standard 11-character YouTube video ID from a media URI (`watch?v=`, `youtu.be/`,
     * `shorts/`, `live/`, `embed/`, `vnd.youtube:`, `i.ytimg.com/vi/<id>/...`) or a bare [mediaId].
     */
    fun extractVideoId(mediaUri: String? = null, mediaId: String? = null): String? {
        val uri = mediaUri?.trim().orEmpty()
        if (uri.isNotEmpty()) {
            if (uri.contains("youtube.com/", ignoreCase = true)) {
                watchParam.find(uri)?.groupValues?.getOrNull(1)?.let { return it }
            }
            pathVideoId.find(uri)?.groupValues?.getOrNull(1)?.let { return it }
            thumbVideoId.find(uri)?.groupValues?.getOrNull(1)?.let { return it }
            vndVideoId.find(uri)?.groupValues?.getOrNull(1)?.let { return it }
        }
        val id = mediaId?.trim().orEmpty()
        if (standardVideoId.matches(id)) return id
        return null
    }

    /**
     * Accepts `https://`, `content://`, and `android.resource://` artwork URIs, upgrading known
     * `http://` YouTube image hosts to `https://`.
     */
    fun normalizeArtUri(raw: String?): String? {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("https://", ignoreCase = true) ||
            cleaned.startsWith("content://", ignoreCase = true) ||
            cleaned.startsWith("android.resource://", ignoreCase = true)
        ) {
            return cleaned
        }
        if (httpYouTubeArt.containsMatchIn(cleaned)) {
            return "https://" + cleaned.substringAfter("://")
        }
        return null
    }

    /**
     * Picks the best matching [YouTubeVideo] for a watched video [title], requiring an exact title
     * match (or a prefix match only when [title] looks truncated at [TRUNCATED_TITLE_MIN_LENGTH]+
     * characters).
     */
    fun pickVideo(title: String, videos: List<YouTubeVideo>): YouTubeVideo? {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return null
        val words = Search.words(trimmed)
        if (words.isEmpty()) return null
        val matching = videos.filter { video ->
            val rank = Search.rank(trimmed, video.title, allowFuzzy = false)
            rank == 0 || (rank == 1 && trimmed.length >= TRUNCATED_TITLE_MIN_LENGTH)
        }
        return rank(trimmed, matching).visible.firstOrNull()
    }

    /**
     * Picks the best 16:9 thumbnail URL from YouTube search results for a watched video [title].
     * Requires an exact title match (or a prefix match only when [title] looks truncated at
     * [TRUNCATED_TITLE_MIN_LENGTH]+ characters), so approximate word matches, trailers, or reuploads
     * are never cached as artwork or used as a resume target.
     */
    fun pickThumbnail(title: String, videos: List<YouTubeVideo>): String? {
        val best = pickVideo(title, videos) ?: return null
        return if (standardVideoId.matches(best.id)) thumbnailUrl(best.id) else normalizeArtUri(best.thumbnail)
    }

    /** Picks the YouTube channel matching [name] (exact normalized match first, then unique prefix). */
    fun pickChannel(name: String, candidates: List<YouTubeChannelRef>): YouTubeChannelRef? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        candidates.firstOrNull { Titles.sameName(it.name, trimmed) }?.let { return it }
        val exactRank = candidates.filter { Search.rank(trimmed, it.name, allowFuzzy = false) == 0 }
        if (exactRank.size == 1) return exactRank.single()
        return null
    }

    private const val TRUNCATED_TITLE_MIN_LENGTH = 25

    fun parse(body: String): List<YouTubeVideo> {
        val response = json.decodeFromString(SearchResponse.serializer(), body)
        val seen = LinkedHashSet<String>()
        return response.items.mapNotNull { item ->
            val id = item.id?.videoId?.trim().orEmpty()
            val snippet = item.snippet ?: return@mapNotNull null
            val title = decodeHtmlEntities(snippet.title.orEmpty()).trim()
            if (!isValidVideoId(id) || title.isEmpty() || !seen.add(id)) return@mapNotNull null
            val channel = decodeHtmlEntities(snippet.channelTitle.orEmpty()).trim()
            val channelId = snippet.channelId?.trim()?.takeIf(YouTubeChannels::isValidChannelId)
            val thumbnail = listOfNotNull(
                snippet.thumbnails?.high?.url,
                snippet.thumbnails?.medium?.url,
                snippet.thumbnails?.default?.url,
            ).map { it.trim() }.firstOrNull { it.startsWith("https://") }
            val publishedAt = ReleaseDates.normalizeIsoDate(snippet.publishedAt)
            YouTubeVideo(
                id = id,
                title = title,
                channel = channel,
                thumbnail = thumbnail,
                publishedAt = publishedAt,
                channelId = channelId,
            )
        }
    }

    /** Parses a `videos.list?part=snippet` payload into the video's owning channel, if valid. */
    fun parseVideoChannel(body: String): YouTubeChannelRef? {
        val response = json.decodeFromString(VideoSnippetResponse.serializer(), body)
        for (item in response.items) {
            val snippet = item.snippet ?: continue
            val channelId = snippet.channelId?.trim()?.takeIf(YouTubeChannels::isValidChannelId) ?: continue
            val name = decodeHtmlEntities(snippet.channelTitle.orEmpty()).trim()
            if (name.isNotEmpty()) return YouTubeChannelRef(channelId, name)
        }
        return null
    }

    /** Parses a `search.list?part=snippet&type=channel` payload into valid channel references. */
    fun parseChannelSearch(body: String): List<YouTubeChannelRef> {
        val response = json.decodeFromString(SearchResponse.serializer(), body)
        val seen = LinkedHashSet<String>()
        return response.items.mapNotNull { item ->
            val snippet = item.snippet ?: return@mapNotNull null
            val channelId = (item.id?.channelId ?: snippet.channelId)?.trim()?.takeIf(YouTubeChannels::isValidChannelId)
                ?: return@mapNotNull null
            val name = decodeHtmlEntities(snippet.channelTitle ?: snippet.title.orEmpty()).trim()
            if (name.isEmpty() || !seen.add(channelId)) return@mapNotNull null
            YouTubeChannelRef(channelId, name)
        }
    }

    /** Parses a `videos.list?part=statistics` payload into a map from video ID to view/like counts. */
    fun parseStatistics(body: String): Map<String, YouTubeStatistics> {
        val response = json.decodeFromString(StatisticsResponse.serializer(), body)
        return buildMap {
            response.items.forEach { item ->
                val id = item.id?.trim().orEmpty()
                val stats = item.statistics ?: return@forEach
                if (!isValidVideoId(id)) return@forEach
                val views = stats.viewCount?.trim()?.toLongOrNull()?.takeIf { it >= 0L }
                val likes = stats.likeCount?.trim()?.toLongOrNull()?.takeIf { it >= 0L }
                if (views != null || likes != null) {
                    put(id, YouTubeStatistics(viewCount = views, likeCount = likes))
                }
            }
        }
    }

    /**
     * Ranks [videos] for [query] by label-match bucket (title, channel, or both), sorting within
     * each bucket by view count descending, then like count descending, then YouTube's own order.
     * Videos with known view counts below [minViews] are folded into [RankedYouTubeVideos.more]
     * whenever at least one higher-view video exists.
     */
    fun rank(
        query: String,
        videos: List<YouTubeVideo>,
        minViews: Long = MIN_VIEWS,
    ): RankedYouTubeVideos {
        if (videos.isEmpty()) return RankedYouTubeVideos(emptyList())
        val sorted = videos.withIndex()
            .sortedWith(
                compareBy<IndexedValue<YouTubeVideo>>(
                    { matchBucket(query, it.value) },
                    { -(it.value.viewCount ?: -1L) },
                    { -(it.value.likeCount ?: -1L) },
                    { it.index },
                ),
            )
            .map { it.value }
        val (low, high) = sorted.partition { it.viewCount != null && it.viewCount < minViews }
        return if (high.any { it.viewCount != null }) {
            RankedYouTubeVideos(visible = high, more = low)
        } else {
            RankedYouTubeVideos(visible = sorted, more = emptyList())
        }
    }

    private fun matchBucket(query: String, video: YouTubeVideo): Int {
        if (query.isBlank()) return 3
        val candidates = buildList {
            add(video.title)
            if (video.channel.isNotBlank()) {
                add(video.channel)
                add("${video.title} ${video.channel}")
            }
        }
        val bestRank = candidates.mapNotNull { Search.rank(query, it) }.minOrNull()
        return when {
            bestRank == null -> 3
            bestRank == 0 -> 0
            bestRank <= 2 -> 1
            bestRank <= 4 -> 2
            else -> 3
        }
    }

    /** The reason in `error.details` for a key that's wrong or has expired. */
    const val API_KEY_INVALID = "API_KEY_INVALID"

    /**
     * Why YouTube refused, from an API error payload, or null: [API_KEY_INVALID] if `error.details` says so,
     * as `error.errors` then only says `badRequest`, or else the first reason in `error.errors`.
     */
    fun parseErrorReason(body: String): String? = try {
        json.decodeFromString(ErrorEnvelope.serializer(), body).error?.let { error ->
            error.details.firstOrNull { it.reason == API_KEY_INVALID }?.reason
                ?: error.errors.firstOrNull()?.reason?.trim()?.ifEmpty { null }
        }
    } catch (e: Exception) {
        TellypadLog.failure(e, "youtube: unreadable error response")
        null
    }

    /** Decodes HTML entities that YouTube Data API returns in video titles and channel names. */
    internal fun decodeHtmlEntities(text: String): String {
        if ('&' !in text) return text
        return htmlEntity.replace(text) { match ->
            val token = match.groupValues[1]
            when {
                token == "amp" -> "&"
                token == "lt" -> "<"
                token == "gt" -> ">"
                token == "quot" -> "\""
                token == "apos" -> "'"
                token.startsWith("#x", ignoreCase = true) -> {
                    val code = token.substring(2).toIntOrNull(16)
                    if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else match.value
                }
                token.startsWith("#") -> {
                    val code = token.substring(1).toIntOrNull()
                    if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else match.value
                }
                else -> match.value
            }
        }
    }

    @Serializable
    private data class SearchResponse(val items: List<Item> = emptyList())

    @Serializable
    private data class Item(val id: VideoId? = null, val snippet: Snippet? = null)

    @Serializable
    private data class VideoId(val videoId: String? = null, val channelId: String? = null)

    @Serializable
    private data class Snippet(
        val title: String? = null,
        val channelId: String? = null,
        val channelTitle: String? = null,
        val thumbnails: Thumbnails? = null,
        val publishedAt: String? = null,
    )

    @Serializable
    private data class VideoSnippetResponse(val items: List<VideoSnippetItem> = emptyList())

    @Serializable
    private data class VideoSnippetItem(val id: String? = null, val snippet: Snippet? = null)

    @Serializable
    private data class Thumbnails(
        val high: Thumbnail? = null,
        val medium: Thumbnail? = null,
        val default: Thumbnail? = null,
    )

    @Serializable
    private data class Thumbnail(val url: String? = null)

    @Serializable
    private data class StatisticsResponse(val items: List<StatisticsItem> = emptyList())

    @Serializable
    private data class StatisticsItem(val id: String? = null, val statistics: Statistics? = null)

    @Serializable
    private data class Statistics(val viewCount: String? = null, val likeCount: String? = null)

    @Serializable
    private data class ErrorEnvelope(val error: ApiError? = null)

    @Serializable
    private data class ApiError(val errors: List<ErrorDetail> = emptyList(), val details: List<ErrorDetail> = emptyList())

    @Serializable
    private data class ErrorDetail(val reason: String? = null)
}
