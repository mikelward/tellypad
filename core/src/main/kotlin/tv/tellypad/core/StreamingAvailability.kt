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
    /** True when the offer specifically requires a paid subscription tier (as opposed to free or rent/buy). */
    val requiresSubscription: Boolean = false,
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
                val isSubscription = type == "subscription"
                val included = isSubscription || type == "free"
                out += StreamingLink(mappedId, country, rawLink, included, requiresSubscription = isSubscription)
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

    /**
     * Turns Streaming Availability [links] into [WatchOption]s for apps the user has in [watchable],
     * matching each app's mapped Tellyport regions (or home country when unmapped) and respecting
     * paid-plan selections (such as ITVX Premium and YouTube Premium).
     */
    fun watchOptions(links: List<StreamingLink>, watchable: Watchable): List<WatchOption> {
        fun regionsFor(packageName: String): List<AppRegion> {
            val mapped = watchable.appRegions[packageName].orEmpty().filter { it.country.isNotBlank() }
            return mapped.ifEmpty { listOf(AppRegion(watchable.home)) }
        }
        return links
            .sortedByDescending { it.included }
            .flatMap { link ->
                val packageName = watchable.packages[link.serviceId] ?: return@flatMap emptyList()
                val service = Services.forPackage(packageName)
                val plan = service?.plan
                if (plan != null && link.requiresSubscription && plan.id !in watchable.plans) {
                    return@flatMap emptyList()
                }
                val fallbackName = service?.name ?: link.serviceId
                regionsFor(packageName).filter { it.country.equals(link.country, ignoreCase = true) }.map { region ->
                    WatchOption(
                        serviceName = watchable.names[packageName] ?: fallbackName,
                        packageName = packageName,
                        country = link.country,
                        included = link.included,
                        regionName = region.name.ifBlank { null },
                        profileId = region.profileId,
                        regionIcon = region.icon?.trim()?.ifEmpty { null },
                        directLink = link.link,
                    )
                }
            }
            .distinctBy { Triple(it.packageName, it.country, it.profileId) }
    }

    /**
     * Merges [extra] watch options into [existing], adding any `(packageName, country, profileId)`
     * TMDB missed (and upgrading rent/buy to included if [extra] reports an included offer), then
     * re-sorting with [Titles.options] ordering.
     */
    fun mergeWatchOptions(
        existing: List<WatchOption>,
        extra: List<WatchOption>,
        watchable: Watchable,
    ): List<WatchOption> {
        if (extra.isEmpty()) return existing
        val currentCountry = watchable.activeCountry?.takeIf { it.isNotBlank() } ?: watchable.home
        val currentProfile = watchable.activeProfileId?.takeIf { it.isNotBlank() }
        val byKey = LinkedHashMap<Triple<String, String, String?>, WatchOption>(existing.size + extra.size)
        for (option in existing) {
            byKey[Triple(option.packageName, option.country, option.profileId)] = option
        }
        for (option in extra) {
            val key = Triple(option.packageName, option.country, option.profileId)
            val prev = byKey[key]
            if (prev == null) {
                byKey[key] = option
            } else if (!prev.included && option.included) {
                byKey[key] = prev.copy(included = true, directLink = prev.directLink ?: option.directLink)
            }
        }
        return byKey.values.sortedWith(
            compareBy<WatchOption>(
                { !it.included },
                { it.country != currentCountry },
                { currentProfile != null && it.profileId != currentProfile },
                { watchable.rank(it.packageName) },
            ),
        )
    }

    /** One page of titles returned by `/v4/shows/search/filters` for a streaming service catalog. */
    data class StreamingCatalog(
        val films: List<Title> = emptyList(),
        val shows: List<Title> = emptyList(),
        /** Parsed streaming links per TMDB ID so opening a catalog title needs no second lookup. */
        val linksByTmdbId: Map<String, List<StreamingLink>> = emptyMap(),
        /** True when one of the film/show requests failed while the other succeeded. */
        val partialFailure: Boolean = false,
    ) {
        val isEmpty: Boolean get() = films.isEmpty() && shows.isEmpty()
    }

    /** Maps Tellypad's canonical [Service.id] to Movie of the Night's `catalogs` parameter value. */
    fun apiCatalogId(serviceId: String): String? = when (serviceId.lowercase()) {
        "netflix" -> "netflix"
        "iplayer" -> "iplayer"
        "prime" -> "prime"
        "disney" -> "disney"
        "appletv" -> "apple"
        "hulu" -> "hulu"
        "hbomax" -> "hbo"
        "itvx" -> "itvx"
        "channel4" -> "all4"
        "channel5" -> "my5"
        "u" -> "uktvplay"
        "stv" -> "stv"
        "skygo" -> "sky"
        "paramount-us", "paramount-intl" -> "paramount"
        "now" -> "now"
        "mubi" -> "mubi"
        "bfi" -> "bfi"
        "rakuten" -> "rakuten"
        "crunchyroll" -> "crunchyroll"
        "iview" -> "iview"
        "sbs" -> "sbs"
        "7plus" -> "7plus"
        "9now" -> "9now"
        "tenplay" -> "10play"
        "tvnz" -> "tvnz"
        "threenow" -> "threenow"
        "ard" -> "ard"
        "zdf" -> "zdf"
        "rtlplus" -> "rtlplus"
        "joyn", "joyn-at" -> "joyn"
        "orfon" -> "orf"
        "servustv" -> "servustv"
        "stan" -> "stan"
        "binge" -> "binge"
        "foxtel" -> "foxtel"
        "peacock" -> "peacock"
        "discovery" -> "discovery"
        "fandango" -> "vudu"
        "youtube" -> "youtube"
        else -> null
    }

    /**
     * Builds the `catalogs` filter value for [serviceId] so Browse catalog returns included
     * (subscription/free) titles instead of rent/buy-only titles, respecting paid-plan selections
     * (such as ITVX Premium and YouTube Premium).
     */
    fun apiCatalogFilter(serviceId: String, plans: Set<String> = emptySet()): String? {
        val catalogId = apiCatalogId(serviceId) ?: return null
        val service = Services.all.firstOrNull { it.id == serviceId }
        val plan = service?.plan
        return if (plan != null && plan.id !in plans) {
            "$catalogId.free"
        } else {
            "$catalogId.subscription,$catalogId.free"
        }
    }

    /** Maps [CatalogSort] to Movie of the Night's `order_by` parameter value. */
    fun apiOrderBy(sort: CatalogSort): String = when (sort) {
        CatalogSort.POPULAR -> "popularity_1week"
        CatalogSort.NEW -> "release_date"
        CatalogSort.TOP_RATED -> "rating"
    }

    /** Maps [CatalogGenre] to Movie of the Night's `genres` parameter value. */
    fun apiGenreId(genre: CatalogGenre): String = when (genre) {
        CatalogGenre.ACTION -> "action"
        CatalogGenre.ANIMATION -> "animation"
        CatalogGenre.COMEDY -> "comedy"
        CatalogGenre.CRIME -> "crime"
        CatalogGenre.DOCUMENTARY -> "documentary"
        CatalogGenre.DRAMA -> "drama"
        CatalogGenre.FAMILY -> "family"
        CatalogGenre.HORROR -> "horror"
        CatalogGenre.SCI_FI_FANTASY -> "scifi"
        CatalogGenre.THRILLER -> "thriller"
    }

    /**
     * Parses a `/v4/shows/search/filters` JSON response into films, shows, and per-title
     * [StreamingLink]s.
     *
     * @throws kotlinx.serialization.SerializationException if [body] is not valid JSON.
     */
    fun parseCatalog(body: String): StreamingCatalog {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return StreamingCatalog()
        val entries = root["shows"] as? JsonArray ?: return StreamingCatalog()
        val films = mutableListOf<Title>()
        val shows = mutableListOf<Title>()
        val linksByTmdbId = LinkedHashMap<String, List<StreamingLink>>()
        for (element in entries) {
            val obj = element as? JsonObject ?: continue
            val tmdbId = (obj["tmdbId"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?.takeIf(::isValidTmdbId) ?: continue
            val name = (obj["title"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() } ?: continue
            val isMovie = tmdbId.startsWith("movie/")
            val yearInt = ((obj["releaseYear"] ?: obj["firstAirYear"]) as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
            val year = yearInt?.takeIf { it in 1888..2100 }?.toString()
            val rating = (obj["rating"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
            val score = rating?.takeIf { it in 1.0..100.0 }?.div(10.0)
            val art = parsePosterUrl(obj["imageSet"] as? JsonObject)
            val title = Title(id = tmdbId, name = name, year = year, art = art, score = score)
            if (isMovie) films += title else shows += title
            val links = parseLinksObject(obj["streamingOptions"] as? JsonObject)
            if (links.isNotEmpty()) linksByTmdbId[tmdbId] = links
        }
        return StreamingCatalog(films = films, shows = shows, linksByTmdbId = linksByTmdbId)
    }

    private fun parsePosterUrl(imageSet: JsonObject?): String? {
        if (imageSet == null) return null
        val vertical = imageSet["verticalPoster"] as? JsonObject
        val horizontal = imageSet["horizontalPoster"] as? JsonObject
        val candidates = listOf(
            vertical?.get("w360"),
            vertical?.get("w240"),
            vertical?.get("w480"),
            horizontal?.get("w480"),
            horizontal?.get("w360"),
        )
        return candidates
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
            .firstOrNull(::isSafeHttpsUrl)
    }

    private fun parseLinksObject(byCountry: JsonObject?): List<StreamingLink> {
        if (byCountry == null) return emptyList()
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
                val isSubscription = type == "subscription"
                val included = isSubscription || type == "free"
                out += StreamingLink(mappedId, country, rawLink, included, requiresSubscription = isSubscription)
            }
        }
        return out
    }

    private fun isSafeHttpsUrl(url: String): Boolean =
        url.startsWith("https://", ignoreCase = true) && url.length > "https://".length && url.none { it.isWhitespace() }
}
