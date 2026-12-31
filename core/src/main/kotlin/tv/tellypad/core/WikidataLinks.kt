package tv.tellypad.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Turns Wikidata's streaming-service identifier claims (from `wbgetentities`) into direct deep-link
 * URLs for Android TV apps, so picking a film or show can jump straight to its page instead of
 * opening the app's search screen.
 */
object WikidataLinks {
    private const val NETFLIX_ID = "P1874"
    private const val DISNEY_BROWSE_ID = "P13902"
    private const val DISNEY_MOVIE_ID = "P7595"
    private const val DISNEY_SERIES_ID = "P7596"
    private const val PRIME_VIDEO_ASIN = "P8055"
    private const val PRIME_VIDEO_GTI = "P14462"
    private const val APPLE_MOVIE_ID = "P9586"
    private const val APPLE_SHOW_ID = "P9751"
    private const val HULU_MOVIE_ID = "P6466"
    private const val HULU_SERIES_ID = "P6467"
    private const val BBC_PROGRAMME_ID = "P827"
    private const val MUBI_FILM_ID = "P7299"
    private const val CRUNCHYROLL_SERIES_ID = "P11330"
    private const val HBO_MAX_ID = "P8298"
    private const val TUBI_MOVIE_ID = "P7760"
    private const val TUBI_SERIES_ID = "P7761"
    private const val FANDANGO_VIDEO_ID = "P7334"

