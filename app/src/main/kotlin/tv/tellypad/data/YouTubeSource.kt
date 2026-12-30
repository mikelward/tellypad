package tv.tellypad.data

import android.net.Uri
import android.util.LruCache
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.YouTubeChannelRef
import tv.tellypad.core.YouTubeVideo
import tv.tellypad.core.YouTubeVideos
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Thrown when the user's YouTube Data API v3 daily quota is exhausted. */
class YouTubeQuotaExceededException : IOException("YouTube daily search quota exceeded")

/** Searches YouTube videos and resolves channels for a query. */
interface YouTubeSource {
    suspend fun search(query: String): List<YouTubeVideo>

    /** Looks up a single video thumbnail URL by title (skips statistics to save quota). */
    suspend fun searchThumbnail(title: String): String? = YouTubeVideos.pickThumbnail(title, search(title))

    /** Resolves a video's owning channel via `videos.list?part=snippet` (1 quota unit). */
    suspend fun videoChannel(videoId: String): YouTubeChannelRef? = null

    /** Resolves a channel by display name via `search.list?type=channel`. */
    suspend fun searchChannel(name: String): YouTubeChannelRef? = null

    /** Resolves a channel from a watched video title when neither video ID nor channel name is known. */
    suspend fun searchVideoChannel(title: String): YouTubeChannelRef? {
        val video = YouTubeVideos.pickVideo(title, search(title)) ?: return null
        val channelId = video.channelId ?: return null
        return YouTubeChannelRef(channelId, video.channel.ifBlank { return null })
    }
}

/**
 * YouTube Data API v3 client using the user's own [key].
 *
 * Each `search.list` call costs 100 units against the default 10,000-unit daily quota (~100 searches/day),
 * so recent queries are cached in memory for the session.
 */
