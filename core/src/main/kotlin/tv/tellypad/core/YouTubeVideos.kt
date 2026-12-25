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
) {
    val watchUrl: String get() = "https://www.youtube.com/watch?v=$id"
}

/** Parses YouTube Data API v3 search and error responses. */
object YouTubeVideos {
    private val json = Json { ignoreUnknownKeys = true }
    private val validVideoId = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val htmlEntity = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")

    fun isValidVideoId(id: String): Boolean = validVideoId.matches(id)

    fun parse(body: String): List<YouTubeVideo> {
        val response = json.decodeFromString(SearchResponse.serializer(), body)
        val seen = LinkedHashSet<String>()
        return response.items.mapNotNull { item ->
            val id = item.id?.videoId?.trim().orEmpty()
            val snippet = item.snippet ?: return@mapNotNull null
            val title = decodeHtmlEntities(snippet.title.orEmpty()).trim()
            if (!isValidVideoId(id) || title.isEmpty() || !seen.add(id)) return@mapNotNull null
            val channel = decodeHtmlEntities(snippet.channelTitle.orEmpty()).trim()
            val thumbnail = listOfNotNull(
                snippet.thumbnails?.high?.url,
                snippet.thumbnails?.medium?.url,
                snippet.thumbnails?.default?.url,
            ).map { it.trim() }.firstOrNull { it.startsWith("https://") }
            val publishedAt = ReleaseDates.normalizeIsoDate(snippet.publishedAt)
            YouTubeVideo(id = id, title = title, channel = channel, thumbnail = thumbnail, publishedAt = publishedAt)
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
    private data class VideoId(val videoId: String? = null)

    @Serializable
    private data class Snippet(
        val title: String? = null,
        val channelTitle: String? = null,
        val thumbnails: Thumbnails? = null,
        val publishedAt: String? = null,
    )

    @Serializable
    private data class Thumbnails(
        val high: Thumbnail? = null,
        val medium: Thumbnail? = null,
        val default: Thumbnail? = null,
    )

    @Serializable
    private data class Thumbnail(val url: String? = null)

    @Serializable
    private data class ErrorEnvelope(val error: ApiError? = null)

    @Serializable
    private data class ApiError(val errors: List<ErrorDetail> = emptyList(), val details: List<ErrorDetail> = emptyList())

    @Serializable
    private data class ErrorDetail(val reason: String? = null)
}