    private val QID_PATTERN = Regex("^Q[1-9][0-9]*$")
    // P8298 holds both live (show|movie)/<uuid> IDs and dead pre-2023 urn:hbo:... IDs that redirect
    // to the homepage; accept only live UUID paths so legacy claims fall back to search.
    private val HBO_MAX_UUID_PATTERN =
        Regex("^(show|movie)/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    // YouTube (P1651) is intentionally excluded: on Wikidata film/show items it frequently points
    // to trailers rather than full-length rentals or purchases, so YouTube falls back to search.
    private val SUPPORTED_PACKAGES = setOf(
        "com.netflix.ninja",
        "com.netflix.mediaclient",
        "com.disney.disneyplus",
        "com.amazon.amazonvideo.livingroom",
        "com.amazon.avod.thirdpartyclient",
        "com.apple.atve.androidtv.appletv",
        "com.hulu.livingroomplus",
        "com.hulu.plus",
        "bbc.iplayer.android",
        "uk.co.bbc.iplayer",
        "com.mubi",
        "com.crunchyroll.crunchyroid",
        "com.wbd.stream",
        "com.tubitv",
        "air.com.vudu.air.DownloaderTablet",
    )

    /** True if [qid] is a valid Wikidata item ID such as `Q25188`. */
    fun isValidQid(qid: String): Boolean = QID_PATTERN.matches(qid.trim())

    /** True if Tellypad knows how to build a Wikidata deep link for [packageName]. */
    fun supportsPackage(packageName: String): Boolean = packageName in SUPPORTED_PACKAGES

    /** Wikidata Action API URL for fetching claims for [qid]. */
    fun entityUrl(qid: String): String {
        val clean = qid.trim()
        require(isValidQid(clean)) { "Invalid Wikidata QID" }
        return "https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$clean&props=claims&format=json"
    }

    /**
     * Parses string-valued claims from a `wbgetentities` JSON response for [qid].
     * Prefers statements ranked `preferred` over `normal`, and ignores `deprecated` statements.
     * For [HBO_MAX_ID] (`P8298`), ignores legacy pre-2023 `urn:hbo:...` values so a live UUID
     * statement on the same entity is chosen instead.
     *
     * @throws SerializationException if [json] is not a JSON object.
     */
    fun parseClaims(json: String, qid: String): Map<String, String> {
        val root = Json.parseToJsonElement(json) as? JsonObject
            ?: throw SerializationException("Not a JSON object")
        val entities = root["entities"] as? JsonObject ?: return emptyMap()
        val entity = entities[qid.trim()] as? JsonObject ?: return emptyMap()
        val claims = entity["claims"] as? JsonObject ?: return emptyMap()

        val result = linkedMapOf<String, String>()
        for ((property, statements) in claims) {
            val accept: (String) -> Boolean = if (property == HBO_MAX_ID) ::isLiveHboMaxId else { _ -> true }
            val best = pickBestStringValue(statements as? JsonArray ?: continue, accept) ?: continue
            result[property] = best
        }
        return result
    }

    /**
     * Returns a direct deep-link URL for [packageName] from [claims], or null if none is known.
     */
    fun deepLinkFor(packageName: String, claims: Map<String, String>, isMovie: Boolean): String? = when (packageName) {
        "com.netflix.ninja", "com.netflix.mediaclient" -> claims[NETFLIX_ID]?.let { "https://www.netflix.com/title/${encode(it)}" }
        "com.disney.disneyplus" -> {
            claims[DISNEY_BROWSE_ID]?.let { "https://www.disneyplus.com/browse/${encode(it)}" }
                ?: run {
                    val movie = claims[DISNEY_MOVIE_ID]?.let { "https://www.disneyplus.com/movies/wd/${encode(it)}" }
                    val series = claims[DISNEY_SERIES_ID]?.let { "https://www.disneyplus.com/series/wd/${encode(it)}" }
                    if (isMovie) movie ?: series else series ?: movie
                }
        }
        "com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient" ->
            claims[PRIME_VIDEO_GTI]?.let { "https://app.primevideo.com/detail?gti=${encode(it)}" }
                ?: claims[PRIME_VIDEO_ASIN]?.let { "https://www.primevideo.com/dp/${encode(it)}" }
        "com.apple.atve.androidtv.appletv" -> {
            val movie = claims[APPLE_MOVIE_ID]?.let { "https://tv.apple.com/movie/${encode(it)}" }
            val show = claims[APPLE_SHOW_ID]?.let { "https://tv.apple.com/show/${encode(it)}" }
            if (isMovie) movie ?: show else show ?: movie
        }
        "com.hulu.livingroomplus", "com.hulu.plus" -> {
            val movie = claims[HULU_MOVIE_ID]?.let { "https://www.hulu.com/movie/${encode(it)}" }
            val series = claims[HULU_SERIES_ID]?.let { "https://www.hulu.com/series/${encode(it)}" }
            if (isMovie) movie ?: series else series ?: movie
        }
        "bbc.iplayer.android", "uk.co.bbc.iplayer" -> claims[BBC_PROGRAMME_ID]?.let { "https://www.bbc.co.uk/iplayer/episodes/${encode(it)}" }
        "com.mubi" -> claims[MUBI_FILM_ID]?.let { "https://mubi.com/films/${encode(it)}" }
        "com.crunchyroll.crunchyroid" -> claims[CRUNCHYROLL_SERIES_ID]?.let { "https://www.crunchyroll.com/series/${encode(it)}" }
        "com.wbd.stream" -> claims[HBO_MAX_ID]?.trim()?.takeIf(::isLiveHboMaxId)?.let { "https://play.hbomax.com/$it" }
        "com.tubitv" -> {
            val movie = claims[TUBI_MOVIE_ID]?.let { "https://tubitv.com/movies/${encode(it)}" }
            val series = claims[TUBI_SERIES_ID]?.let { "https://tubitv.com/series/${encode(it)}" }
            if (isMovie) movie ?: series else series ?: movie
        }
        "air.com.vudu.air.DownloaderTablet" -> claims[FANDANGO_VIDEO_ID]?.let { "https://athome.fandango.com/content/browse/details/wd/${encode(it)}" }
        else -> null
    }

    private fun isLiveHboMaxId(value: String): Boolean = HBO_MAX_UUID_PATTERN.matches(value.trim())

    private fun pickBestStringValue(statements: JsonArray, accept: (String) -> Boolean = { true }): String? {
        var normal: String? = null
        for (item in statements) {
            val obj = item as? JsonObject ?: continue
            val rank = (obj["rank"] as? JsonPrimitive)?.contentOrNull ?: "normal"
            if (rank == "deprecated") continue
            val mainsnak = obj["mainsnak"] as? JsonObject ?: continue
            val datavalue = mainsnak["datavalue"] as? JsonObject ?: continue
            val value = (datavalue["value"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && accept(it) }
                ?: continue
            if (rank == "preferred") return value
            if (normal == null) normal = value
        }
        return normal
    }

    private fun encode(value: String): String = URLEncoder.encode(value.trim(), StandardCharsets.UTF_8.name())
}
