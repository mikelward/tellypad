package tv.tellypad.core

import com.mikelward.androidlog.safe
import kotlinx.serialization.Serializable
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXNotRecognizedException
import org.xml.sax.SAXNotSupportedException
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.io.StringReader
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.concurrent.ConcurrentHashMap
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory

/** A resolved YouTube channel identifier and display name. */
data class YouTubeChannelRef(
    val channelId: String,
    val name: String,
)

/** A recent upload parsed from a YouTube channel's public Atom RSS feed. */
@Serializable
data class YouTubeChannelVideo(
    val id: String,
    val title: String,
    val publishedAtMillis: Long,
    val thumbnail: String? = null,
    val isShort: Boolean = false,
)

/** A YouTube channel the user follows so Tellypad can surface new uploads on Home. */
@Serializable
data class FollowedYouTubeChannel(
    val channelId: String,
    val name: String,
    val latestVideos: List<YouTubeChannelVideo> = emptyList(),
    /** UTC epoch millis when this channel's public RSS feed was last fetched. */
    val checkedAtMillis: Long = 0L,
) {
    val key: String get() = "yt-channel:$channelId"
}

/** Parsed result of a YouTube channel's public Atom RSS feed. */
data class YouTubeFeed(
    val channelId: String,
    val name: String?,
    val videos: List<YouTubeChannelVideo>,
)

/** A surfaced recent upload from a followed YouTube channel for Home's Videos row. */
data class FollowedYouTubeUpdate(
    val channel: FollowedYouTubeChannel,
    val video: YouTubeChannelVideo,
) {
    val key: String get() = "yt-upload:${video.id}"

    fun toYouTubeVideo(): YouTubeVideo = YouTubeVideo(
        id = video.id,
        title = video.title,
        channel = channel.name,
        channelId = channel.channelId,
        thumbnail = video.thumbnail,
    )
}

/** Pure-Kotlin rules for following YouTube channels and parsing their public RSS feeds. */
object YouTubeChannels {
    /** Recent uploads stay surfaced on Home for this many days after publishing before backfilling. */
    const val NEW_WINDOW_DAYS = 14L
    const val NEW_WINDOW_MILLIS = NEW_WINDOW_DAYS * 24L * 60 * 60 * 1000

    /** Minimum interval between background public RSS refreshes for a followed channel. */
    const val REFRESH_INTERVAL_MILLIS = 60L * 60 * 1000L

    /** Number of recent videos cached per channel from its RSS feed. */
    const val MAX_CACHED_VIDEOS = 10

    /** Maximum fresh uploads per channel on Home when total uploads are at or below [ONE_PER_CHANNEL_THRESHOLD]. */
    const val MAX_PER_CHANNEL = 2

    /** Above this many total videos, restrict to at most one upload per channel. */
    const val ONE_PER_CHANNEL_THRESHOLD = 5

    /** Minimum surfaced uploads before backfilling older or additional uploads from followed channels. */
    const val MIN_UPDATES = 6

    /** Maximum hidden video IDs remembered on disk. */
    const val MAX_HIDDEN_VIDEOS = 100

    private val channelIdPattern = Regex("^UC[A-Za-z0-9_-]{22}$")
    private val standardVideoId = Regex("^[A-Za-z0-9_-]{11}$")

    fun isValidChannelId(id: String): Boolean = channelIdPattern.matches(id)

    /** Public YouTube Atom feed URL for [channelId]. Requires a validated channel ID. */
    fun feedUrl(channelId: String): String {
        require(isValidChannelId(channelId)) { "Invalid YouTube channel ID" }
        return "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"
    }

    fun isFollowed(followed: List<FollowedYouTubeChannel>, channelId: String): Boolean =
        followed.any { it.channelId == channelId }

