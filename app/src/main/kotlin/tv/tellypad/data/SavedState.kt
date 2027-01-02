package tv.tellypad.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import tv.tellypad.BuildConfig
import tv.tellypad.core.AppSort
import tv.tellypad.core.AustralianGuide
import tv.tellypad.core.ChannelChoices
import tv.tellypad.core.ListedGuide
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvApp
import tv.tellypad.core.UkGuide
import tv.tellypad.core.UpdateRecord
import tv.tellypad.core.Usage
import tv.tellypad.core.WatchItem
import java.io.InputStream
import java.io.OutputStream

/** Everything Tellypad remembers. It never leaves the TV, except [tmdbKey], which TMDB gets with each search. */
@Serializable
data class SavedState(
    val usage: Map<String, Usage> = emptyMap(),
    /** The dock's package names in order; null until the user changes it. */
    val dock: List<String>? = null,
    /** The apps last seen, so Home has something to draw before Android lists them again. */
    val apps: List<TvApp> = emptyList(),
    /** What apps last shared as part-watched, drawn before the TV is asked again. */
    val shared: List<WatchItem> = emptyList(),
    /** What Tellypad saw playing. */
    val seen: List<WatchItem> = emptyList(),
    /** The videos and films Tellypad saw play to the end, the latest first, so they aren't recommended again. They stay on this TV. */
    val finished: List<WatchItem> = emptyList(),
    /** What the user removed from Continue watching, by [WatchItem.key], and when it was last watched. */
    val hidden: Map<String, Long> = emptyMap(),
    val searchesTitles: Boolean = true,
    /** The user's own key for TMDB. A secret: never logged or shown again. */
    val tmdbKey: String? = null,
    /** The user's own key for OMDb (IMDb, Rotten Tomatoes, Metacritic scores). A secret: never logged or shown again. */
    val omdbKey: String? = null,
    /** The user's own key for YouTube Data API v3 video search. A secret: never logged or shown again. */
    val youtubeKey: String? = null,
    /** The user's own key for Streaming Availability API (Movie of the Night). A secret: never logged or shown again. */
    val streamingAvailabilityKey: String? = null,
    /** Installed services the user doesn't watch, by [tv.tellypad.core.Service.id]. */
    val notMyServices: Set<String> = emptySet(),
    /** The order of Your services, by service ID. Empty until the user moves one. */
    val serviceOrder: List<String> = emptyList(),
    /** Add-on channels subscribed to inside another service, by [tv.tellypad.core.AddonChannel.id]. */
    val myChannels: Set<String> = emptySet(),
    /** Plans the user says they have, by [tv.tellypad.core.Plan.id]. */
    val myPlans: Set<String> = emptySet(),
    /** Whether the Home and mic buttons open Tellypad, once the user also allows it in Android's settings. */
    val homeButton: Boolean = false,
    val micButton: Boolean = false,
    /** Remapped remote button shortcuts (cycle profile or open an app) stored on this TV only. */
    val buttonShortcuts: List<tv.tellypad.core.ButtonShortcut> = emptyList(),
    /** Order of sections on Home; defaults to [tv.tellypad.core.HomeLayout.ACTIVE_SECTIONS]. */
    val homeOrder: List<tv.tellypad.core.HomeSection> = tv.tellypad.core.HomeLayout.ACTIVE_SECTIONS,
    /** Sections the user chose to hide on Home (Apps can never be hidden). */
    val hiddenSections: Set<tv.tellypad.core.HomeSection> = emptySet(),
    val appSort: AppSort = AppSort.MOST_USED,
    /** The user's favorite channels, the order of all of them, and those hidden, by [tv.tellypad.core.GuideChannel.key]. */
    @SerialName("topChannels") val favoriteChannels: List<String> = emptyList(),
    val channelOrder: List<String> = emptyList(),
    val hiddenChannels: Set<String> = emptySet(),
    /** Which personal media server is active, or null when Search doesn't look in one. */
    val activeMediaServer: tv.tellypad.core.MediaServerKind? = null,
    /** Saved address and token per server kind, kept when switching or turning off. Token is a secret: never logged. */
    val mediaServers: Map<tv.tellypad.core.MediaServerKind, tv.tellypad.core.MediaServerConfig> = emptyMap(),
    /** Which home server or tuner is active for Live TV, or null when off. */
    val activeLocalTuner: tv.tellypad.core.LocalTunerKind? = null,
    /** Saved address and optional credentials for standalone local tuners (HDHomeRun, Tvheadend). Never logged. */
    val localTuners: Map<tv.tellypad.core.LocalTunerKind, tv.tellypad.core.LocalTunerConfig> = emptyMap(),
    /** True once the user dismissed the Finish setup banner on Home. */
    val setupBannerDismissed: Boolean = false,
    /** Whether Tellypad looks for a new version by itself. */
    val checksForUpdates: Boolean = true,
    val updates: UpdateRecord = UpdateRecord(),
    /** Epoch millis when any portable setting last changed (local edit or cloud sync pull). */
    val settingsUpdatedAtMillis: Long = 0L,
    /** Epoch millis when each individual portable setting last changed, for per-field LWW cloud sync. */
    val settingsFieldUpdatedAt: Map<String, Long> = emptyMap(),
    /** TV series the user follows on this TV to surface new and upcoming episodes on Home. */
    val followedSeries: List<tv.tellypad.core.FollowedSeries> = emptyList(),
    /** YouTube channels the user follows on this TV to surface recent uploads on Home via RSS. */
    val followedYouTubeChannels: List<tv.tellypad.core.FollowedYouTubeChannel> = emptyList(),
    /** YouTube upload video IDs dismissed from Home without unfollowing the channel. */
    val hiddenYouTubeVideos: Set<String> = emptySet(),
    /** Sports teams and leagues the user follows on this TV to surface live and upcoming games. */
    val followedSports: List<tv.tellypad.core.FollowedSport> = emptyList(),
    /** Last fetched ESPN scoreboard events for followed leagues, drawn immediately when Home opens. */
    val cachedSportEvents: List<tv.tellypad.core.SportEvent> = emptyList(),
    /** UTC epoch millis when each followed league's ESPN scoreboard was last successfully refreshed. */
    val sportsCheckedAtMillis: Map<String, Long> = emptyMap(),
    /** How Tellyport regions are labeled on chips, cards, and subtitles. */
    val regionBadgeStyle: tv.tellypad.core.RegionBadgeStyle = tv.tellypad.core.RegionBadgeStyle.ICON,
    /** Which team comes first on a game's card. */
    val gameTitleStyle: tv.tellypad.core.GameTitleStyle = tv.tellypad.core.GameTitleStyle.AUTO,
    /** Where the user chose to get UK listings from. Without it, the UK channels aren't in Live TV. */
    val ukListings: String? = null,
    /** The same for Australian ones. */
    val australianListings: String? = null,
    /** The same for the guides added since, by [tv.tellypad.core.ListedGuide.id]. */
    val moreListings: Map<String, String> = emptyMap(),
    /** Apps without a TV icon that the user chose to show on Home. */
    val shownApps: Set<String> = emptySet(),
    /** Apps shown by default (TV apps, YouTube, VPN-mapped apps) that the user chose to hide under More. */
    val hiddenApps: Set<String> = emptySet(),
    val openingRows: Boolean = false,
    /** Whether short-form videos (Shorts) appear in Home's Videos row. */
    val showShorts: Boolean = true,
    /** Whether moving past a video in the Videos row or page hides it. */
    val hideScrolledVideos: Boolean = true,
    /** When scrolled-off items are removed: off, when you leave, or immediately. */
    val hideScrolledMode: tv.tellypad.core.HideScrolledMode? = null,
    /** Opt-in: show TMDB recommendations seeded from followed shows, Continue watching, and trending on Home. */
    val tmdbRecommendations: Boolean = false,
    /** Last fetched TMDB recommendations, drawn immediately when Home opens. */
    val cachedTmdbRecommendations: List<tv.tellypad.core.RecommendedTitle> = emptyList(),
    /** UTC epoch millis when TMDB recommendations were last successfully refreshed. */
    val tmdbRecommendationsCheckedAtMillis: Long = 0L,
    /** On-device cache mapping normalized Continue watching titles to resolved TMDB IDs. */
    val watchingTmdbIds: Map<String, String> = emptyMap(),
    /** On-device cache mapping normalized Continue watching YouTube titles to thumbnail URLs (or empty for no match). */
    val watchingYouTubeThumbs: Map<String, String> = emptyMap(),
    /** Recommendation TMDB IDs (or keys) the user hid from Home. */
    val hiddenRecommendations: Set<String> = emptySet(),
    /** What's been saved for later, and what's been dealt with since. It stays on this TV. */
    val watchLater: List<tv.tellypad.core.LaterItem> = emptyList(),
    /** Optional Unlisted/Public YouTube playlist ID linked for this profile's Watch later row. */
    val youtubePlaylistId: String? = null,
    /** Display name of [youtubePlaylistId] read from its Atom feed. */
    val youtubePlaylistName: String? = null,
    /** Cached videos from [youtubePlaylistId]'s public Atom RSS feed (stays on-device). */
    val cachedPlaylistVideos: List<tv.tellypad.core.YouTubeChannelVideo> = emptyList(),
    /** Epoch ms when [youtubePlaylistId]'s Atom feed was last checked. */
    val youtubePlaylistCheckedAtMillis: Long = 0L,
    /** On-device Google account name linked for this profile's optional daily YouTube subscription refresh (never synced or logged). */
    val youtubeAccount: String? = null,
    /** Epoch ms when [youtubeAccount]'s YouTube subscriptions were last refreshed. */
    val youtubeSubscriptionsCheckedAtMillis: Long = 0L,
    /** What to remind the user of in Live TV. */
    val reminders: List<tv.tellypad.core.Reminder> = emptyList(),
    /** Whether the user said not now to reminders over other apps, so as not to ask each time. */
    val declinedReminderBanner: Boolean = false,
    /** Household profiles on this TV. Empty until the user adds a second profile. */
    val profiles: List<tv.tellypad.core.UserProfile> = emptyList(),
    /** Active profile ID in [profiles], or null when only the default single-user state is used. */
    val activeProfileId: String? = null,
    /** Schema version for default setting values so upgrading installs keep their prior defaults. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val defaultsVersion: Int = CURRENT_DEFAULTS_VERSION,
) {
    val activeProfile: tv.tellypad.core.UserProfile?
        get() = tv.tellypad.core.Profiles.active(profiles, activeProfileId)
    val otherProfiles: List<tv.tellypad.core.UserProfile>
        get() = tv.tellypad.core.Profiles.others(profiles, activeProfileId)

    /** Snapshots the active profile's top-level fields so they can be stashed on profile switch. */
    fun currentProfileData(): tv.tellypad.core.ProfileData = tv.tellypad.core.ProfileData(
        usage = usage,
        dock = dock,
        seen = seen,
        finished = finished,
        hidden = hidden,
        homeOrder = homeOrder,
        hiddenSections = hiddenSections,
        appSort = appSort,
        followedSeries = followedSeries,
        followedYouTubeChannels = followedYouTubeChannels,
        hiddenYouTubeVideos = hiddenYouTubeVideos,
        followedSports = followedSports,
        cachedSportEvents = cachedSportEvents,
        sportsCheckedAtMillis = sportsCheckedAtMillis,
        cachedTmdbRecommendations = cachedTmdbRecommendations,
        tmdbRecommendationsCheckedAtMillis = tmdbRecommendationsCheckedAtMillis,
        hiddenRecommendations = hiddenRecommendations,
        shownApps = shownApps,
        hiddenApps = hiddenApps,
        watchLater = watchLater,
        youtubePlaylistId = youtubePlaylistId,
        youtubePlaylistName = youtubePlaylistName,
        cachedPlaylistVideos = cachedPlaylistVideos,
        youtubePlaylistCheckedAtMillis = youtubePlaylistCheckedAtMillis,
        youtubeAccount = youtubeAccount,
        youtubeSubscriptionsCheckedAtMillis = youtubeSubscriptionsCheckedAtMillis,
        favoriteChannels = favoriteChannels,
        channelOrder = channelOrder,
        hiddenChannels = hiddenChannels,
    )

    /** Applies [data] to the active profile's top-level fields while leaving device-level settings intact. */
    fun withProfileData(data: tv.tellypad.core.ProfileData): SavedState = copy(
        usage = data.usage,
        dock = data.dock,
        seen = data.seen,
        finished = data.finished,
        hidden = data.hidden,
        homeOrder = data.homeOrder,
        hiddenSections = data.hiddenSections,
        appSort = data.appSort,
        followedSeries = data.followedSeries,
        followedYouTubeChannels = data.followedYouTubeChannels,
        hiddenYouTubeVideos = data.hiddenYouTubeVideos,
        followedSports = data.followedSports,
        cachedSportEvents = data.cachedSportEvents,
        sportsCheckedAtMillis = data.sportsCheckedAtMillis,
        cachedTmdbRecommendations = data.cachedTmdbRecommendations,
        tmdbRecommendationsCheckedAtMillis = data.tmdbRecommendationsCheckedAtMillis,
        hiddenRecommendations = data.hiddenRecommendations,
        shownApps = data.shownApps,
        hiddenApps = data.hiddenApps,
        watchLater = data.watchLater,
        youtubePlaylistId = data.youtubePlaylistId,
        youtubePlaylistName = data.youtubePlaylistName,
        cachedPlaylistVideos = data.cachedPlaylistVideos,
        youtubePlaylistCheckedAtMillis = data.youtubePlaylistCheckedAtMillis,
        youtubeAccount = data.youtubeAccount,
        youtubeSubscriptionsCheckedAtMillis = data.youtubeSubscriptionsCheckedAtMillis,
        favoriteChannels = data.favoriteChannels,
        channelOrder = data.channelOrder,
        hiddenChannels = data.hiddenChannels,
    )

    /** Clears cached TMDB recommendations and freshness timestamps across active and inactive profiles. */
    fun clearTmdbRecommendationCaches(): SavedState = copy(
        cachedTmdbRecommendations = emptyList(),
        tmdbRecommendationsCheckedAtMillis = 0L,
        profiles = profiles.map { profile ->
            profile.copy(
                data = profile.data.copy(
                    cachedTmdbRecommendations = emptyList(),
                    tmdbRecommendationsCheckedAtMillis = 0L,
                ),
            )
        },
    )

    val channelChoices: ChannelChoices get() = ChannelChoices(favoriteChannels, channelOrder, hiddenChannels)
    val homeLayout: tv.tellypad.core.HomeLayout
        get() = tv.tellypad.core.HomeLayout(homeOrder, hiddenSections).let { layout ->
            tv.tellypad.core.HomeLayout(
                order = layout.normalizedOrder,
                hidden = layout.normalizedHidden,
            )
        }
    /** The user's key, or the one this build came with, if either exists. */
    val usableKey: String? get() = tmdbKey ?: BuildConfig.TMDB_API_KEY.ifEmpty { null }
    val canSearchTitles: Boolean get() = searchesTitles && usableKey != null
    val mediaServer: tv.tellypad.core.MediaServerConfig?
        get() = activeMediaServer?.let { kind -> mediaServers[kind] ?: tv.tellypad.core.MediaServerConfig(kind, "") }
    val canSearchLibrary: Boolean get() = mediaServer?.isReady == true

    /** Active local Live TV server/tuner config, using the media server's address and token for Plex, Jellyfin, and Emby. */
    val localTuner: tv.tellypad.core.LocalTunerConfig?
        get() = activeLocalTuner?.let { kind ->
            val shared = kind.mediaServer?.let { mediaServers[it] }
            if (shared != null) {
                tv.tellypad.core.LocalTunerConfig(kind, shared.url, shared.token)
            } else {
                localTuners[kind] ?: tv.tellypad.core.LocalTunerConfig(kind, "")
            }
        }

    /** Where [guide]'s listings come from, or null if the user hasn't added it. */
    fun listings(guide: ListedGuide): String? = when (guide) {
        UkGuide -> ukListings
        AustralianGuide -> australianListings
        else -> moreListings[guide.id]
    }

    fun withListings(guide: ListedGuide, address: String?): SavedState = when (guide) {
        UkGuide -> copy(ukListings = address)
        AustralianGuide -> copy(australianListings = address)
        else -> copy(moreListings = if (address == null) moreListings - guide.id else moreListings + (guide.id to address))
    }

    val follows: tv.tellypad.core.Follows
        get() = tv.tellypad.core.Follows(followedSeries, followedYouTubeChannels, followedSports)

    /** Follows these instead, dropping games kept for leagues that aren't followed any more. */
    fun withFollows(follows: tv.tellypad.core.Follows): SavedState {
        val leagues = follows.sports.mapTo(HashSet()) { it.leagueId }
        return copy(
            followedSeries = follows.series,
            followedYouTubeChannels = follows.youTubeChannels,
            followedSports = follows.sports,
            cachedSportEvents = cachedSportEvents.filter { it.leagueId in leagues },
            sportsCheckedAtMillis = sportsCheckedAtMillis.filterKeys { it in leagues },
        )
    }

    /** Portable settings snapshot for QR transfer, ADB bootstrap, or cloud sync. */
    fun toSettingsBundle(): tv.tellypad.core.SettingsBundle {
        val activeId = activeProfile?.id
        val syncedProfiles = profiles.map { profile ->
            profile.toSyncedProfile(if (profile.id == activeId) currentProfileData() else profile.data)
        }
        val primary = syncedProfiles.firstOrNull()
        return tv.tellypad.core.SettingsBundle(
            searchesTitles = searchesTitles,
            tmdbKey = tmdbKey,
            omdbKey = omdbKey,
            youtubeKey = youtubeKey,
            streamingAvailabilityKey = streamingAvailabilityKey,
            notMyServices = notMyServices,
            serviceOrder = serviceOrder,
            myChannels = myChannels,
            myPlans = myPlans,
            dock = if (primary != null) primary.dock else dock,
            homeOrder = primary?.homeOrder ?: homeLayout.synced().order,
            hiddenSections = primary?.hiddenSections ?: homeLayout.synced().hidden,
            appSort = primary?.appSort ?: appSort,
            activeMediaServer = activeMediaServer,
            mediaServers = mediaServers,
            activeLocalTuner = activeLocalTuner,
            localTuners = localTuners,
            checksForUpdates = checksForUpdates,
            regionBadgeStyle = regionBadgeStyle,
            gameTitleStyle = gameTitleStyle,
            ukListings = ukListings,
            australianListings = australianListings,
            moreListings = moreListings,
            shownApps = primary?.shownApps ?: shownApps,
            hiddenApps = primary?.hiddenApps ?: hiddenApps,
            openingRows = openingRows,
            showShorts = showShorts,
            hideScrolledVideos = effectiveHideScrolledMode.isEnabled,
            hideScrolledMode = effectiveHideScrolledMode,
            tmdbRecommendations = tmdbRecommendations,
            follows = primary?.follows ?: follows.toSynced(),
            favoriteChannels = primary?.favoriteChannels ?: favoriteChannels,
            youtubePlaylistId = if (primary != null) primary.youtubePlaylistId else youtubePlaylistId?.trim()?.takeIf(tv.tellypad.core.YouTubePlaylists::isValidPlaylistId),
            profiles = syncedProfiles,
            presentFields = tv.tellypad.core.SettingsBundle.KNOWN_SETTING_KEYS,
        )
    }

    /** Effective Hide when scrolled past mode, migrating legacy boolean saved states cleanly. */
    val effectiveHideScrolledMode: tv.tellypad.core.HideScrolledMode
        get() = hideScrolledMode
            ?: if (hideScrolledVideos) tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE else tv.tellypad.core.HideScrolledMode.OFF

    /**
     * Returns a copy with all fields present in [bundle] applied, keeping device-local state intact.
     * Nullable fields explicitly present as `null` in a decoded bundle clear the destination value,
     * while omitted keys preserve the destination value.
     */
    fun applying(bundle: tv.tellypad.core.SettingsBundle): SavedState {
        val clean = bundle.normalized()
        fun <T> pickNullable(key: String, incoming: T?, current: T?): T? =
            if (key in clean.presentFields) incoming else (incoming ?: current)
        val mergedShown = (clean.shownApps ?: shownApps) - clean.hiddenApps.orEmpty()
        val mergedHidden = ((clean.hiddenApps ?: hiddenApps) - mergedShown) - tv.tellypad.core.Home.LIVE_TV
        val nextTmdbRecs = clean.tmdbRecommendations ?: tmdbRecommendations
        val nextNotMyServices = clean.notMyServices ?: notMyServices
        val nextMyChannels = clean.myChannels ?: myChannels
        val nextMyPlans = clean.myPlans ?: myPlans
        val nextLayout = tv.tellypad.core.HomeLayout(homeOrder, hiddenSections).withSynced(clean.homeOrder, clean.hiddenSections)
        val nextHideMode = clean.hideScrolledMode
            ?: clean.hideScrolledVideos?.let {
                if (it) tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE else tv.tellypad.core.HideScrolledMode.OFF
            }
            ?: effectiveHideScrolledMode
        val keepTmdbCache = nextTmdbRecs &&
            nextNotMyServices == notMyServices &&
            nextMyChannels == myChannels &&
            nextMyPlans == myPlans
        val sharedApplied = copy(
            searchesTitles = clean.searchesTitles ?: searchesTitles,
            tmdbKey = pickNullable("tmdbKey", clean.tmdbKey, tmdbKey),
            omdbKey = pickNullable("omdbKey", clean.omdbKey, omdbKey),
            youtubeKey = pickNullable("youtubeKey", clean.youtubeKey, youtubeKey),
            streamingAvailabilityKey = pickNullable("streamingAvailabilityKey", clean.streamingAvailabilityKey, streamingAvailabilityKey),
            notMyServices = nextNotMyServices,
            serviceOrder = clean.serviceOrder ?: serviceOrder,
            myChannels = nextMyChannels,
            myPlans = nextMyPlans,
            activeMediaServer = pickNullable("activeMediaServer", clean.activeMediaServer, activeMediaServer),
            mediaServers = clean.mediaServers ?: mediaServers,
            activeLocalTuner = pickNullable("activeLocalTuner", clean.activeLocalTuner, activeLocalTuner),
            localTuners = clean.localTuners ?: localTuners,
            checksForUpdates = clean.checksForUpdates ?: checksForUpdates,
            regionBadgeStyle = clean.regionBadgeStyle ?: regionBadgeStyle,
            gameTitleStyle = clean.gameTitleStyle ?: gameTitleStyle,
            ukListings = pickNullable("ukListings", clean.ukListings, ukListings),
            australianListings = pickNullable("australianListings", clean.australianListings, australianListings),
            moreListings = clean.moreListings ?: moreListings,
            openingRows = clean.openingRows ?: openingRows,
            showShorts = clean.showShorts ?: showShorts,
            hideScrolledVideos = nextHideMode.isEnabled,
            hideScrolledMode = nextHideMode,
            tmdbRecommendations = nextTmdbRecs,
            cachedTmdbRecommendations = if (keepTmdbCache) cachedTmdbRecommendations else emptyList(),
            tmdbRecommendationsCheckedAtMillis = if (keepTmdbCache) tmdbRecommendationsCheckedAtMillis else 0L,
            watchingTmdbIds = if (nextTmdbRecs) watchingTmdbIds else emptyMap(),
            favoriteChannels = clean.favoriteChannels ?: favoriteChannels,
        )
        val incomingProfiles = clean.profiles
        if (!incomingProfiles.isNullOrEmpty()) {
            val activeId = activeProfile?.id
            val existingById = profiles.associate { profile ->
                profile.id to if (profile.id == activeId) profile.copy(data = currentProfileData()) else profile
            }
            val adoptLocalData = profiles.isEmpty()
            val legacyFavorites = if (incomingProfiles.all { it.favoriteChannels.isEmpty() } && !clean.favoriteChannels.isNullOrEmpty()) {
                clean.favoriteChannels
            } else {
                null
            }
            val legacyPlaylist = if (incomingProfiles.all { it.youtubePlaylistId == null } && clean.youtubePlaylistId != null) {
                clean.youtubePlaylistId
            } else {
                null
            }
            val mergedProfiles = incomingProfiles.mapIndexed { index, synced ->
                val existing = existingById[synced.id]
                    ?: if (adoptLocalData && index == 0) {
                        tv.tellypad.core.UserProfile(
                            synced.id,
                            synced.name,
                            synced.colorIndex,
                            tv.tellypad.core.ProfileAgeRange.ALL,
                            currentProfileData(),
                        )
                    } else {
                        null
                    }
                val effectiveSynced = if (index == 0 && (legacyFavorites != null || legacyPlaylist != null)) {
                    synced.copy(
                        favoriteChannels = legacyFavorites ?: synced.favoriteChannels,
                        youtubePlaylistId = legacyPlaylist ?: synced.youtubePlaylistId,
                    )
                } else {
                    synced
                }
                val merged = effectiveSynced.toUserProfile(existing)
                val ageRangeChanged = existing != null && existing.ageRange != merged.ageRange
                if (keepTmdbCache && !ageRangeChanged) {
                    merged
                } else {
                    merged.copy(
                        data = merged.data.copy(
                            cachedTmdbRecommendations = emptyList(),
                            tmdbRecommendationsCheckedAtMillis = 0L,
                        ),
                    )
                }
            }
            val nextActiveId = activeProfileId?.takeIf { id -> mergedProfiles.any { it.id == id } }
                ?: mergedProfiles.first().id
            val nextActiveData = mergedProfiles.first { it.id == nextActiveId }.data
            return sharedApplied.withProfileData(nextActiveData).copy(
                profiles = mergedProfiles,
                activeProfileId = nextActiveId,
            )
        }
        val nextPlaylistId = pickNullable("youtubePlaylistId", clean.youtubePlaylistId, youtubePlaylistId)
        val keepPlaylistCache = nextPlaylistId != null && nextPlaylistId == youtubePlaylistId
        return sharedApplied.copy(
            dock = pickNullable("dock", clean.dock, dock),
            homeOrder = nextLayout.order,
            hiddenSections = nextLayout.hidden,
            appSort = clean.appSort ?: appSort,
            shownApps = mergedShown,
            hiddenApps = mergedHidden,
            youtubePlaylistId = nextPlaylistId,
            youtubePlaylistName = if (keepPlaylistCache) youtubePlaylistName else null,
            cachedPlaylistVideos = if (keepPlaylistCache) cachedPlaylistVideos else emptyList(),
            youtubePlaylistCheckedAtMillis = if (keepPlaylistCache) youtubePlaylistCheckedAtMillis else 0L,
        ).let { next -> clean.follows?.let { next.withFollows(follows.matching(it)) } ?: next }
    }
    companion object {
        const val CURRENT_DEFAULTS_VERSION = 1
    }
}

