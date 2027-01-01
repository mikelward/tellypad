package tv.tellypad.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One page of subscribed channels returned by YouTube Data API v3 `subscriptions.list`. */
data class YouTubeSubscriptionsPage(
    val channels: List<YouTubeChannelRef>,
    val nextPageToken: String? = null,
)

/**
 * Pure-Kotlin rules for optional per-profile YouTube subscription import (`youtube.readonly`):
 * parsing `subscriptions.list` JSON pages, deciding when daily refresh is due, and merging
 * imported subscriptions into the profile's followed YouTube channels.
 */
object YouTubeSubscriptions {
    /** Refresh connected YouTube subscriptions at most once per day. */
    const val REFRESH_INTERVAL_MILLIS = 24L * 60 * 60 * 1000L

    /** Page size requested from `subscriptions.list` (YouTube API maximum is 50). */
    const val PAGE_SIZE = 50

    /** Cap pages fetched per refresh (500 subscriptions) to keep API traffic bounded. */
    const val MAX_PAGES = 10

    /** OAuth 2.0 read-only scope for reading a user's YouTube subscriptions. */
    const val READONLY_SCOPE = "https://www.googleapis.com/auth/youtube.readonly"

    /** True when [accountName] is linked and a daily refresh is due as of [nowMillis]. */
    fun needsRefresh(accountName: String?, checkedAtMillis: Long, nowMillis: Long): Boolean =
        !accountName.isNullOrBlank() &&
            (checkedAtMillis <= 0L || (nowMillis - checkedAtMillis) >= REFRESH_INTERVAL_MILLIS)

    /**
     * Parses a YouTube Data API v3 `subscriptions.list?part=snippet&mine=true` JSON response.
     * Drops items with invalid channel IDs or blank titles, deduplicating within the page.
     *
     * @throws SerializationException if [json] is not a valid JSON object.
     */
    fun parsePage(json: String): YouTubeSubscriptionsPage {
        val root = Json.parseToJsonElement(json) as? JsonObject
            ?: throw SerializationException("Not a JSON object")
        val nextToken = (root["nextPageToken"] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
        val items = (root["items"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val seen = HashSet<String>()
        val channels = items.mapNotNull { item ->
            val snippet = item["snippet"] as? JsonObject ?: return@mapNotNull null
            val resourceId = snippet["resourceId"] as? JsonObject ?: return@mapNotNull null
            val channelId = (resourceId["channelId"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?.takeIf(YouTubeChannels::isValidChannelId)
                ?: return@mapNotNull null
            val title = (snippet["title"] as? JsonPrimitive)?.contentOrNull
                ?.let(YouTubeVideos::decodeHtmlEntities)
                ?.trim()
                ?.ifEmpty { null }
                ?: return@mapNotNull null
            if (!seen.add(channelId)) return@mapNotNull null
            YouTubeChannelRef(channelId = channelId, name = title)
        }
        return YouTubeSubscriptionsPage(channels = channels, nextPageToken = nextToken)
    }

    /**
     * Merges [imported] subscriptions into [existing] followed channels:
     * - Preserves every existing followed channel (including manually followed channels and their
     *   cached RSS videos and timestamps), updating its display name when [imported] provides one.
     * - Appends newly subscribed channels with valid IDs, deduplicated by channel ID.
     */
    fun merge(
        existing: List<FollowedYouTubeChannel>,
        imported: List<YouTubeChannelRef>,
    ): List<FollowedYouTubeChannel> {
        if (imported.isEmpty()) return existing
        val importedById = LinkedHashMap<String, YouTubeChannelRef>()
        for (ref in imported) {
            val cleanName = ref.name.trim()
            if (YouTubeChannels.isValidChannelId(ref.channelId) && cleanName.isNotEmpty()) {
                importedById.putIfAbsent(ref.channelId, ref.copy(name = cleanName))
            }
        }
        if (importedById.isEmpty()) return existing

        val existingIds = HashSet<String>(existing.size)
        val updated = existing.map { channel ->
            existingIds += channel.channelId
            val fresh = importedById[channel.channelId]
            if (fresh != null && fresh.name != channel.name) channel.copy(name = fresh.name) else channel
        }
        val added = importedById.values
            .filter { it.channelId !in existingIds }
            .map { FollowedYouTubeChannel(channelId = it.channelId, name = it.name) }
        return if (added.isEmpty() && updated == existing) existing else updated + added
    }
}
