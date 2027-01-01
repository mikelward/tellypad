package tv.tellypad.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Base64

/**
 * Self-hosted servers and home network tuners Tellypad can read live TV channels and EPG from
 * without sending anything outside the home network.
 */
@Serializable
enum class LocalTunerKind(
    val label: String,
    val packageName: String,
    val fallbackPackages: List<String> = emptyList(),
    /** Reuses the address and API token of the user's media server when non-null. */
    val mediaServer: MediaServerKind? = null,
    val needsToken: Boolean = false,
    /** True when optional HTTP Basic Auth (`user:password`) may be supplied. */
    val acceptsCredentials: Boolean = false,
) {
    PLEX("Plex", "com.plexapp.android", mediaServer = MediaServerKind.PLEX, needsToken = true),
    JELLYFIN("Jellyfin", "org.jellyfin.androidtv", listOf("org.jellyfin.mobile"), mediaServer = MediaServerKind.JELLYFIN, needsToken = true),
    EMBY("Emby", "tv.emby.embyatv", listOf("com.mb.android"), mediaServer = MediaServerKind.EMBY, needsToken = true),
    HDHOMERUN("HDHomeRun", "com.silicondust.view"),
    TVHEADEND("Tvheadend", "org.tvheadend.tvhclient", acceptsCredentials = true),
    ;

    val packages: List<String> get() = listOf(packageName) + fallbackPackages

    companion object {
        fun forPackage(packageName: String): LocalTunerKind? = entries.firstOrNull { packageName in it.packages }
    }
}

/** This server as somewhere live TV comes from. */
val MediaServerKind.tuner: LocalTunerKind get() = LocalTunerKind.entries.first { it.mediaServer == this }

/** Local configuration for a home live TV server or tuner. [token] is a secret: never logged. */
@Serializable
data class LocalTunerConfig(
    val kind: LocalTunerKind,
    val url: String,
    val token: String = "",
) {
    /** Normalized http(s) base URL without trailing slash, or null if invalid. */
    val normalizedUrl: String? get() = PersonalLibrary.normalizeBaseUrl(url)

    val isReady: Boolean get() = normalizedUrl != null && (!kind.needsToken || token.trim().isNotEmpty())
}

/** One channel read from a home server or tuner, with its upcoming programs. */
@Serializable
data class LocalChannel(
    val id: String,
    val number: String? = null,
    val name: String,
    val link: String? = null,
    val programs: List<GuideProgram> = emptyList(),
)

/** Cached live TV channels and EPG read from a home server or tuner. */
@Serializable
data class LocalGuideData(
    val kind: LocalTunerKind,
    val url: String,
    val readAtMillis: Long,
    val channels: List<LocalChannel>,
) {
    /** False once it's time to read again, or if the clock moved backwards. */
    fun isFresh(now: Long): Boolean = now - readAtMillis in 0 until LocalLiveTv.FRESH
}

/** Pure-Kotlin request builders, response parsers, and guide adapters for local live TV servers and tuners. */
object LocalLiveTv {
    /** Negative channel IDs below all [ListedGuide] ranges so none collides with the TV's own or country guides. */
    const val FIRST_ID = -100_000L

    /** Local LAN guides refresh every 15 minutes when Live TV opens. */
    const val FRESH = 15 * 60_000L

    /** Keep up to 24 hours of programs from local servers so scrolling the 12-hour guide stays full. */
    const val WINDOW = 24 * 60 * 60_000L

    private const val MAX_CHANNELS = 500
    private const val MAX_PROGRAMS = 5_000
    private const val MAX_DESCRIPTION = 2_000

    private val json = Json { ignoreUnknownKeys = true }

    /** Plex DVR list request to discover the server's EPG provider identifier. */
    fun plexDvrsRequest(config: LocalTunerConfig): PersonalLibrary.Request? {
        if (config.kind != LocalTunerKind.PLEX) return null
        val base = config.normalizedUrl ?: return null
        val token = config.token.trim().takeIf { it.isNotEmpty() } ?: return null
        return PersonalLibrary.Request(
            url = "$base/livetv/dvrs",
            headers = mapOf("Accept" to "application/json", "X-Plex-Token" to token),
        )
    }

