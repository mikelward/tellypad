package tv.tellypad.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Portable snapshot of Tellypad's user settings (keys, services, layout, personal library, what's
 * followed and favorite Live TV channels), excluding device-local history such as app usage, installed apps, and Continue watching.
 *
 * Field names intentionally match `SavedState` so the same JSON file can be imported over the
 * phone QR page, pushed via `scripts/setup-tv.sh --config`, or synced via Firestore.
 */
@Serializable
data class SettingsBundle(
    val version: Int = CURRENT_VERSION,
    val searchesTitles: Boolean? = null,
    val tmdbKey: String? = null,
    val omdbKey: String? = null,
    val youtubeKey: String? = null,
    val streamingAvailabilityKey: String? = null,
    val notMyServices: Set<String>? = null,
    val serviceOrder: List<String>? = null,
    val myChannels: Set<String>? = null,
    val myPlans: Set<String>? = null,
    val dock: List<String>? = null,
    val homeOrder: List<HomeSection>? = null,
    val hiddenSections: Set<HomeSection>? = null,
    val appSort: AppSort? = null,
    val activeMediaServer: MediaServerKind? = null,
    val mediaServers: Map<MediaServerKind, MediaServerConfig>? = null,
    val activeLocalTuner: LocalTunerKind? = null,
    val localTuners: Map<LocalTunerKind, LocalTunerConfig>? = null,
    val checksForUpdates: Boolean? = null,
    val regionBadgeStyle: RegionBadgeStyle? = null,
    val gameTitleStyle: GameTitleStyle? = null,
    val ukListings: String? = null,
    val australianListings: String? = null,
    /** The other guides' listings, by [ListedGuide.id]. */
    val moreListings: Map<String, String>? = null,
    val shownApps: Set<String>? = null,
    val hiddenApps: Set<String>? = null,
    val openingRows: Boolean? = null,
    val showShorts: Boolean? = null,
    val hideScrolledVideos: Boolean? = null,
    val hideScrolledMode: HideScrolledMode? = null,
    val tmdbRecommendations: Boolean? = null,
    /** Followed TV series, YouTube channels and sports, each by its own key, so two TVs' lists merge. */
    val follows: Map<String, SyncedFollow>? = null,
    /** Favorite Live TV channels in order, by [GuideChannel.key]. A TV without one of them just skips it. */
    val favoriteChannels: List<String>? = null,
    /** Linked Unlisted or Public YouTube playlist ID for single-user TVs (primary profile when profiles exist). */
    val youtubePlaylistId: String? = null,
    /** Household profiles on this account, syncing each profile's name, color, dock, layout, app visibility, follows, favorite channels, and YouTube playlist. */
    val profiles: List<SyncedProfile>? = null,
    /** Optional per-field last-modified timestamps carried inside the synced payload JSON. */
    val fieldUpdatedAt: Map<String, Long>? = null,
    /** JSON keys explicitly present in the decoded object, so explicit nulls clear destination fields while omitted keys keep them. */
    @kotlinx.serialization.Transient
    val presentFields: Set<String> = emptySet(),
) {
    companion object {
        const val CURRENT_VERSION = 1
        const val DEFAULT_FILENAME = "tellypad-settings.json"
        val KNOWN_SETTING_KEYS = setOf(
            "searchesTitles",
            "tmdbKey",
            "omdbKey",
            "youtubeKey",
            "streamingAvailabilityKey",
            "notMyServices",
            "serviceOrder",
            "myChannels",
            "myPlans",
            "dock",
            "homeOrder",
            "hiddenSections",
            "appSort",
            "activeMediaServer",
            "mediaServers",
            "activeLocalTuner",
            "localTuners",
            "checksForUpdates",
            "regionBadgeStyle",
            "gameTitleStyle",
            "ukListings",
            "australianListings",
            "moreListings",
            "shownApps",
            "hiddenApps",
            "openingRows",
            "showShorts",
            "hideScrolledVideos",
            "hideScrolledMode",
            "tmdbRecommendations",
            "follows",
            "favoriteChannels",
            "youtubePlaylistId",
            "profiles",
        )

        private val encodeJson = Json {
            prettyPrint = true
            encodeDefaults = true
        }

        private val compactJson = Json { encodeDefaults = false }

        private val decodeJson = Json {
            ignoreUnknownKeys = true
        }

        fun encode(bundle: SettingsBundle): String =
            encodeJson.encodeToString(serializer(), bundle.normalized())

        /** As small as it goes, for the cloud, where there's a limit on size. Leaves out what isn't set. */
        fun encodeCompact(bundle: SettingsBundle): String {
            val normalized = bundle.normalized()
            val set = compactJson.encodeToJsonElement(serializer(), normalized) as kotlinx.serialization.json.JsonObject
            // An explicit null clears a setting on other TVs, so those stay.
            val cleared = normalized.presentFields.filter { it in KNOWN_SETTING_KEYS && it !in set }
            return kotlinx.serialization.json.JsonObject(
                mapOf("version" to kotlinx.serialization.json.JsonPrimitive(normalized.version)) +
                    set + cleared.associateWith { kotlinx.serialization.json.JsonNull },
            ).toString()
        }

        /** Parses and validates a JSON settings bundle, or returns null on invalid JSON / unsupported version. */
        fun decode(raw: String): SettingsBundle? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
            return try {
                val obj = decodeJson.parseToJsonElement(trimmed) as? kotlinx.serialization.json.JsonObject ?: return null
                if ("version" !in obj) return null
                val parsed = decodeJson.decodeFromJsonElement(serializer(), obj)
                if (parsed.version !in 1..CURRENT_VERSION) {
                    TellypadLog.warning("settings: unsupported bundle version")
                    return null
                }
                val normalized = parsed.copy(presentFields = obj.keys).normalized()
                if (!normalized.hasAnySetting()) return null
                normalized
            } catch (e: SerializationException) {
                // kotlinx.serialization's message can quote input JSON near the error, which may contain API keys.
                TellypadLog.warning("settings: unreadable settings bundle (%s)", com.mikelward.androidlog.safe(e.javaClass.simpleName))
                null
            } catch (e: IllegalArgumentException) {
                TellypadLog.warning("settings: invalid settings bundle (%s)", com.mikelward.androidlog.safe(e.javaClass.simpleName))
                null
            }
        }
    }

    /** True if at least one portable setting field is present in this bundle (including explicit nulls). */
    fun hasAnySetting(): Boolean =
        presentFields.any { it in KNOWN_SETTING_KEYS } ||
            searchesTitles != null ||
            tmdbKey != null ||
            omdbKey != null ||
            youtubeKey != null ||
            streamingAvailabilityKey != null ||
            notMyServices != null ||
            serviceOrder != null ||
            myChannels != null ||
            myPlans != null ||
            dock != null ||
            homeOrder != null ||
            hiddenSections != null ||
            appSort != null ||
            activeMediaServer != null ||
            mediaServers != null ||
            activeLocalTuner != null ||
            localTuners != null ||
            checksForUpdates != null ||
            regionBadgeStyle != null ||
            gameTitleStyle != null ||
            ukListings != null ||
            australianListings != null ||
            moreListings != null ||
            shownApps != null ||
            hiddenApps != null ||
            openingRows != null ||
            showShorts != null ||
            hideScrolledVideos != null ||
            hideScrolledMode != null ||
            tmdbRecommendations != null ||
            follows != null ||
            favoriteChannels != null ||
            youtubePlaylistId != null ||
            profiles != null

    /** Trims API keys, normalizes media server URLs, and ensures HomeLayout invariants hold. */
    fun normalized(): SettingsBundle {
        val cleanedServers = mediaServers?.mapValues { (kind, cfg) ->
            val normalizedUrl = cfg.url.trim().let { u ->
                if (u.isEmpty()) "" else PersonalLibrary.normalizeBaseUrl(u) ?: ""
            }
            cfg.copy(kind = kind, url = normalizedUrl, token = cfg.token.trim())
        }
        val cleanedTuners = localTuners?.mapValues { (kind, cfg) ->
            val normalizedUrl = cfg.url.trim().let { u ->
                if (u.isEmpty()) "" else PersonalLibrary.normalizeBaseUrl(u) ?: ""
            }
            cfg.copy(kind = kind, url = normalizedUrl, token = cfg.token.trim())
        }
        val cleanedOrder = homeOrder?.let { HomeLayout(it).synced().order }
        val cleanedHidden = hiddenSections?.let { HomeLayout(hidden = it).synced().hidden }
        val cleanedDock = dock?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct()
        val cleanedShownApps = shownApps?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
        val cleanedHiddenApps = hiddenApps?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            ?.minus(cleanedShownApps.orEmpty())
            ?.minus(Home.LIVE_TV)
        val cleanedProfiles = profiles
            ?.map { it.normalized() }
            ?.filter { it.id.isNotEmpty() }
            ?.distinctBy { it.id }
        val normalizedHideMode = hideScrolledMode
            ?: hideScrolledVideos?.let { if (it) HideScrolledMode.WHEN_YOU_LEAVE else HideScrolledMode.OFF }
        val normalizedHideVideos = normalizedHideMode?.isEnabled ?: hideScrolledVideos
        val cleanedFieldUpdatedAt = fieldUpdatedAt
            ?.filterKeys { it.isNotBlank() }
            ?.filterValues { it > 0L }
            ?.let { map ->
                val legacyTs = map["hideScrolledVideos"]
                if (hideScrolledMode == null && normalizedHideMode != null && legacyTs != null && (map["hideScrolledMode"] ?: 0L) < legacyTs) {
                    map + ("hideScrolledMode" to legacyTs)
                } else {
                    map
                }
            }
            ?.ifEmpty { null }
        val normalizedPresentFields = if (
            hideScrolledMode == null &&
            normalizedHideMode != null &&
            "hideScrolledVideos" in presentFields
        ) {
            presentFields + "hideScrolledMode"
        } else {
            presentFields
        }
        return copy(
            tmdbKey = tmdbKey?.trim()?.ifEmpty { null },
            omdbKey = omdbKey?.trim()?.ifEmpty { null },
            youtubeKey = youtubeKey?.trim()?.ifEmpty { null },
            streamingAvailabilityKey = streamingAvailabilityKey?.trim()?.ifEmpty { null },
            ukListings = ukListings?.let(ListedGuide::address),
            australianListings = australianListings?.let(ListedGuide::address),
            moreListings = moreListings?.mapNotNull { (id, address) -> ListedGuide.address(address)?.let { id to it } }?.toMap(),
            dock = cleanedDock,
            serviceOrder = serviceOrder?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct(),
            homeOrder = cleanedOrder,
            hiddenSections = cleanedHidden,
            mediaServers = cleanedServers,
            localTuners = cleanedTuners,
            shownApps = cleanedShownApps,
            hiddenApps = cleanedHiddenApps,
            hideScrolledVideos = normalizedHideVideos,
            hideScrolledMode = normalizedHideMode,
            follows = follows?.filter { (key, follow) -> follow.key == key },
            favoriteChannels = favoriteChannels?.filter { it.isNotBlank() }?.distinct(),
            youtubePlaylistId = youtubePlaylistId?.trim()?.takeIf(YouTubePlaylists::isValidPlaylistId),
            profiles = cleanedProfiles,
            fieldUpdatedAt = cleanedFieldUpdatedAt,
            presentFields = normalizedPresentFields,
        )
    }
}