open class HttpYouTubeSource(
    private val key: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMillis: Int = TIMEOUT_MILLIS,
    private val baseUrl: String = "https://www.googleapis.com/youtube/v3/search",
    private val verifyUrl: String = "https://www.googleapis.com/youtube/v3/i18nRegions",
    private val videosUrl: String = baseUrl.substringBeforeLast("/") + "/videos",
) : YouTubeSource {
    private val cache = LruCache<String, Found>(CACHE_SIZE)

    /** [hasStatistics] is false if the view counts couldn't be fetched, so they're asked for again next time. */
    private class Found(val videos: List<YouTubeVideo>, val hasStatistics: Boolean)

    /**
     * Checks whether [key] is accepted by YouTube Data API v3 using `i18nRegions.list`
     * (1 quota unit instead of 100 for `search.list`, and sends no user query).
     */
    suspend fun verify(): KeyCheckResult {
        val address = Uri.parse(verifyUrl).buildUpon()
            .appendQueryParameter("part", "snippet")
            .appendQueryParameter("key", key)
            .build()
            .toString()
        return try {
            runInterruptible(dispatcher) { fetch(address) }
            KeyCheckResult.WORKING
        } catch (e: YouTubeQuotaExceededException) {
            TellypadLog.failure(e, "youtube: key check hit daily quota")
            KeyCheckResult.QUOTA_EXCEEDED
        } catch (e: KeyRefusedException) {
            TellypadLog.failure(e, "youtube: key check refused")
            KeyCheckResult.REFUSED
        } catch (e: IOException) {
            TellypadLog.failure(e, "youtube: key check failed")
            KeyCheckResult.UNREACHABLE
        }
    }

    override suspend fun search(query: String): List<YouTubeVideo> {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return emptyList()
        val cacheKey = cleaned.lowercase()
        cache.get(cacheKey)?.let { found ->
            return if (found.hasStatistics) found.videos else withStatistics(cacheKey, found.videos)
        }
        val address = Uri.parse(baseUrl).buildUpon()
            .appendQueryParameter("part", "snippet")
            .appendQueryParameter("type", "video")
            .appendQueryParameter("maxResults", MAX_RESULTS.toString())
            .appendQueryParameter("q", cleaned)
            .appendQueryParameter("key", key)
            .build()
            .toString()
        val videos = try {
            runInterruptible(dispatcher) {
                YouTubeVideos.parse(fetch(address))
            }
        } catch (e: SerializationException) {
            // Its message quotes the answer, so neither it nor the answer goes any further.
            throw IOException("YouTube response wasn't readable: ${e.javaClass.simpleName}")
        }
        return withStatistics(cacheKey, videos)
    }

    override suspend fun searchThumbnail(title: String): String? {
        val cleaned = title.trim()
        if (cleaned.isEmpty()) return null
        val cacheKey = cleaned.lowercase()
        cache.get(cacheKey)?.let { found ->
            return YouTubeVideos.pickThumbnail(cleaned, found.videos)
        }
        val address = Uri.parse(baseUrl).buildUpon()
            .appendQueryParameter("part", "snippet")
            .appendQueryParameter("type", "video")
            .appendQueryParameter("maxResults", THUMBNAIL_RESULTS.toString())
            .appendQueryParameter("q", cleaned)
            .appendQueryParameter("key", key)
            .build()
            .toString()
        val videos = try {
            runInterruptible(dispatcher) {
                YouTubeVideos.parse(fetch(address))
            }
        } catch (e: SerializationException) {
            throw IOException("YouTube response wasn't readable: ${e.javaClass.simpleName}")
        }
        return YouTubeVideos.pickThumbnail(cleaned, videos)
    }

    override suspend fun videoChannel(videoId: String): YouTubeChannelRef? {
        val cleaned = videoId.trim()
        if (!YouTubeVideos.isValidVideoId(cleaned)) return null
        val address = Uri.parse(videosUrl).buildUpon()
            .appendQueryParameter("part", "snippet")
            .appendQueryParameter("id", cleaned)
            .appendQueryParameter("key", key)
            .build()
            .toString()
        return try {
            runInterruptible(dispatcher) {
                YouTubeVideos.parseVideoChannel(fetch(address))
            }
        } catch (e: SerializationException) {
            throw IOException("YouTube response wasn't readable: ${e.javaClass.simpleName}")
        }
    }

    override suspend fun searchChannel(name: String): YouTubeChannelRef? {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return null
        val address = Uri.parse(baseUrl).buildUpon()
            .appendQueryParameter("part", "snippet")
            .appendQueryParameter("type", "channel")
            .appendQueryParameter("maxResults", CHANNEL_RESULTS.toString())
            .appendQueryParameter("q", cleaned)
            .appendQueryParameter("key", key)
            .build()
            .toString()
        val candidates = try {
            runInterruptible(dispatcher) {
                YouTubeVideos.parseChannelSearch(fetch(address))
            }
        } catch (e: SerializationException) {
            throw IOException("YouTube response wasn't readable: ${e.javaClass.simpleName}")
        }
        return YouTubeVideos.pickChannel(cleaned, candidates)
    }

    override suspend fun searchVideoChannel(title: String): YouTubeChannelRef? {
        val cleaned = title.trim()
        if (cleaned.isEmpty()) return null
        val cacheKey = cleaned.lowercase()
        cache.get(cacheKey)?.let { found ->
            val video = YouTubeVideos.pickVideo(cleaned, found.videos) ?: return null
            val channelId = video.channelId ?: return null
            return video.channel.takeIf { it.isNotBlank() }?.let { YouTubeChannelRef(channelId, it) }
        }
        val address = Uri.parse(baseUrl).buildUpon()
            .appendQueryParameter("part", "snippet")
            .appendQueryParameter("type", "video")
            .appendQueryParameter("maxResults", THUMBNAIL_RESULTS.toString())
            .appendQueryParameter("q", cleaned)
            .appendQueryParameter("key", key)
            .build()
            .toString()
        val videos = try {
            runInterruptible(dispatcher) {
                YouTubeVideos.parse(fetch(address))
            }
        } catch (e: SerializationException) {
            throw IOException("YouTube response wasn't readable: ${e.javaClass.simpleName}")
        }
        val video = YouTubeVideos.pickVideo(cleaned, videos) ?: return null
        val channelId = video.channelId ?: return null
        return video.channel.takeIf { it.isNotBlank() }?.let { YouTubeChannelRef(channelId, it) }
    }

    /**
     * [videos] with their view counts, saved under [cacheKey]. If those can't be fetched the videos are
     * saved without them, so that trying again costs 1 unit rather than another 100-unit search.
     */
    private suspend fun withStatistics(cacheKey: String, videos: List<YouTubeVideo>): List<YouTubeVideo> {
        val enriched = if (videos.isEmpty()) videos else enrichWithStatistics(videos)
        cache.put(cacheKey, Found(enriched ?: videos, hasStatistics = enriched != null))
        return enriched ?: videos
    }

    /** Fetches view/like counts for all returned videos in one 1-unit `videos.list` call; null on error. */
    private suspend fun enrichWithStatistics(videos: List<YouTubeVideo>): List<YouTubeVideo>? {
        val statsAddress = Uri.parse(videosUrl).buildUpon()
            .appendQueryParameter("part", "statistics")
            .appendQueryParameter("id", videos.joinToString(",") { it.id })
            .appendQueryParameter("key", key)
            .build()
            .toString()
        val stats = try {
            runInterruptible(dispatcher) {
                YouTubeVideos.parseStatistics(fetch(statsAddress))
            }
        } catch (e: SerializationException) {
            // Its message quotes the answer, so pass a sanitized exception to failure().
            TellypadLog.failure(IOException("YouTube statistics weren't readable: ${e.javaClass.simpleName}"), "youtube: unreadable statistics")
            return null
        } catch (e: IOException) {
            TellypadLog.failure(e, "youtube: statistics lookup failed")
            return null
        }
        return videos.map { video ->
            val s = stats[video.id]
            if (s == null) video else video.copy(viewCount = s.viewCount, likeCount = s.likeCount)
        }
    }

    protected open fun fetch(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                val errorBody = connection.errorStream?.use { it.readUpTo(MAX_ERROR_BYTES).decodeToString() }.orEmpty()
                val reason = YouTubeVideos.parseErrorReason(errorBody)
                // Never log the address: it contains the user's YouTube API key.
                TellypadLog.warning("youtube: answered HTTP %s (reason=%s)", safe(code), safe(reason ?: "unknown"))
                when {
                    reason in QUOTA_REASONS -> throw YouTubeQuotaExceededException()
                    code == HttpURLConnection.HTTP_UNAUTHORIZED ||
                        reason in KEY_REFUSED_REASONS ||
                        (code == HttpURLConnection.HTTP_FORBIDDEN && reason == null) -> throw KeyRefusedException()
                    else -> throw IOException("HTTP $code")
                }
            }
            return connection.inputStream.use { it.readUpTo(MAX_BYTES).decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_RESULTS = 10
        const val THUMBNAIL_RESULTS = 3
        const val CHANNEL_RESULTS = 5
        const val CACHE_SIZE = 50
        const val TIMEOUT_MILLIS = 5_000
        const val MAX_BYTES = 256 * 1024
        const val MAX_ERROR_BYTES = 32 * 1024
        val QUOTA_REASONS = setOf("quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded")
        val KEY_REFUSED_REASONS = setOf(YouTubeVideos.API_KEY_INVALID, "keyInvalid", "keyExpired", "accessNotConfigured", "ipRefererBlocked", "forbidden")
    }
}