    /** Plex EPG provider channel list request for [epgIdentifier] (e.g. `tv.plex.providers.epg.cloud:12`). */
    fun plexChannelsRequest(config: LocalTunerConfig, epgIdentifier: String): PersonalLibrary.Request? {
        if (config.kind != LocalTunerKind.PLEX) return null
        val base = config.normalizedUrl ?: return null
        val token = config.token.trim().takeIf { it.isNotEmpty() } ?: return null
        val safeId = sanitizePathSegment(epgIdentifier) ?: return null
        return PersonalLibrary.Request(
            url = "$base/$safeId/lineups/dvr/channels",
            headers = mapOf("Accept" to "application/json", "X-Plex-Token" to token),
        )
    }

    /** Fallback Plex live TV channels request when a provider's DVR lineup endpoint is absent. */
    fun plexFallbackChannelsRequest(config: LocalTunerConfig): PersonalLibrary.Request? {
        if (config.kind != LocalTunerKind.PLEX) return null
        val base = config.normalizedUrl ?: return null
        val token = config.token.trim().takeIf { it.isNotEmpty() } ?: return null
        return PersonalLibrary.Request(
            url = "$base/livetv/epg/channels",
            headers = mapOf("Accept" to "application/json", "X-Plex-Token" to token),
        )
    }

    /** Plex EPG program grid request for [epgIdentifier] over `[fromMillis, untilMillis]`. */
    fun plexGridRequest(
        config: LocalTunerConfig,
        epgIdentifier: String,
        fromMillis: Long,
        untilMillis: Long,
    ): PersonalLibrary.Request? {
        if (config.kind != LocalTunerKind.PLEX) return null
        val base = config.normalizedUrl ?: return null
        val token = config.token.trim().takeIf { it.isNotEmpty() } ?: return null
        val safeId = sanitizePathSegment(epgIdentifier) ?: return null
        val fromSec = fromMillis / 1_000L
        val untilSec = untilMillis / 1_000L
        return PersonalLibrary.Request(
            url = "$base/$safeId/grid?type=1,4&beginsAt<=$untilSec&endsAt>=$fromSec",
            headers = mapOf("Accept" to "application/json", "X-Plex-Token" to token),
        )
    }

    /** Jellyfin or Emby live TV channel list request. */
    fun jellyfinChannelsRequest(config: LocalTunerConfig): PersonalLibrary.Request? {
        if (config.kind != LocalTunerKind.JELLYFIN && config.kind != LocalTunerKind.EMBY) return null
        val base = config.normalizedUrl ?: return null
        val token = config.token.trim().takeIf { it.isNotEmpty() } ?: return null
        return PersonalLibrary.Request(
            url = "$base/LiveTv/Channels?EnableUserData=false&Limit=$MAX_CHANNELS",
            headers = mapOf("Accept" to "application/json", "X-Emby-Token" to token),
        )
    }

    /** Jellyfin or Emby live TV EPG programs request over `[fromMillis, untilMillis]`. */
    fun jellyfinProgramsRequest(
        config: LocalTunerConfig,
        fromMillis: Long,
        untilMillis: Long,
    ): PersonalLibrary.Request? {
        if (config.kind != LocalTunerKind.JELLYFIN && config.kind != LocalTunerKind.EMBY) return null
        val base = config.normalizedUrl ?: return null
        val token = config.token.trim().takeIf { it.isNotEmpty() } ?: return null
        val minEnd = URLEncoder.encode(Instant.ofEpochMilli(fromMillis).toString(), StandardCharsets.UTF_8.name())
        val maxStart = URLEncoder.encode(Instant.ofEpochMilli(untilMillis).toString(), StandardCharsets.UTF_8.name())
        return PersonalLibrary.Request(
            url = "$base/LiveTv/Programs?MinEndDate=$minEnd&MaxStartDate=$maxStart&Fields=Overview&EnableUserData=false&Limit=$MAX_PROGRAMS",
            headers = mapOf("Accept" to "application/json", "X-Emby-Token" to token),
        )
    }

    /** HDHomeRun local tuner channel lineup request. */
    fun hdHomeRunLineupRequest(config: LocalTunerConfig): PersonalLibrary.Request? {
        if (config.kind != LocalTunerKind.HDHOMERUN) return null
        val base = config.normalizedUrl ?: return null
        return PersonalLibrary.Request(
            url = "$base/lineup.json",
            headers = mapOf("Accept" to "application/json"),
        )
    }

