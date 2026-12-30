package tv.tellypad.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Self-hosted media servers Tellypad can search for films and shows you own. */
@Serializable
enum class MediaServerKind(val label: String, val packageName: String) {
    PLEX("Plex", "com.plexapp.android"),
    JELLYFIN("Jellyfin", "org.jellyfin.androidtv"),
    EMBY("Emby", "tv.emby.embyatv"),
}

/** Local configuration for a personal media server. [token] is a secret: never logged. */
@Serializable
data class MediaServerConfig(
    val kind: MediaServerKind,
    val url: String,
    val token: String = "",
) {
    /** Normalized http(s) base URL without trailing slash, or null if invalid. */
    val normalizedUrl: String? get() = PersonalLibrary.normalizeBaseUrl(url)

    val isReady: Boolean get() = normalizedUrl != null && token.trim().isNotEmpty()
}

/** One film or show found on the user's personal media server. */
data class LibraryItem(
    val id: String,
    val name: String,
    val year: String? = null,
    val server: MediaServerKind,
) {
    fun toTitle(): Title = Title(id = "${server.name.lowercase()}/$id", name = name, year = year)

    fun toOption(appName: String = server.label): WatchOption = WatchOption(
        serviceName = appName,
        packageName = server.packageName,
        country = "",
        included = true,
        owned = true,
    )
}

/** Pure-Kotlin request builder, response parser, and result merger for Plex, Jellyfin, and Emby. */
object PersonalLibrary {
    const val MAX_RESULTS = 10

    data class Request(val url: String, val headers: Map<String, String>)

