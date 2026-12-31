package tv.tellypad.data

import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.YouTubeChannels
import tv.tellypad.core.YouTubeFeed
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Fetches recent uploads for a followed YouTube channel from YouTube's public Atom RSS feed (0 API quota). */
interface YouTubeFeedSource {
    suspend fun feed(channelId: String): YouTubeFeed?

    /** Fetches recent videos for an Unlisted or Public YouTube playlist from its public Atom RSS feed. */
    suspend fun playlistFeed(playlistId: String): YouTubeFeed? = null
}

/**
 * Fetches `https://www.youtube.com/feeds/videos.xml?channel_id=<id>` or `?playlist_id=<id>` with
 * redirects disabled and no API key or account. Never logs IDs or video titles.
 */
open class HttpYouTubeFeedSource(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMillis: Int = TIMEOUT_MILLIS,
    private val feedUrlFor: (String) -> String = YouTubeChannels::feedUrl,
    private val playlistFeedUrlFor: (String) -> String = tv.tellypad.core.YouTubePlaylists::feedUrl,
) : YouTubeFeedSource {
    override suspend fun feed(channelId: String): YouTubeFeed? {
        if (!YouTubeChannels.isValidChannelId(channelId)) return null
        val address = feedUrlFor(channelId)
        val xml = runInterruptible(dispatcher) { fetch(address) } ?: return null
        return YouTubeChannels.parseFeed(xml, fallbackChannelId = channelId)
    }

    override suspend fun playlistFeed(playlistId: String): YouTubeFeed? {
        if (!tv.tellypad.core.YouTubePlaylists.isValidPlaylistId(playlistId)) return null
        val address = playlistFeedUrlFor(playlistId)
        val xml = runInterruptible(dispatcher) { fetch(address) } ?: return null
        return YouTubeChannels.parseFeed(
            xml,
            fallbackChannelId = playlistId,
            maxVideos = tv.tellypad.core.YouTubePlaylists.MAX_CACHED_VIDEOS,
        )
    }

    protected open fun fetch(address: String): String? {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            connection.setRequestProperty("Accept", "application/atom+xml, application/xml")
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                TellypadLog.warning("youtube-feed: channel feed answered HTTP 404")
                return null
            }
            if (code != HttpURLConnection.HTTP_OK) {
                TellypadLog.warning("youtube-feed: answered HTTP %s", safe(code))
                throw IOException("HTTP $code")
            }
            return connection.inputStream.use { it.readUpTo(MAX_BYTES).decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 5_000
        const val MAX_BYTES = 512 * 1024
    }
}
