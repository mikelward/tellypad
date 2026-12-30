package tv.tellypad.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URI
import java.net.URISyntaxException

/** Latest and next episode dates resolved from TVmaze (`_embedded.previousepisode` / `nextepisode`). */
data class TvMazeEpisodes(
    val lastEpisode: EpisodeInfo? = null,
    val nextEpisode: EpisodeInfo? = null,
) {
    val isEmpty: Boolean get() = lastEpisode == null && nextEpisode == null
}

/**
 * Pure-Kotlin parser and merger for TVmaze API v1 (`https://api.tvmaze.com/`), used as a free,
 * keyless fallback when TMDB is missing `lastEpisode` or `nextEpisode` air dates for a followed
 * TV series.
 */
object TvMaze {
    private val json = Json { ignoreUnknownKeys = true }
    private val showPathPattern = Regex("^/shows/([1-9][0-9]*)/?$")
    private val isoDatePattern = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    /**
     * Extracts a positive TVmaze show ID from a `/lookup/shows?imdb=...` redirect `Location`
     * header, accepting only `api.tvmaze.com/shows/<id>` URLs.
     */
    fun parseShowIdFromRedirect(location: String?): Int? {
        val raw = location?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val uri = try {
            URI(raw)
        } catch (e: URISyntaxException) {
            TellypadLog.failure(e, "tvmaze: ignoring malformed redirect location")
            return null
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return null
        if (!uri.host.equals("api.tvmaze.com", ignoreCase = true)) return null
        if (uri.port != -1) return null
        val match = showPathPattern.matchEntire(uri.path.orEmpty()) ?: return null
        return match.groupValues[1].toIntOrNull()?.takeIf { it > 0 }
    }

    /** Extracts a positive TVmaze show ID from a JSON show object (`{"id": 169, ...}`). */
    fun parseShowIdFromBody(body: String): Int? {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return null
        return (root["id"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
    }

    /**
     * Parses `_embedded.previousepisode` and `_embedded.nextepisode` from a
     * `/shows/<id>?embed[]=previousepisode&embed[]=nextepisode` JSON response.
     */
    fun parseEpisodes(body: String): TvMazeEpisodes {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return TvMazeEpisodes()
        val embedded = root["_embedded"] as? JsonObject ?: return TvMazeEpisodes()
        return TvMazeEpisodes(
            lastEpisode = parseEpisode(embedded["previousepisode"] as? JsonObject),
            nextEpisode = parseEpisode(embedded["nextepisode"] as? JsonObject),
        )
    }

    /**
     * Fills only missing `lastEpisode` or `nextEpisode` fields on [details] from [fallback],
     * leaving any episode dates TMDB already provided untouched.
     */
    fun fillMissing(details: TitleDetails, fallback: TvMazeEpisodes?): TitleDetails {
        if (fallback == null || fallback.isEmpty) return details
        return details.copy(
            lastEpisode = details.lastEpisode ?: fallback.lastEpisode,
            nextEpisode = details.nextEpisode ?: fallback.nextEpisode,
        )
    }

    private fun parseEpisode(obj: JsonObject?): EpisodeInfo? {
        if (obj == null) return null
        val season = (obj["season"] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 1 } ?: return null
        val number = (obj["number"] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 1 } ?: return null
        val airDate = (obj["airdate"] as? JsonPrimitive)?.contentOrNull?.trim()
            ?.takeIf { isoDatePattern.matches(it) } ?: return null
        val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return EpisodeInfo(season = season, episode = number, name = name, airDate = airDate)
    }
}