    /**
     * Trims [raw], strips trailing slashes, prepends `http://` when no scheme is given,
     * and accepts only valid http:// or https:// URLs with a host.
     */
    fun normalizeBaseUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        val withScheme = if ("://" in trimmed) {
            val lower = trimmed.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
            trimmed
        } else {
            "http://$trimmed"
        }
        val schemeEnd = withScheme.indexOf("://") + 3
        val candidate = withScheme.substring(0, schemeEnd) + withScheme.substring(schemeEnd).trimEnd('/')
        val uri = try {
            java.net.URI(candidate)
        } catch (_: java.net.URISyntaxException) {
            return null
        }
        if (uri.host.isNullOrBlank()) return null
        if (uri.port > 65_535) return null
        return candidate
    }

    /**
     * Builds the search request for [config] and [query]. Always puts the API token in an HTTP
     * header (`X-Plex-Token` or `X-Emby-Token`) rather than the query string.
     */
    fun searchRequest(config: MediaServerConfig, query: String): Request? {
        val base = config.normalizedUrl ?: return null
        val token = config.token.trim().takeIf { it.isNotEmpty() } ?: return null
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        return when (config.kind) {
            MediaServerKind.PLEX -> Request(
                url = "$base/hubs/search?query=$encoded&limit=$MAX_RESULTS",
                headers = mapOf("Accept" to "application/json", "X-Plex-Token" to token),
            )
            MediaServerKind.JELLYFIN, MediaServerKind.EMBY -> Request(
                url = "$base/Items?searchTerm=$encoded&Recursive=true&IncludeItemTypes=Movie,Series&Limit=$MAX_RESULTS",
                headers = mapOf("Accept" to "application/json", "X-Emby-Token" to token),
            )
        }
    }

    /** @throws SerializationException if [json] isn't a valid JSON object. */
    fun parse(kind: MediaServerKind, json: String): List<LibraryItem> = when (kind) {
        MediaServerKind.PLEX -> parsePlex(json)
        MediaServerKind.JELLYFIN, MediaServerKind.EMBY -> parseJellyfinEmby(kind, json)
    }

    /** @throws SerializationException if [json] isn't a valid Plex JSON response. */
    fun parsePlex(json: String): List<LibraryItem> {
        val root = readObject(json)
        val container = root["MediaContainer"] as? JsonObject ?: return emptyList()
        val items = container["Hub"].list().flatMap { hub -> hub["Metadata"].list() } +
            container["Metadata"].list()
        return items.mapNotNull { item ->
            val type = item.text("type")
            if (type != "movie" && type != "show") return@mapNotNull null
            val key = item.text("ratingKey") ?: return@mapNotNull null
            val title = item.text("title") ?: return@mapNotNull null
            val year = (item["year"] as? JsonPrimitive)?.intOrNull?.toString()
            LibraryItem(id = key, name = title, year = year, server = MediaServerKind.PLEX)
        }.distinctBy { it.id }.take(MAX_RESULTS)
    }

    /** @throws SerializationException if [json] isn't a valid Jellyfin or Emby JSON response. */
    fun parseJellyfinEmby(kind: MediaServerKind, json: String): List<LibraryItem> {
        val root = readObject(json)
        return root["Items"].list().mapNotNull { item ->
            val type = item.text("Type")
            if (type != "Movie" && type != "Series") return@mapNotNull null
            val id = item.text("Id") ?: return@mapNotNull null
            val name = item.text("Name") ?: return@mapNotNull null
            val year = (item["ProductionYear"] as? JsonPrimitive)?.intOrNull?.toString()
            LibraryItem(id = id, name = name, year = year, server = kind)
        }.distinctBy { it.id }.take(MAX_RESULTS)
    }

    /** One merged film/show entry ready for SearchModel to wrap in FoundTitle. */
    data class MergedTitle(
        val title: Title,
        val age: String?,
        val options: List<WatchOption>,
        val locating: Boolean,
        /** Every ID this goes by, from TMDB and the server, whichever [title] has. */
        val ids: Set<String> = setOf(title.id),
    )

    /**
     * Merges owned [library] items with [online] TMDB results.
     * A library item merges with an online title only when the name matches ([Titles.sameName]),
     * the years don't disagree (and if multiple online titles share the name, the year must match
     * unambiguously), and each online title is matched at most once.
     * Owned titles come first; [holdStill] keeps them from moving what's already showing.
     */
    fun merge(
        library: List<LibraryItem>,
        online: List<MergedTitle>,
        appLabels: Map<String, String> = emptyMap(),
    ): List<MergedTitle> {
        if (library.isEmpty()) return online
        val matchedByOnlineId = mutableMapOf<String, MergedTitle>()
        val ownedFirst = mutableListOf<MergedTitle>()
        for (item in library) {
            val option = appLabels[item.server.packageName]?.let { item.toOption(it) }
            val candidates = online.filter { it.title.id !in matchedByOnlineId && Titles.sameName(it.title.name, item.name) }
            val tmdb = when {
                candidates.isEmpty() -> null
                item.year != null -> {
                    val exactYear = candidates.filter { it.title.year == item.year }
                    when {
                        exactYear.size == 1 -> exactYear.single()
                        exactYear.isEmpty() && candidates.size == 1 && candidates.single().title.year == null -> candidates.single()
                        else -> null
                    }
                }
                candidates.size == 1 -> candidates.single()
                else -> null
            }
            if (tmdb != null) {
                val options = if (option != null) {
                    listOf(option) + tmdb.options.filterNot { it.packageName == option.packageName }
                } else {
                    tmdb.options
                }
                val enriched = tmdb.copy(options = options, ids = tmdb.ids + item.toTitle().id)
                matchedByOnlineId[tmdb.title.id] = enriched
                ownedFirst += enriched
            } else {
                ownedFirst += MergedTitle(item.toTitle(), age = null, options = listOfNotNull(option), locating = false)
            }
        }
        return ownedFirst + online.filterNot { it.title.id in matchedByOnlineId }
    }

    /**
     * [titles], where anything already in [shown] keeps the ID it was shown with, so the selection stays on it
     * whichever source answers next. With [keepOrder] it keeps its place too, and what's new goes after it.
     */
    fun holdStill(shown: List<MergedTitle>, titles: List<MergedTitle>, keepOrder: Boolean): List<MergedTitle> {
        val held = arrayOfNulls<MergedTitle>(shown.size)
        val taken = mutableSetOf<Int>()
        fun hold(matches: (MergedTitle, MergedTitle) -> Boolean) = shown.forEachIndexed { place, old ->
            val index = if (held[place] == null) titles.indices.firstOrNull { it !in taken && matches(old, titles[it]) } else null
            if (index != null) {
                taken += index
                held[place] = titles[index].copy(title = titles[index].title.copy(id = old.title.id))
            }
        }
        // By the ID shown first, so that two titles never end up with the same one.
        hold { old, new -> old.title.id in new.ids }
        hold { old, new -> old.ids.any { it in new.ids } }
        val still = held.filterNotNull()
        if (keepOrder) return still + titles.filterIndexed { index, _ -> index !in taken }
        val idByOwnIds = still.associate { it.ids to it.title.id }
        return titles.map { new -> idByOwnIds[new.ids]?.let { new.copy(title = new.title.copy(id = it)) } ?: new }
    }

    private fun readObject(json: String): JsonObject =
        Json.parseToJsonElement(json) as? JsonObject ?: throw SerializationException("Not a JSON object")

    private fun JsonElement?.list(): List<JsonObject> =
        (this as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}