    /** Tvheadend channel list request. Sends HTTP Basic Auth only when credentials are configured. */
    fun tvheadendChannelsRequest(config: LocalTunerConfig): PersonalLibrary.Request? {
        if (config.kind != LocalTunerKind.TVHEADEND) return null
        val base = config.normalizedUrl ?: return null
        return PersonalLibrary.Request(
            url = "$base/api/channel/grid?start=0&limit=$MAX_CHANNELS",
            headers = tvheadendHeaders(config.token),
        )
    }

    /** Tvheadend EPG events request. */
    fun tvheadendProgramsRequest(config: LocalTunerConfig): PersonalLibrary.Request? {
        if (config.kind != LocalTunerKind.TVHEADEND) return null
        val base = config.normalizedUrl ?: return null
        return PersonalLibrary.Request(
            url = "$base/api/epg/events/grid?start=0&limit=$MAX_PROGRAMS",
            headers = tvheadendHeaders(config.token),
        )
    }

    private fun tvheadendHeaders(credentials: String): Map<String, String> {
        val trimmed = credentials.trim()
        if (trimmed.isEmpty()) return mapOf("Accept" to "application/json")
        val encoded = Base64.getEncoder().encodeToString(trimmed.toByteArray(StandardCharsets.UTF_8))
        return mapOf("Accept" to "application/json", "Authorization" to "Basic $encoded")
    }

    /** Extracts the first usable Plex EPG provider identifier from `/livetv/dvrs`. */
    fun parsePlexEpgIdentifier(body: String): String? {
        val root = parseObject(body) ?: return null
        val container = root["MediaContainer"] as? JsonObject ?: return null
        val dvrs = container["Dvr"] as? JsonArray ?: return null
        for (entry in dvrs) {
            val dvr = entry as? JsonObject ?: continue
            val epgId = dvr.string("epgIdentifier")
                ?: dvr.string("lineup")?.substringAfter("lineup://")?.substringBefore('/')
            val safe = epgId?.let(::sanitizePathSegment)
            if (safe != null) return safe
        }
        return null
    }