    fun follow(
        followed: List<FollowedYouTubeChannel>,
        channel: FollowedYouTubeChannel,
    ): List<FollowedYouTubeChannel> =
        if (!isValidChannelId(channel.channelId) || isFollowed(followed, channel.channelId)) {
            followed
        } else {
            followed + channel
        }

    fun unfollow(followed: List<FollowedYouTubeChannel>, channelId: String): List<FollowedYouTubeChannel> =
        followed.filterNot { it.channelId == channelId }

    fun needsRefresh(channel: FollowedYouTubeChannel, nowMillis: Long): Boolean =
        channel.checkedAtMillis <= 0L || (nowMillis - channel.checkedAtMillis) >= REFRESH_INTERVAL_MILLIS

    fun applyFeed(
        channel: FollowedYouTubeChannel,
        feed: YouTubeFeed,
        nowMillis: Long,
    ): FollowedYouTubeChannel = channel.copy(
        name = feed.name?.trim()?.ifEmpty { null } ?: channel.name,
        latestVideos = feed.videos.take(MAX_CACHED_VIDEOS),
        checkedAtMillis = nowMillis,
    )

    /** Records a failed or 404 refresh attempt so the channel waits [REFRESH_INTERVAL_MILLIS] while keeping cached uploads. */
    fun markChecked(
        channel: FollowedYouTubeChannel,
        nowMillis: Long,
    ): FollowedYouTubeChannel = channel.copy(checkedAtMillis = nowMillis)

    /**
     * Returns any followed-channel upload IDs completed by [item] so they stay hidden from Up next
     * after [Watching.record] drops them from Continue watching at 95% completion.
     */
    fun completedVideoIds(
        item: WatchItem,
        followed: List<FollowedYouTubeChannel>,
        previous: WatchItem? = null,
    ): Set<String> {
        if (followed.isEmpty() || !YouTubeVideos.isYouTubePackage(item.packageName) || !Watching.isFinished(item)) {
            return emptySet()
        }
        val channelName = item.channel?.trim()?.ifEmpty { null } ?: previous?.channel?.trim()?.ifEmpty { null }
        val videoId = listOf(item.link, item.art, previous?.link, previous?.art)
            .firstNotNullOfOrNull { YouTubeVideos.extractVideoId(it) }
        if (videoId != null) {
            val inCachedFeed = followed.any { ch -> ch.latestVideos.any { it.id == videoId } }
            val matchesFollowedChannel = channelName != null && followed.any { Titles.sameName(it.name, channelName) }
            return if (inCachedFeed || matchesFollowedChannel) setOf(videoId) else emptySet()
        }
        if (item.title.isBlank()) return emptySet()
        val out = LinkedHashSet<String>()
        for (channel in followed) {
            if (channelName != null && !Titles.sameName(channel.name, channelName)) continue
            for (video in channel.latestVideos) {
                if (Titles.sameName(item.title, video.title)) {
                    out += video.id
                }
            }
        }
        return out
    }

    /**
     * Adds valid video IDs in [adding] to [existing], retaining previously remembered IDs
     * (including pre-feed completions) up to [MAX_HIDDEN_VIDEOS] most recent entries.
     */
    fun rememberHiddenVideos(
        existing: Set<String>,
        adding: Collection<String>,
    ): Set<String> {
        val validAdding = adding.filter(YouTubeVideos::isValidVideoId)
        if (validAdding.isEmpty()) return existing
        val retained = existing.filterTo(LinkedHashSet(), YouTubeVideos::isValidVideoId)
        for (id in validAdding) {
            retained.remove(id)
            retained += id
        }
        return if (retained.size > MAX_HIDDEN_VIDEOS) {
            retained.toList().takeLast(MAX_HIDDEN_VIDEOS).toSet()
        } else {
            retained
        }
    }

