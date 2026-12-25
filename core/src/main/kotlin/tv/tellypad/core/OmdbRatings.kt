package tv.tellypad.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Critic and viewer scores from OMDb for one film or show. Null fields are omitted when shown. */
data class ExternalRatings(
    /** IMDb score out of 10, such as `"8.8"`. */
    val imdb: String? = null,
    /** Rotten Tomatoes score, such as `"87%"`. */
    val rottenTomatoes: String? = null,
    /** Metacritic score out of 100, such as `"74"`. */
    val metacritic: String? = null,
) {
    val isEmpty: Boolean get() = imdb == null && rottenTomatoes == null && metacritic == null

    /** Concise single-line summary for TV headers and TalkBack, skipping missing scores. */
    fun format(): String = listOfNotNull(
        imdb?.let { "IMDb $it" },
        rottenTomatoes?.let { "Rotten Tomatoes $it" },
        metacritic?.let { "Metacritic $it" },
    ).joinToString(" · ")
}

/** Result of parsing an OMDb title response. */
sealed interface OmdbResult {
    data class Found(val ratings: ExternalRatings) : OmdbResult
    data object NotFound : OmdbResult
    data object KeyRefused : OmdbResult

    /** The key is fine, but its lookups for today are used up. */
    data object LimitReached : OmdbResult
}

/** Parses OMDb API title responses (`?i=tt...`) and validates IMDb IDs. */
object OmdbRatings {
    private val IMDB_ID = Regex("^tt\\d{6,}$")

    fun isValidImdbId(id: String): Boolean = IMDB_ID.matches(id)

    /** @throws SerializationException if [json] isn't a JSON object. */
    fun parse(json: String): OmdbResult {
        val obj = Json.parseToJsonElement(json) as? JsonObject
            ?: throw SerializationException("Not a JSON object")
        val response = obj.text("Response")
        if (response != null && response.equals("False", ignoreCase = true)) {
            val error = obj.text("Error").orEmpty()
            return when {
                error.contains("limit reached", ignoreCase = true) -> OmdbResult.LimitReached
                error.contains("api key", ignoreCase = true) -> OmdbResult.KeyRefused
                else -> OmdbResult.NotFound
            }
        }
        val ratingsArray = (obj["Ratings"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        fun ratingValue(source: String): String? = ratingsArray
            .firstOrNull { it.text("Source").equals(source, ignoreCase = true) }
            ?.text("Value")
            ?.takeUnless { it.equals("N/A", ignoreCase = true) }

        val imdb = obj.cleanScore("imdbRating")
            ?: ratingValue("Internet Movie Database")?.substringBefore("/")?.trim()?.takeIf { it.isNotEmpty() }
        val rt = ratingValue("Rotten Tomatoes")
        val mc = obj.cleanScore("Metascore")
            ?: ratingValue("Metacritic")?.substringBefore("/")?.trim()?.takeIf { it.isNotEmpty() }

        val parsed = ExternalRatings(imdb = imdb, rottenTomatoes = rt, metacritic = mc)
        return if (parsed.isEmpty) OmdbResult.NotFound else OmdbResult.Found(parsed)
    }

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.cleanScore(name: String): String? =
        text(name)?.takeUnless { it.equals("N/A", ignoreCase = true) }
}
