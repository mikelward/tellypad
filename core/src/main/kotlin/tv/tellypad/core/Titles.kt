package tv.tellypad.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** A film or show, as TMDB lists it. */
data class Title(
    /** Such as `movie/123`, which is also its address in TMDB's API. */
    val id: String,
    val name: String,
    val year: String? = null,
    val art: String? = null,
    /** Viewers' score out of 10; null when too few have voted to mean anything. */
    val score: Double? = null,
    val details: TitleDetails? = null,
)

data class TitleDetails(
    val offers: List<Offer> = emptyList(),
    /** Age ratings by country, such as `GB` to `15`. */
    val ages: Map<String, String> = emptyMap(),
)

/** A service that has a title in [country]. */
data class Offer(val provider: String, val country: String, val included: Boolean)

/** A Tellyport region an app can open in: ISO country code, display name, and optional profile ID. */
data class AppRegion(val country: String, val name: String = "", val profileId: String? = null)

/** Somewhere to watch a title that this TV can open. */
data class WatchOption(
    val serviceName: String,
    val packageName: String,
    val country: String,
    val included: Boolean,
    val regionName: String? = null,
    val profileId: String? = null,
)

/** What this TV can watch things with. */
data class Watchable(
    /** The TV's own country. */
    val home: String,
    /** The user's services that are installed, by [Service.id], with the app that opens each. */
    val packages: Map<String, String> = emptyMap(),
    /** The names those apps go by on this TV. */
    val names: Map<String, String> = emptyMap(),
    /** Regions for apps Tellyport opens in another region, by package name (one or more per app). */
    val appRegions: Map<String, List<AppRegion>> = emptyMap(),
    /** Currently active Tellyport country, if any; used to prefer options that avoid a region switch. */
    val activeCountry: String? = null,
    /** Currently active Tellyport profile ID, if any; breaks ties when two profiles share a country. */
    val activeProfileId: String? = null,
    /** Add-on channels the user subscribes to inside another service, by [AddonChannel.id]. */
    val channels: Set<String> = emptySet(),
    /** The plans the user says they have, by [Plan.id]. */
    val plans: Set<String> = emptySet(),
)

object Titles {
    const val MAX_RESULTS = 10

    /**
     * Where to watch [title], best first: included before renting or buying, and without a region
     * switch before with one, one entry per app and region.
     */
    fun options(title: Title, watchable: Watchable): List<WatchOption> {
        val currentCountry = watchable.activeCountry?.takeIf { it.isNotBlank() } ?: watchable.home
        val currentProfile = watchable.activeProfileId?.takeIf { it.isNotBlank() }
        fun regionsFor(packageName: String): List<AppRegion> {
            val mapped = watchable.appRegions[packageName].orEmpty().filter { it.country.isNotBlank() }
            return mapped.ifEmpty { listOf(AppRegion(watchable.home)) }
        }
        return title.details?.offers.orEmpty()
            .flatMap { offer ->
                val direct = Services.forProvider(offer.provider, offer.country, watchable.plans).flatMap { service ->
                    val packageName = watchable.packages[service.id] ?: return@flatMap emptyList()
                    regionsFor(packageName).filter { it.country == offer.country }.map { region ->
                        WatchOption(
                            serviceName = watchable.names[packageName] ?: service.name,
                            packageName = packageName,
                            country = offer.country,
                            included = offer.included,
                            regionName = region.name.ifBlank { null },
                            profileId = region.profileId,
                        )
                    }
                }
                val viaChannel = Services.channelsForProvider(offer.provider).flatMap { channel ->
                    if (channel.id !in watchable.channels) return@flatMap emptyList()
                    val packageName = watchable.packages[channel.hostServiceId] ?: return@flatMap emptyList()
                    val hostName = watchable.names[packageName] ?: channel.hostServiceId
                    regionsFor(packageName).filter { it.country == offer.country }.map { region ->
                        WatchOption(
                            serviceName = "${channel.name} ($hostName)",
                            packageName = packageName,
                            country = offer.country,
                            included = offer.included,
                            regionName = region.name.ifBlank { null },
                            profileId = region.profileId,
                        )
                    }
                }
                direct + viaChannel
            }
            .sortedWith(
                compareBy<WatchOption>(
                    { !it.included },
                    { it.country != currentCountry },
                    { currentProfile != null && it.profileId != currentProfile },
                ),
            )
            .distinctBy { Triple(it.packageName, it.country, it.profileId) }
    }

    /** Two names for the same thing, give or take capitals, accents and punctuation. */
    fun sameName(a: String, b: String): Boolean = Search.words(a) == Search.words(b)
}

/** Reads TMDB's answers. Anything missing or of the wrong kind is left out rather than guessed. */
object Tmdb {
    /** Fewer votes than this say little. */
    private const val ENOUGH_VOTES = 10
    private const val PICTURES = "https://image.tmdb.org/t/p/w300"

    /** @throws kotlinx.serialization.SerializationException if [json] isn't an answer from TMDB. */
    fun search(json: String): List<Title> = read(json).list("results").mapNotNull { item ->
        val type = item.text("media_type")?.takeIf { it == "movie" || it == "tv" } ?: return@mapNotNull null
        val id = (item["id"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
        Title(
            id = "$type/$id",
            name = item.text("title") ?: item.text("name") ?: return@mapNotNull null,
            year = (item.text("release_date") ?: item.text("first_air_date"))?.take(4),
            art = (item.text("backdrop_path") ?: item.text("poster_path"))?.let { PICTURES + it },
            score = (item["vote_average"] as? JsonPrimitive)?.doubleOrNull
                ?.takeIf { it > 0 && ((item["vote_count"] as? JsonPrimitive)?.intOrNull ?: 0) >= ENOUGH_VOTES },
        )
    }.take(Titles.MAX_RESULTS)

    /** @throws kotlinx.serialization.SerializationException if [json] isn't an answer from TMDB. */
    fun details(json: String): TitleDetails {
        val answer = read(json)
        val countries = (answer["watch/providers"] as? JsonObject)?.get("results") as? JsonObject
        val offers = countries.orEmpty().flatMap { (country, ways) ->
            Ways.flatMap { (way, included) ->
                ways.list(way).mapNotNull { it.text("provider_name") }.map { Offer(it, country, included) }
            }
        }
        // Films have a rating for each kind of release; shows have one.
        val films = answer["release_dates"].list("results").mapNotNull { item ->
            val rating = item.list("release_dates").firstNotNullOfOrNull { it.text("certification") }
            item.text("iso_3166_1")?.let { country -> rating?.let { country to it } }
        }
        val shows = answer["content_ratings"].list("results").mapNotNull { item ->
            item.text("iso_3166_1")?.let { country -> item.text("rating")?.let { country to it } }
        }
        return TitleDetails(offers, (films + shows).toMap())
    }

    /** Even a web page reads as JSON of a kind, such as a hotel's sign-in page in TMDB's place. */
    private fun read(json: String): JsonObject =
        Json.parseToJsonElement(json) as? JsonObject ?: throw SerializationException("Not a JSON object")

    private val Ways = listOf("flatrate" to true, "free" to true, "ads" to true, "rent" to false, "buy" to false)

    private fun JsonElement?.list(name: String): List<JsonObject> =
        ((this as? JsonObject)?.get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}