    /**
     * Parses a YouTube public Atom feed (`https://www.youtube.com/feeds/videos.xml?channel_id=...`),
     * rejecting external entities and malformed XML without leaking feed contents in errors.
     *
     * @throws IOException if [xml] is not a readable Atom feed.
     */
    fun parseFeed(xml: String, fallbackChannelId: String, maxVideos: Int = MAX_CACHED_VIDEOS): YouTubeFeed {
        val reader = FeedHandler()
        try {
            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
                setFeatureSafely("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeatureSafely("http://xml.org/sax/features/external-general-entities", false)
                setFeatureSafely("http://xml.org/sax/features/external-parameter-entities", false)
            }
            factory.newSAXParser().parse(InputSource(StringReader(xml)), reader)
        } catch (e: SAXException) {
            throw IOException("Not a YouTube feed: ${e.javaClass.simpleName}")
        } catch (e: ParserConfigurationException) {
            throw IOException("Can't read XML", e)
        }
        val channelId = reader.channelId?.takeIf(::isValidChannelId) ?: fallbackChannelId
        val videos = reader.videos
            .distinctBy { it.id }
            .sortedByDescending { it.publishedAtMillis }
            .take(maxVideos.coerceAtLeast(0))
        return YouTubeFeed(
            channelId = channelId,
            name = reader.feedTitle?.trim()?.ifEmpty { null },
            videos = videos,
        )
    }

    /**
     * Returns recent uploads for [followed] channels as of [nowMillis], newest first. Prefers up to
     * [maxPerChannel] uploads per channel from the last [NEW_WINDOW_DAYS] days, restricting to one
     * per channel whenever more than [ONE_PER_CHANNEL_THRESHOLD] total uploads are available. When
     * fewer than [minUpdates] fresh uploads exist, backfills with the newest remaining uploads
     * (one per unrepresented channel first). Always excludes uploads in [hiddenVideoIds], videos
     * already in [watching], and omits Shorts when [includeShorts] is false.
     */
    fun updates(
        followed: List<FollowedYouTubeChannel>,
        nowMillis: Long,
        watching: List<WatchItem> = emptyList(),
        hiddenVideoIds: Set<String> = emptySet(),
        maxPerChannel: Int = MAX_PER_CHANNEL,
        minUpdates: Int = MIN_UPDATES,
        includeShorts: Boolean = true,
    ): List<FollowedYouTubeUpdate> {
        if (followed.isEmpty() || maxPerChannel <= 0) return emptyList()
        val watchingYouTube = watching.filter { YouTubeVideos.isYouTubePackage(it.packageName) }
        val watchingIds = HashSet<String>()
        /** The words of each one's title, and of its channel if it's known. */
        val unidentifiedWatching = ArrayList<Pair<List<String>, List<String>?>>()
        for (item in watchingYouTube) {
            val id = YouTubeVideos.extractVideoId(item.link) ?: YouTubeVideos.extractVideoId(item.art)
            if (id != null) {
                watchingIds += id
            } else {
                unidentifiedWatching += Search.words(item.title) to item.channel?.ifBlank { null }?.let(Search::words)
            }
        }
        fun isUnidentified(channel: FollowedYouTubeChannel, video: YouTubeChannelVideo): Boolean {
            if (unidentifiedWatching.isEmpty()) return false
            val title = Search.words(video.title)
            return unidentifiedWatching.any { (watched, by) -> watched == title && (by == null || by == Search.words(channel.name)) }
        }
        fun isEligible(channel: FollowedYouTubeChannel, video: YouTubeChannelVideo): Boolean =
            (includeShorts || !video.isShort) &&
                video.id !in hiddenVideoIds &&
                video.id !in watchingIds &&
                !isUnidentified(channel, video)

        val order = compareByDescending<FollowedYouTubeUpdate> { it.video.publishedAtMillis }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.channel.name }
            .thenBy { it.video.id }