    /** Parses Plex lineup channels from `/{epgIdentifier}/lineups/dvr/channels` or `/livetv/epg/channels`. */
    fun parsePlexChannels(body: String): List<LocalChannel> {
        val root = parseObject(body) ?: return emptyList()
        val container = root["MediaContainer"] as? JsonObject ?: return emptyList()
        val array = (container["Channel"] as? JsonArray)
            ?: (container["Metadata"] as? JsonArray)
            ?: (container["Directory"] as? JsonArray)
            ?: return emptyList()
        val seen = HashSet<String>()
        return array.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            if (obj.bool("enabled") == false) return@mapNotNull null
            val name = obj.string("title") ?: obj.string("callSign") ?: return@mapNotNull null
            val number = obj.string("vcn") ?: obj.string("channelVcn") ?: obj.string("number")
            val id = obj.string("channelIdentifier")
                ?: obj.string("gridKey")
                ?: obj.string("key")
                ?: obj.string("id")
                ?: number
                ?: name
            if (!seen.add(id)) return@mapNotNull null
            LocalChannel(id = id, number = number, name = name)
        }.take(MAX_CHANNELS)
    }

    /**
     * Parses Plex EPG grid airings from `/{epgIdentifier}/grid` and attaches them to [channels],
     * matching by channel identifier, virtual channel number, call sign, or channel title.
     */
    fun attachPlexPrograms(
        channels: List<LocalChannel>,
        gridBody: String,
        fromMillis: Long,
        untilMillis: Long,
    ): List<LocalChannel> {
        val root = parseObject(gridBody) ?: return channels
        val container = root["MediaContainer"] as? JsonObject ?: return channels
        val items = container["Metadata"] as? JsonArray ?: return channels

        val byId = HashMap<String, Int>()
        val byNumber = HashMap<String, Int>()
        val byName = HashMap<String, Int>()
        channels.forEachIndexed { index, ch ->
            byId.putIfAbsent(ch.id, index)
            ch.number?.let { byNumber.putIfAbsent(it.lowercase(), index) }
            byName.putIfAbsent(ch.name.lowercase(), index)
        }
        val programsByIndex = HashMap<Int, MutableList<GuideProgram>>()

        for (entry in items) {
            val obj = entry as? JsonObject ?: continue
            val showTitle = obj.string("grandparentTitle")
            val itemTitle = obj.string("title")
            val title = combineTitle(showTitle, itemTitle) ?: continue
            val description = obj.string("summary")?.take(MAX_DESCRIPTION)
            val genres = (obj["Genre"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.string("tag") }
            val kind = if (obj.string("type") == "movie") {
                ProgramKind.FILM
            } else {
                ProgramKind.of(genres).takeIf { it == ProgramKind.SPORT || it == ProgramKind.NEWS }
            }
            val mediaList = obj["Media"] as? JsonArray
            if (mediaList != null && mediaList.isNotEmpty()) {
                for (mediaEl in mediaList) {
                    val media = mediaEl as? JsonObject ?: continue
                    val startMillis = media.long("beginsAt")?.times(1_000L) ?: continue
                    val endMillis = media.long("endsAt")?.times(1_000L) ?: continue
                    if (endMillis <= maxOf(startMillis, fromMillis) || startMillis >= untilMillis) continue
                    val idx = matchPlexChannel(media, byId, byNumber, byName) ?: continue
                    programsByIndex.getOrPut(idx) { mutableListOf() } += GuideProgram(title, startMillis, endMillis, description, kind = kind, show = showTitle)
                }
            } else {
                val startMillis = obj.long("beginsAt")?.times(1_000L) ?: continue
                val endMillis = obj.long("endsAt")?.times(1_000L) ?: continue
                if (endMillis <= maxOf(startMillis, fromMillis) || startMillis >= untilMillis) continue
                val idx = matchPlexChannel(obj, byId, byNumber, byName) ?: continue
                programsByIndex.getOrPut(idx) { mutableListOf() } += GuideProgram(title, startMillis, endMillis, description, kind = kind, show = showTitle)
            }
        }

        return channels.mapIndexed { index, ch ->
            val list = programsByIndex[index]?.sortedBy { it.startMillis } ?: emptyList()
            ch.copy(programs = list)
        }
    }

    private fun matchPlexChannel(
        obj: JsonObject,
        byId: Map<String, Int>,
        byNumber: Map<String, Int>,
        byName: Map<String, Int>,
    ): Int? {
        obj.string("channelIdentifier")?.let { byId[it] }?.let { return it }
        obj.string("channelGridKey")?.let { byId[it] }?.let { return it }
        obj.string("channelVcn")?.lowercase()?.let { byNumber[it] }?.let { return it }
        obj.string("channelCallSign")?.lowercase()?.let { byName[it] }?.let { return it }
        obj.string("channelTitle")?.lowercase()?.let { byName[it] }?.let { return it }
        return null
    }

    /** Parses Jellyfin or Emby `/LiveTv/Channels` JSON, skipping Radio channels. */
    fun parseJellyfinChannels(body: String): List<LocalChannel> {
        val root = parseObject(body) ?: return emptyList()
        val items = root["Items"] as? JsonArray ?: return emptyList()
        val seen = HashSet<String>()
        return items.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            if (obj.string("ChannelType").equals("Radio", ignoreCase = true)) return@mapNotNull null
            val id = obj.string("Id") ?: return@mapNotNull null
            val name = obj.string("Name") ?: return@mapNotNull null
            if (!seen.add(id)) return@mapNotNull null
            val number = obj.string("Number") ?: obj.string("ChannelNumber")
            LocalChannel(id = id, number = number, name = name)
        }.take(MAX_CHANNELS)
    }

    /** Parses Jellyfin or Emby `/LiveTv/Programs` JSON, grouped by channel ID. */
    fun parseJellyfinPrograms(body: String, fromMillis: Long, untilMillis: Long): Map<String, List<GuideProgram>> {
        val root = parseObject(body) ?: return emptyMap()
        val items = root["Items"] as? JsonArray ?: return emptyMap()
        val byChannel = HashMap<String, MutableList<GuideProgram>>()
        for (entry in items) {
            val obj = entry as? JsonObject ?: continue
            val channelId = obj.string("ChannelId") ?: continue
            val title = combineTitle(obj.string("Name"), obj.string("EpisodeTitle")) ?: continue
            val startMillis = parseIsoMillis(obj.string("StartDate")) ?: continue
            val endMillis = parseIsoMillis(obj.string("EndDate")) ?: continue
            if (endMillis <= maxOf(startMillis, fromMillis) || startMillis >= untilMillis) continue
            val description = obj.string("Overview")?.take(MAX_DESCRIPTION)
            val kind = when {
                obj.bool("IsMovie") == true -> ProgramKind.FILM
                obj.bool("IsSports") == true -> ProgramKind.SPORT
                obj.bool("IsNews") == true -> ProgramKind.NEWS
                else -> null
            }
            byChannel.getOrPut(channelId) { mutableListOf() } += GuideProgram(title, startMillis, endMillis, description, kind = kind, show = obj.string("Name"))
        }
        return byChannel.mapValues { (_, list) -> list.sortedBy { it.startMillis } }
    }

    /** Parses HDHomeRun `/lineup.json`, skipping hidden channels. */
    fun parseHdHomeRunLineup(body: String): List<LocalChannel> {
        val element = try {
            json.parseToJsonElement(body)
        } catch (e: SerializationException) {
            throw e
        }
        val array = element as? JsonArray ?: return emptyList()
        val seen = HashSet<String>()
        return array.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            if (obj.int("Hidden") == 1 || obj.bool("Hidden") == true) return@mapNotNull null
            val number = obj.string("GuideNumber")
            val name = obj.string("GuideName") ?: number ?: return@mapNotNull null
            val id = number ?: name
            if (!seen.add(id)) return@mapNotNull null
            val link = obj.string("URL")?.let(::safeHttpUrl)
            LocalChannel(id = id, number = number, name = name, link = link)
        }.take(MAX_CHANNELS)
    }

    /** Parses Tvheadend `/api/channel/grid` JSON, skipping disabled channels. */
    fun parseTvheadendChannels(body: String, baseUrl: String): List<LocalChannel> {
        val root = parseObject(body) ?: return emptyList()
        val entries = root["entries"] as? JsonArray ?: return emptyList()
        val normalizedBase = PersonalLibrary.normalizeBaseUrl(baseUrl)
        val seen = HashSet<String>()
        return entries.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            if (obj.bool("enabled") == false) return@mapNotNull null
            val uuid = obj.string("uuid") ?: return@mapNotNull null
            val name = obj.string("name") ?: return@mapNotNull null
            if (!seen.add(uuid)) return@mapNotNull null
            val number = obj.string("number")?.takeIf { it != "0" }
            val safeUuid = sanitizePathSegment(uuid)
            val link = if (normalizedBase != null && safeUuid != null) "$normalizedBase/stream/channel/$safeUuid" else null
            LocalChannel(id = uuid, number = number, name = name, link = link)
        }.take(MAX_CHANNELS)
    }

    /** Parses Tvheadend `/api/epg/events/grid` JSON, grouped by `channelUuid`. */
    fun parseTvheadendPrograms(body: String, fromMillis: Long, untilMillis: Long): Map<String, List<GuideProgram>> {
        val root = parseObject(body) ?: return emptyMap()
        val entries = root["entries"] as? JsonArray ?: return emptyMap()
        val byChannel = HashMap<String, MutableList<GuideProgram>>()
        for (entry in entries) {
            val obj = entry as? JsonObject ?: continue
            val channelUuid = obj.string("channelUuid") ?: continue
            val title = obj.string("title") ?: continue
            val startMillis = obj.long("start")?.times(1_000L) ?: continue
            val endMillis = obj.long("stop")?.times(1_000L) ?: continue
            if (endMillis <= maxOf(startMillis, fromMillis) || startMillis >= untilMillis) continue
            val description = (obj.string("description") ?: obj.string("summary") ?: obj.string("subtitle"))?.take(MAX_DESCRIPTION)
            byChannel.getOrPut(channelUuid) { mutableListOf() } += GuideProgram(title, startMillis, endMillis, description, kind = tvheadendKind(obj))
        }
        return byChannel.mapValues { (_, list) -> list.sortedBy { it.startMillis } }
    }

    /** By its broadcast genre, where 0x1? is films and drama alike, so one with an episode number isn't a film. */
    private fun tvheadendKind(event: JsonObject): ProgramKind? {
        val genres = (event["genre"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }
        val isEpisode = event.int("episodeNumber") != null || event.int("seasonNumber") != null
        return when {
            genres.any { it in 0x40..0x4F } -> ProgramKind.SPORT
            genres.any { it in 0x20..0x22 } -> ProgramKind.NEWS
            // 0x15 is soap.
            genres.any { it in 0x10..0x1F && it != 0x15 } && !isEpisode -> ProgramKind.FILM
            else -> null
        }
    }

    /** Converts [data] into Live TV guide rows starting at [now]. */
    fun guide(data: LocalGuideData?, now: Long, reading: Boolean): List<GuideChannel> {
        if (data == null || data.channels.isEmpty()) return emptyList()
        val start = Guide.startAt(now)
        val end = start + Guide.LENGTH
        return rows(data).map { (row, local) ->
            val programs = local.programs.filter { it.endMillis > start && it.startMillis < end }
            Guide.channel(row, null).copy(programs = programs.takeUnless { it.isEmpty() && reading })
        }
    }

    /** Converts [data] into currently-airing [LiveChannel] entries for Search and Sports EPG matching. */
    fun live(data: LocalGuideData?, now: Long): List<LiveChannel> {
        if (data == null || data.channels.isEmpty()) return emptyList()
        val paired = rows(data)
        val programs = paired.flatMap { (row, local) ->
            local.programs.filter { it.endMillis > now }.take(2).map {
                ProgramRow(row.id, it.title, it.startMillis, it.endMillis, thumbnail = it.art, kind = it.kind)
            }
        }
        return LiveTv.build(paired.map { it.first }, programs, now)
    }

    private fun rows(data: LocalGuideData): List<Pair<ChannelRow, LocalChannel>> {
        val sorted = data.channels.sortedWith(
            compareBy<LocalChannel> { numberParts(it.number).getOrElse(0) { Int.MAX_VALUE } }
                .thenBy { numberParts(it.number).getOrElse(1) { 0 } }
                .thenBy { it.name.lowercase() },
        )
        val usedIds = HashSet<Long>(sorted.size)
        return sorted.map { local ->
            var id = stableChannelId(data.kind, local.id)
            while (!usedIds.add(id)) id -= 1L
            ChannelRow(
                id = id,
                number = local.number,
                name = local.name,
                browsable = null,
                type = LiveTv.TYPE_OTHER,
                packageName = data.kind.packageName,
                link = local.link,
            ) to local
        }
    }

    /** Stable negative ID below [FIRST_ID] derived from [kind] and the server's channel [channelId]. */
    internal fun stableChannelId(kind: LocalTunerKind, channelId: String): Long {
        var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
        for (byte in "${kind.name}:$channelId".toByteArray(StandardCharsets.UTF_8)) {
            hash = (hash xor (byte.toLong() and 0xFFL)) * 1099511628211L
        }
        return FIRST_ID - (hash and 0x7FFF_FFFF_FFFFL)
    }

    private fun numberParts(number: String?): List<Int> =
        number.orEmpty().split('.', '-').mapNotNull { it.trim().toIntOrNull() }

    private fun combineTitle(primary: String?, secondary: String?): String? {
        val a = primary.orNull()
        val b = secondary.orNull()
        return when {
            a == null -> b
            b == null || b.equals(a, ignoreCase = true) -> a
            else -> "$a: $b"
        }
    }

    private fun sanitizePathSegment(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.isWhitespace() || it == '/' || it == '\\' || it == '?' || it == '#' }) return null
        if (".." in trimmed) return null
        return trimmed
    }

    private fun safeHttpUrl(raw: String): String? {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        return try {
            trimmed.takeIf { !URI(it).host.isNullOrBlank() }
        } catch (e: URISyntaxException) {
            TellypadLog.failure(e, "local-guide: unreadable channel URL")
            null
        }
    }

    private fun parseIsoMillis(raw: String?): Long? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return try {
            Instant.parse(value).toEpochMilli()
        } catch (_: DateTimeParseException) {
            try {
                OffsetDateTime.parse(value).toInstant().toEpochMilli()
            } catch (e: DateTimeParseException) {
                TellypadLog.failure(e, "local-guide: unreadable program time")
                null
            }
        }
    }

    private fun parseObject(body: String): JsonObject? {
        val element: JsonElement = json.parseToJsonElement(body)
        return element as? JsonObject
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull
            ?: (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.toLongOrNull()

    private fun JsonObject.bool(key: String): Boolean? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        primitive.booleanOrNull?.let { return it }
        return when (primitive.contentOrNull?.trim()) {
            "1", "true" -> true
            "0", "false" -> false
            else -> null
        }
    }
}
