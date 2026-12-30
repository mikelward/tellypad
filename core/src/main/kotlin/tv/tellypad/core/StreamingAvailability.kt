package tv.tellypad.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One direct link returned by the Streaming Availability API (Movie of the Night). */
data class StreamingLink(
    /** Canonical Tellypad [Service.id] (such as `"iplayer"`, `"itvx"`, `"netflix"`). */
    val serviceId: String,
    /** Uppercase ISO 3166-1 alpha-2 country code (such as `"GB"`, `"US"`, `"AU"`). */
    val country: String,
    /** Verified HTTPS deep link into the service's title or player page. */
    val link: String,
    /** True when included with a subscription or free tier (as opposed to rent/buy). */
    val included: Boolean,
)

/**
 * Pure-Kotlin parser and matcher for Streaming Availability API v4 (`api.movieofthenight.com/v4`)
 * show responses keyed by TMDB ID (`movie/<id>` or `tv/<id>`).
 */
object StreamingAvailability {
    private val json = Json { ignoreUnknownKeys = true }
    private val tmdbIdPattern = Regex("^(movie|tv)/[0-9]+$")

    /** True if [tmdbId] has the expected `movie/<digits>` or `tv/<digits>` shape. */
    fun isValidTmdbId(tmdbId: String): Boolean = tmdbIdPattern.matches(tmdbId)

    /** Maps a Movie of the Night service ID (and country) to Tellypad's canonical [Service.id]. */
    fun mapServiceId(apiServiceId: String, country: String): String? = when (apiServiceId.lowercase()) {
        "netflix" -> "netflix"
        "iplayer", "bbciplayer" -> "iplayer"
        "prime", "amazon" -> "prime"
        "disney", "disneyplus" -> "disney"
        "apple", "appletv" -> "appletv"
        "hulu" -> "hulu"
        "hbo", "hbomax", "max" -> "hbomax"
        "itvx", "itv" -> "itvx"
        "all4", "channel4" -> "channel4"
        "my5", "channel5" -> "channel5"
        "uktvplay", "u" -> "u"
        "stv", "stvplayer" -> "stv"
        "sky", "skygo" -> "skygo"
        "paramount", "paramountplus" -> if (country.equals("US", ignoreCase = true)) "paramount-us" else "paramount-intl"
        "now", "nowtv" -> "now"
        "mubi" -> "mubi"
        "bfi", "bfiplayer" -> "bfi"
        "rakuten", "rakutentv" -> "rakuten"
        "crunchyroll" -> "crunchyroll"
        "iview", "abciview" -> "iview"
        "sbs", "sbsondemand" -> "sbs"
        "7plus" -> "7plus"
        "9now" -> "9now"
        "10play", "tenplay" -> "tenplay"
        "tvnz", "tvnzplus" -> "tvnz"
        "threenow" -> "threenow"
        "ard", "ardmediathek" -> "ard"
        "zdf", "zdfmediathek" -> "zdf"
        "rtlplus", "rtl" -> "rtlplus"
        "joyn" -> if (country.equals("AT", ignoreCase = true)) "joyn-at" else "joyn"
        "orf", "orfon" -> "orfon"
        "servustv" -> "servustv"
        "stan" -> "stan"
        "binge" -> "binge"
        "foxtel", "foxtelnow" -> "foxtel"
        "peacock" -> "peacock"
        "discovery", "discoveryplus" -> "discovery"
        "vudu", "fandango" -> "fandango"
        "youtube" -> "youtube"
        else -> null
    }

    /**
     * Parses `streamingOptions` from a `/shows/{id}` JSON payload.
     *
     * @throws kotlinx.serialization.SerializationException if [body] is not a JSON object.
     */
    fun parseLinks(body: String): List<StreamingLink> {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        val byCountry = root["streamingOptions"] as? JsonObject ?: return emptyList()
        val out = mutableListOf<StreamingLink>()
        for ((rawCountry, value) in byCountry) {
            val country = rawCountry.trim().uppercase()
            if (country.length != 2) continue
            val entries = value as? JsonArray ?: continue
            for (element in entries) {
                val obj = element as? JsonObject ?: continue
                val service = obj["service"] as? JsonObject ?: continue
                val apiId = (service["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val mappedId = mapServiceId(apiId, country) ?: continue
                val rawLink = (obj["link"] as? JsonPrimitive)?.contentOrNull?.trim()
                    ?.takeIf(::isSafeHttpsUrl)
                    ?: (obj["videoLink"] as? JsonPrimitive)?.contentOrNull?.trim()
                        ?.takeIf(::isSafeHttpsUrl)
                    ?: continue
                val type = (obj["type"] as? JsonPrimitive)?.contentOrNull?.lowercase().orEmpty()
                val included = type == "subscription" || type == "free"
                out += StreamingLink(mappedId, country, rawLink, included)
            }
        }
        return out
    }

    /**
     * Picks the best direct link for [packageName] from [links], preferring included
     * (subscription/free) offers over rent/buy links. When [country] is specified, only offers
     * for that country are considered so foreign links are never returned.
     */
    fun bestLinkFor(links: List<StreamingLink>, packageName: String, country: String? = null): String? {
        val serviceId = Services.forPackage(packageName)?.id ?: return null
        val normalizedCountry = country?.trim()?.uppercase()?.takeIf { it.length == 2 }
        val matching = links.filter {
            it.serviceId == serviceId && (normalizedCountry == null || it.country == normalizedCountry)
        }
        if (matching.isEmpty()) return null
        return matching.sortedByDescending { it.included }.first().link
    }

    private fun isSafeHttpsUrl(url: String): Boolean =
        url.startsWith("https://", ignoreCase = true) && url.length > "https://".length && url.none { it.isWhitespace() }
}