        val freshOnePerChannel = ArrayList<FollowedYouTubeUpdate>()
        val freshExtra = ArrayList<FollowedYouTubeUpdate>()
        val seenFreshIds = HashSet<String>()
        for (channel in followed) {
            val fresh = channel.latestVideos
                .asSequence()
                .filter { video ->
                    val age = nowMillis - video.publishedAtMillis
                    age in 0..NEW_WINDOW_MILLIS && isEligible(channel, video)
                }
                .sortedByDescending { it.publishedAtMillis }
                .take(maxPerChannel)
                .toList()
            for ((index, video) in fresh.withIndex()) {
                if (!seenFreshIds.add(video.id)) continue
                val update = FollowedYouTubeUpdate(channel, video)
                if (index == 0) freshOnePerChannel += update else freshExtra += update
            }
        }
        val out = ArrayList<FollowedYouTubeUpdate>()
        val selectedIds = HashSet<String>()
        val representedChannels = HashSet<String>()
        fun addUpdate(update: FollowedYouTubeUpdate) {
            if (selectedIds.add(update.video.id)) {
                out += update
                representedChannels += update.channel.channelId
            }
        }
        val totalFresh = freshOnePerChannel.size + freshExtra.size
        if (totalFresh > ONE_PER_CHANNEL_THRESHOLD) {
            freshOnePerChannel.sortedWith(order).forEach(::addUpdate)
            if (out.size < ONE_PER_CHANNEL_THRESHOLD) {
                freshExtra.sortedWith(order).take(ONE_PER_CHANNEL_THRESHOLD - out.size).forEach(::addUpdate)
            }
        } else {
            (freshOnePerChannel + freshExtra).sortedWith(order).forEach(::addUpdate)
        }
        if (out.size < minUpdates) {
            val unrepresented = ArrayList<FollowedYouTubeUpdate>()
            val remaining = ArrayList<FollowedYouTubeUpdate>()
            val seenExtraIds = HashSet(selectedIds)
            for (channel in followed) {
                val eligible = channel.latestVideos
                    .asSequence()
                    .filter { video ->
                        video.publishedAtMillis <= nowMillis &&
                            isEligible(channel, video) &&
                            seenExtraIds.add(video.id)
                    }
                    .sortedByDescending { it.publishedAtMillis }
                    .toList()
                for ((index, video) in eligible.withIndex()) {
                    val update = FollowedYouTubeUpdate(channel, video)
                    if (index == 0 && channel.channelId !in representedChannels) {
                        unrepresented += update
                    } else {
                        remaining += update
                    }
                }
            }
            unrepresented.sortWith(order)
            unrepresented.take(minUpdates - out.size).forEach(::addUpdate)
            if (out.size < minUpdates && out.size <= ONE_PER_CHANNEL_THRESHOLD) {
                remaining.sortWith(order)
                remaining.take(minUpdates - out.size).forEach(::addUpdate)
            }
        }
        return out.sortedWith(order)
    }

    private val unsupportedXmlFeatures = ConcurrentHashMap.newKeySet<String>()

    private fun SAXParserFactory.setFeatureSafely(name: String, value: Boolean) {
        if (name in unsupportedXmlFeatures) return
        try {
            setFeature(name, value)
        } catch (e: SAXNotRecognizedException) {
            // Android's Expat SAX parser does not recognize Xerces security feature URIs;
            // resolveEntity() also blocks all external entity resolution.
            if (unsupportedXmlFeatures.add(name)) {
                TellypadLog.event("youtube-feed: XML feature unsupported (%s)", safe(name))
            }
        } catch (e: SAXNotSupportedException) {
            // Expected when the platform parser does not support toggling a feature.
            if (unsupportedXmlFeatures.add(name)) {
                TellypadLog.event("youtube-feed: XML feature unsupported (%s)", safe(name))
            }
        } catch (e: ParserConfigurationException) {
            TellypadLog.failure(e, "youtube-feed: XML feature configuration failed")
        }
    }

    private class FeedHandler : DefaultHandler() {
        var channelId: String? = null
        var feedTitle: String? = null
        val videos = ArrayList<YouTubeChannelVideo>()

        private var inEntry = false
        private var inAuthor = false
        private var entryVideoId: String? = null
        private var entryTitle: String? = null
        private var entryPublishedMillis: Long? = null
        private var entryThumbnail: String? = null
        private var entryIsShort = false
        private var text: StringBuilder? = null

        override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
            InputSource(StringReader(""))

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
            val name = localName?.ifEmpty { null } ?: qName.substringAfter(':')
            when {
                name == "entry" -> {
                    inEntry = true
                    inAuthor = false
                    entryVideoId = null
                    entryTitle = null
                    entryPublishedMillis = null
                    entryThumbnail = null
                    entryIsShort = false
                }
                inEntry && name == "author" -> inAuthor = true
                inEntry && !inAuthor && name == "link" -> {
                    if (YouTubeVideos.isShortUrl(attributes.getValue("href"))) {
                        entryIsShort = true
                    }
                }
                inEntry && name == "thumbnail" && (qName == "media:thumbnail" || uri == MEDIA_NS) -> {
                    if (entryThumbnail == null) {
                        entryThumbnail = YouTubeVideos.normalizeArtUri(attributes.getValue("url"))
                    }
                }
                !inEntry && name == "channelId" && (qName == "yt:channelId" || uri == YT_NS) -> {
                    text = StringBuilder()
                }
                !inEntry && name == "title" && feedTitle == null -> {
                    text = StringBuilder()
                }
                inEntry && !inAuthor && (
                    (name == "videoId" && (qName == "yt:videoId" || uri == YT_NS)) ||
                        (name == "title" && uri != MEDIA_NS && qName != "media:title") ||
                        name == "published"
                    ) -> {
                    text = StringBuilder()
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            text?.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            val name = localName?.ifEmpty { null } ?: qName.substringAfter(':')
            val value = text?.toString()?.trim()
            text = null
            when {
                name == "entry" -> {
                    val id = entryVideoId?.takeIf(YouTubeVideos::isValidVideoId)
                    val title = entryTitle?.takeIf { it.isNotEmpty() }
                    val published = entryPublishedMillis
                    if (id != null && title != null && published != null) {
                        val thumb = if (standardVideoId.matches(id)) YouTubeVideos.thumbnailUrl(id) else entryThumbnail
                        videos += YouTubeChannelVideo(id, title, published, thumb, isShort = entryIsShort)
                    }
                    inEntry = false
                    inAuthor = false
                }
                inEntry && name == "author" -> inAuthor = false
                !inEntry && name == "channelId" && (qName == "yt:channelId" || uri == YT_NS) -> {
                    if (!value.isNullOrEmpty()) channelId = value
                }
                !inEntry && name == "title" && feedTitle == null -> {
                    if (!value.isNullOrEmpty()) feedTitle = value
                }
                inEntry && !inAuthor && name == "videoId" && (qName == "yt:videoId" || uri == YT_NS) -> {
                    if (!value.isNullOrEmpty()) entryVideoId = value
                }
                inEntry && !inAuthor && name == "title" && uri != MEDIA_NS && qName != "media:title" && entryTitle == null -> {
                    if (!value.isNullOrEmpty()) entryTitle = value
                }
                inEntry && !inAuthor && name == "published" -> {
                    if (!value.isNullOrEmpty()) entryPublishedMillis = parseTimestamp(value)
                }
            }
        }

        private fun parseTimestamp(raw: String): Long? = try {
            OffsetDateTime.parse(raw).toInstant().toEpochMilli()
        } catch (e: DateTimeParseException) {
            TellypadLog.failure(e, "youtube-feed: ignoring invalid published timestamp")
            null
        }
    }

    private const val YT_NS = "http://www.youtube.com/xml/schemas/2015"
    private const val MEDIA_NS = "http://search.yahoo.com/mrss/"
}