object SavedStateSerializer : Serializer<SavedState> {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    override val defaultValue = SavedState()

    override suspend fun readFrom(input: InputStream): SavedState = try {
        val text = input.readBytes().decodeToString()
        val obj = json.parseToJsonElement(text) as? JsonObject
            ?: throw SerializationException("Saved state root is not an object")
        val decoded = json.decodeFromJsonElement(SavedState.serializer(), obj)
        val savedVersion = if ("defaultsVersion" in obj) decoded.defaultsVersion else 0
        if (savedVersion < SavedState.CURRENT_DEFAULTS_VERSION) {
            val openingRows = if ("openingRows" in obj) decoded.openingRows else true
            val hasHideSetting = "hideScrolledVideos" in obj || "hideScrolledMode" in obj
            val hideScrolledMode = if (hasHideSetting) decoded.hideScrolledMode else null
            val hideScrolledVideos = when {
                "hideScrolledVideos" in obj -> decoded.hideScrolledVideos
                hideScrolledMode != null -> hideScrolledMode.isEnabled
                else -> false
            }
            decoded.copy(
                openingRows = openingRows,
                hideScrolledVideos = hideScrolledVideos,
                hideScrolledMode = hideScrolledMode,
                defaultsVersion = SavedState.CURRENT_DEFAULTS_VERSION,
            )
        } else {
            decoded
        }
    } catch (e: SerializationException) {
        // Its message quotes the file, which has keys in it, so only its type goes any further.
        throw CorruptionException("Saved state isn't readable: ${e.javaClass.simpleName}")
    }

    override suspend fun writeTo(t: SavedState, output: OutputStream) {
        output.write(json.encodeToString(SavedState.serializer(), t).encodeToByteArray())
    }
}

fun createSavedState(context: Context, scope: CoroutineScope): DataStore<SavedState> = DataStoreFactory.create(
    serializer = SavedStateSerializer,
    corruptionHandler = ReplaceFileCorruptionHandler { e ->
        TellypadLog.failure(e, "state: saved state was unreadable, starting afresh")
        SavedState()
    },
    scope = scope,
    produceFile = { context.dataStoreFile("state.json") },
)
