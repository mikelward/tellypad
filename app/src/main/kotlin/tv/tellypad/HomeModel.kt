package tv.tellypad

import androidx.datastore.core.DataStore
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.tellypad.core.AppSort
import tv.tellypad.core.FollowedSeries
import tv.tellypad.core.FollowedSport
import tv.tellypad.core.FollowedUpdate
import tv.tellypad.core.Following
import tv.tellypad.core.Guide
import tv.tellypad.core.GuideChannel
import tv.tellypad.core.Home
import tv.tellypad.core.HomeApps
import tv.tellypad.core.ListedGuide
import tv.tellypad.core.SportEvent
import tv.tellypad.core.Sports
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.Title
import tv.tellypad.core.Titles
import tv.tellypad.core.TvApp
import tv.tellypad.core.UpdateRecord
import tv.tellypad.core.Usage
import tv.tellypad.core.WatchItem
import tv.tellypad.core.Watchable
import tv.tellypad.core.Watching
import tv.tellypad.core.WatchLater
import tv.tellypad.core.tuner
import tv.tellypad.data.SavedState
import tv.tellypad.data.SportsSource
import tv.tellypad.data.TitleSource
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

data class HomeState(
    val watching: List<WatchItem>,
    val apps: HomeApps,
    val searchesTitles: Boolean = false,
    val layout: tv.tellypad.core.HomeLayout = tv.tellypad.core.HomeLayout(),
    val following: List<FollowedUpdate> = emptyList(),
    val youtubeUpdates: List<tv.tellypad.core.FollowedYouTubeUpdate> = emptyList(),
    val followedSports: List<FollowedSport> = emptyList(),
    val sportEvents: List<SportEvent> = emptyList(),
    val sportsCheckedAtMillis: Map<String, Long> = emptyMap(),
    val snapshotAtMillis: Long = 0L,
    val visitId: Long = 0L,
    val later: List<tv.tellypad.core.LaterItem> = emptyList(),
    /** Everything put off or dealt with, by [tv.tellypad.core.LaterItem.key], which the other rows leave out. */
    val laterKeys: Set<String> = emptySet(),
    /** TMDB IDs looked up for Continue watching, by [tv.tellypad.core.Recommendations.watchingSeedKey]. */
    val watchingIds: Map<String, String> = emptyMap(),
    /** Video the user just returned from watching, kept visible for this visit until moved past or hidden. */
    val keptOpenedVideo: tv.tellypad.core.OpenedVideo? = null,
    /** Precomputed YouTube video IDs from [youtubeUpdates] that Tellypad has seen finish. */
    val watchedUploadIds: Set<String> = emptySet(),
    /** Precomputed [LaterItem.key] values from [later] that Tellypad has seen finish. */
    val watchedLaterKeys: Set<String> = emptySet(),
)

/** The recommendations on Home. They don't leave out what's been saved for later since [home] came up. */
internal fun recommendedOnHome(
    home: HomeState,
    saved: SavedState,
    watchable: Watchable,
    sharedCatalog: List<tv.tellypad.core.SharedProgram> = emptyList(),
): List<tv.tellypad.core.RecommendedTitle> {
    val installed = home.apps.all.mapTo(HashSet()) { it.packageName }
    val appNames = home.apps.all.associate { it.packageName to it.label }
    val allowedPackages = watchable.packages.values.toSet()
    val localAll = tv.tellypad.core.Recommendations.fromSharedPrograms(
        programs = sharedCatalog,
        appNames = appNames,
        appRegions = watchable.appRegions,
        allowedServicePackages = allowedPackages,
    )
    val tmdbAll = if (saved.tmdbRecommendations && saved.usableKey != null) {
        saved.cachedTmdbRecommendations.filter { it.packageName in installed }
    } else {
        emptyList()
    }
    val watching = home.watching + home.later.mapNotNull { it.watching }
    val followedIds = saved.followedSeries.mapTo(HashSet()) { it.tmdbId }
    val followedSeries = (saved.followedSeries + home.following.map { it.series }).distinctBy { it.tmdbId }
    val (localVideos, localMedia) = localAll.partition(tv.tellypad.core.Recommendations::isVideo)
    val (localMovies, localShows) = localMedia.partition(tv.tellypad.core.Recommendations::isMovie)
    val (tmdbMovies, tmdbShows) = tmdbAll.partition(tv.tellypad.core.Recommendations::isMovie)
    val keptVideo = home.keptOpenedVideo
    val hiddenRecIds = keptVideo?.recommendationKey?.let { saved.hiddenRecommendations - it } ?: saved.hiddenRecommendations
    val showsWatching = if (keptVideo == null) watching else watching.filterNot(keptVideo::matchesWatchItem)
    val shows = tv.tellypad.core.Recommendations.blend(
        local = localShows,
        tmdb = tmdbShows,
        watching = showsWatching,
        allowedTmdbPackages = allowedPackages,
        followedIds = followedIds,
        followedSeries = followedSeries,
        hiddenIds = hiddenRecIds,
        watchable = watchable,
        maxLocalPerApp = tv.tellypad.core.Recommendations.MAX_LOCAL_PER_APP,
    )
    val (finishedMovies, finishedVideos) = saved.finished.partition { it.isMovie == true }
    val moviesWatching = if (keptVideo == null) {
        watching + finishedMovies
    } else {
        (watching + finishedMovies).filterNot(keptVideo::matchesWatchItem)
    }
    val movies = tv.tellypad.core.Recommendations.blend(
        local = localMovies,
        tmdb = tmdbMovies,
        watching = moviesWatching,
        allowedTmdbPackages = allowedPackages,
        followedIds = followedIds,
        followedSeries = followedSeries,
        hiddenIds = hiddenRecIds,
        watchable = watchable,
        maxLocalPerApp = tv.tellypad.core.Recommendations.MAX_LOCAL_PER_APP,
    )
    val videoWatching = if (keptVideo == null) {
        watching + finishedVideos
    } else {
        (watching + finishedVideos).filterNot(keptVideo::matchesWatchItem)
    }
    val hiddenVideoIds = keptVideo?.videoId?.let { saved.hiddenYouTubeVideos - it } ?: saved.hiddenYouTubeVideos
    val videos = tv.tellypad.core.Recommendations.blendVideos(
        local = localVideos,
        watching = videoWatching,
        uploads = home.youtubeUpdates,
        watchLater = saved.watchLater + home.later,
        hiddenVideoIds = hiddenVideoIds,
        hiddenIds = hiddenRecIds,
        watchable = watchable,
        maxLocalPerApp = tv.tellypad.core.Recommendations.MAX_ITEMS_PER_KIND,
        includeShorts = saved.showShorts,
    )
    return shows + movies + videos
}

private val SavedState.remembersPlaying get() = seen.isNotEmpty() || finished.isNotEmpty()
private val tv.tellypad.core.ProfileData.remembersPlaying get() = seen.isNotEmpty() || finished.isNotEmpty()

/** What Home shows and the changes it makes. Lives as long as the process, like the launcher itself. */
class HomeModel(
    private val saved: DataStore<SavedState>,
    private val installedApps: Flow<List<TvApp>>,
    private val scope: CoroutineScope,
    /** What apps share as part-watched; null when the TV won't say. */
    private val sharedWatching: suspend () -> List<WatchItem>? = { emptyList() },
    private val mayRememberPlaying: () -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
    /** Tellypad's own places, which Home shows among the apps. */
    private val builtIn: List<TvApp> = emptyList(),
    /** Packages mapped to a Tellyport VPN profile, shown on Home by default even without a TV icon. */
    private val vpnMappedPackages: Flow<Set<String>> = kotlinx.coroutines.flow.flowOf(emptySet()),
) {
    /** The opens that order the apps, and what was being watched, as they stood [at] a moment. */
    private data class Snapshot(
        val usage: Map<String, Usage>,
        val shared: List<WatchItem>,
        val seen: List<WatchItem>,
        val followed: List<FollowedSeries>,
        val followedYouTubeChannels: List<tv.tellypad.core.FollowedYouTubeChannel>,
        val followedSports: List<FollowedSport>,
        val sportEvents: List<SportEvent>,
        val sportsCheckedAtMillis: Map<String, Long>,
        val at: Long,
        val visitId: Long,
        /** What in Watch later had been started by then. See [WatchLater.asOf]. */
        val startedLater: Set<Pair<String, Long>>,
        val youtubePlaylistId: String? = null,
        val youtubePlaylistName: String? = null,
        val cachedPlaylistVideos: List<tv.tellypad.core.YouTubeChannelVideo> = emptyList(),
        val watchingIds: Map<String, String> = emptyMap(),
        val keptOpenedVideo: tv.tellypad.core.OpenedVideo? = null,
    )

    private data class Choices(
        val dock: List<String>?,
        val hidden: Map<String, Long>,
        val searchesTitles: Boolean,
        val layout: tv.tellypad.core.HomeLayout,
        val appSort: AppSort,
        val followedIds: Set<String>,
        val followedYouTubeChannelIds: Set<String>,
        val hiddenYouTubeVideos: Set<String>,
        val followedSportKeys: Set<String>,
        val shownApps: Set<String>,
        val hiddenApps: Set<String>,
        val watchLater: List<tv.tellypad.core.LaterItem>,
        val youtubePlaylistId: String?,
        val showShorts: Boolean,
        val finished: List<WatchItem>,
    )

    /**
     * Taken when Home comes up. Counting an app as it's opened would shuffle the tiles while the
     * user is still looking at them.
     */
    private val snapshot = MutableStateFlow<Snapshot?>(null)
    private var nextVisitId = 0L
    private val latestVpnMapped = MutableStateFlow<Set<String>>(emptySet())
    /** Video the user just opened from Home, promoted into the next [Snapshot] so returning from watching doesn't hide it. */
    @Volatile
    private var pendingOpenedVideo: tv.tellypad.core.OpenedVideo? = null
    /** Keys auto-hidden by playback during the current visit mapped to their pre-visit hidden timestamp; cleared on the next [shown] so Home holds still. */
    private val deferredWatchlistHides = MutableStateFlow<Map<String, Long?>>(emptyMap())
    /** YouTube video IDs hidden by scrolling off screen during the current visit; cleared on [shown] or [flushScrolledHides] so the row/page holds still. */
    private val deferredScrolledVideos = MutableStateFlow<Set<String>>(emptySet())
    /** Precomputed off the main thread: the current kept video if it matches a finished item, used by [flushScrolledHides] in O(1). */
    @Volatile
    private var finishedKeptVideo: tv.tellypad.core.OpenedVideo? = null

    /** Remembers a video the user just opened so returning from watching it keeps it visible for that visit. */
    fun rememberOpenedVideo(video: tv.tellypad.core.OpenedVideo) {
        pendingOpenedVideo = video
    }

    /** Failing storage reads as nothing saved, so the apps and settings stay in reach. */
    val state: Flow<SavedState> = saved.data.catch { e ->
        if (e !is IOException) throw e
        TellypadLog.failure(e, "home: couldn't read what was saved")
        emit(SavedState())
    }

    private val apps: Flow<List<TvApp>> = installedApps
        .onEach { apps -> update("the app list") { if (it.apps == apps) it else it.copy(apps = apps) } }
        .onStart { emit(state.first().apps) }

    /** What the user changes on Home itself, which shows at once. */
    private val choices = state.map {
        Choices(
            it.dock,
            it.hidden,
            it.canSearchTitles,
            it.homeLayout,
            it.appSort,
            it.followedSeries.mapTo(HashSet()) { s -> s.tmdbId },
            it.followedYouTubeChannels.mapTo(HashSet()) { c -> c.channelId },
            it.hiddenYouTubeVideos,
            it.followedSports.mapTo(HashSet()) { s -> s.key },
            it.shownApps,
            it.hiddenApps,
            it.watchLater,
            it.youtubePlaylistId,
            it.showShorts,
            it.finished,
        )
    }.distinctUntilChanged()

    private val mappedPackages: Flow<Set<String>> = vpnMappedPackages
        .onEach { latestVpnMapped.value = it }
        .onStart { emit(latestVpnMapped.value) }
        .distinctUntilChanged()

    private val deferredHides = combine(deferredWatchlistHides, deferredScrolledVideos, ::Pair)

    /** Null until the saved state is read. */
    val home: StateFlow<HomeState?> = combine(apps, choices, snapshot, mappedPackages, deferredHides) { apps, choices, snapshot, mapped, (deferredWatchlist, deferredVideos) ->
        if (snapshot == null) return@combine null
        val todayIso = Instant.ofEpochMilli(snapshot.at).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val installed = apps.mapTo(HashSet()) { it.packageName }
        val effectiveHidden = if (deferredWatchlist.isEmpty()) {
            choices.hidden
        } else {
            buildMap(choices.hidden.size) {
                putAll(choices.hidden)
                for ((key, previous) in deferredWatchlist) {
                    if (previous == null) remove(key) else put(key, previous)
                }
            }
        }
        val allWatching = Watching.row(snapshot.shared, snapshot.seen, installed, effectiveHidden)
        val later = WatchLater.asOf(choices.watchLater, snapshot.startedLater)
        val watching = WatchLater.withoutPutOff(allWatching, later)
        val sharedWatchlistItems = WatchLater.fromSharedWatchlist(
            items = Watching.watchlist(snapshot.shared, installed, effectiveHidden),
            existingLater = later,
            watching = allWatching,
        )
        val sharedWatchlistYouTubeIds = sharedWatchlistItems.mapNotNull { it.watching?.let(tv.tellypad.core.YouTubeVideos::idOf) }
        val unDeferredHiddenVideos = if (deferredVideos.isEmpty()) choices.hiddenYouTubeVideos else choices.hiddenYouTubeVideos - deferredVideos
        val playlistItems = if (choices.youtubePlaylistId != null && choices.youtubePlaylistId == snapshot.youtubePlaylistId) {
            tv.tellypad.core.YouTubePlaylists.toLaterItems(
                videos = snapshot.cachedPlaylistVideos,
                playlistName = snapshot.youtubePlaylistName,
                existingLater = later + sharedWatchlistItems,
                watching = allWatching,
                hiddenVideoIds = unDeferredHiddenVideos + sharedWatchlistYouTubeIds,
            )
        } else {
            emptyList()
        }
        val waitingLater = WatchLater.waiting(later, watching, installed) + sharedWatchlistItems + playlistItems
        val laterKeys = choices.watchLater.mapTo(HashSet()) { it.key } + sharedWatchlistItems.map { it.key } + playlistItems.map { it.key }
        val keptVideo = snapshot.keptOpenedVideo
        val uploadWatching = if (keptVideo == null) allWatching else allWatching.filterNot(keptVideo::matchesWatchItem)
        val effectiveHiddenYouTubeVideos = keptVideo?.videoId?.let { unDeferredHiddenVideos - it } ?: unDeferredHiddenVideos
        val youtubeUpdates = tv.tellypad.core.YouTubeChannels.updates(
            snapshot.followedYouTubeChannels.filter { it.channelId in choices.followedYouTubeChannelIds },
            snapshot.at,
            watching = uploadWatching,
            hiddenVideoIds = effectiveHiddenYouTubeVideos +
                choices.watchLater.mapNotNull { it.youTubeId } +
                sharedWatchlistYouTubeIds +
                playlistItems.mapNotNull { it.youTubeId },
            includeShorts = choices.showShorts,
        )
        finishedKeptVideo = keptVideo?.takeIf { kept -> choices.finished.any(kept::matchesWatchItem) }
        HomeState(
            watching,
            Home.arrange(
                builtIn + apps,
                choices.dock,
                snapshot.usage,
                snapshot.at,
                choices.appSort,
                shownApps = choices.shownApps,
                hiddenApps = choices.hiddenApps,
                vpnMappedPackages = mapped,
            ),
            choices.searchesTitles,
            choices.layout,
            Following.updates(snapshot.followed.filter { it.tmdbId in choices.followedIds }, todayIso)
                .filterNot { WatchLater.key(it) in laterKeys },
            youtubeUpdates,
            snapshot.followedSports.filter { it.key in choices.followedSportKeys },
            snapshot.sportEvents,
            snapshot.sportsCheckedAtMillis,
            snapshot.at,
            snapshot.visitId,
            waitingLater,
            laterKeys,
            snapshot.watchingIds,
            keptVideo,
            Watching.finishedUploadIds(youtubeUpdates, choices.finished),
            Watching.finishedLaterKeys(waitingLater, choices.finished),
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    private var visit: Job? = null

    /**
     * Home came up: bring the order and Continue watching up to date, once. A TV slow to say what
     * apps share gets its answer shown next time, so nothing moves while something's being chosen.
     */
    fun shown(): Long {
        val visitId = ++nextVisitId
        val nextKeptVideo = pendingOpenedVideo
        pendingOpenedVideo = null
        // An earlier visit's slow answer mustn't replace this one's.
        visit?.cancel()
        visit = scope.launch {
            val asked = async { sharedWatching() }
            val last = state.first()
            val remembers = mayRememberPlaying()
            // Without notification access, what it told Tellypad goes — across every stored profile too.
            if (!remembers && (last.remembersPlaying || last.profiles.any { it.data.remembersPlaying })) {
                update("what was playing") { current ->
                    current.copy(
                        seen = emptyList(),
                        finished = emptyList(),
                        profiles = current.profiles.map { profile ->
                            if (!profile.data.remembersPlaying) profile
                            else profile.copy(data = profile.data.copy(seen = emptyList(), finished = emptyList()))
                        },
                    )
                }
            }
            val seen = if (remembers) last.seen else emptyList()
            val nextShared = withTimeoutOrNull(LONGEST_WAIT_MILLIS) { asked.await() } ?: last.shared
            deferredWatchlistHides.value = emptyMap()
            deferredScrolledVideos.value = emptySet()
            snapshot.value = Snapshot(
                last.usage,
                nextShared,
                seen,
                last.followedSeries,
                last.followedYouTubeChannels,
                last.followedSports,
                last.cachedSportEvents,
                last.sportsCheckedAtMillis,
                now(),
                visitId,
                WatchLater.started(last.watchLater),
                last.youtubePlaylistId,
                last.youtubePlaylistName,
                last.cachedPlaylistVideos,
                last.watchingTmdbIds,
                nextKeptVideo,
            )
            val shared = asked.await()
            if (shared != null && shared != last.shared) update("Continue watching") { it.copy(shared = shared) }
            // Kept, so it doesn't come back once it's been watched to the end and left Continue watching.
            val activeShared = shared ?: last.shared
            val watching = activeShared.filterNot { it.isWatchlist } + seen
            if (WatchLater.finishStarted(last.watchLater, watching) != last.watchLater ||
                WatchLater.hideStartedWatchlist(last.hidden, activeShared, watching, now()) != last.hidden
            ) {
                update("Watch later") {
                    val nextHidden = WatchLater.hideStartedWatchlist(it.hidden, it.shared, watching, now())
                    deferHiddenUpdates(it.hidden, nextHidden)
                    it.copy(
                        watchLater = WatchLater.finishStarted(it.watchLater, watching),
                        hidden = nextHidden,
                    )
                }
            }
        }
        return visitId
    }

    /** Another page came up. Android may have closed Tellypad since Home was, and nothing's read until this. */
    fun needed() {
        if (snapshot.value == null && visit?.isActive != true) shown()
    }

    /** What was playing, saved one at a time and in order, so a finished film can't be put back by an earlier report. */
    private val playing = Channel<Pair<WatchItem, Boolean>>(Channel.UNLIMITED).also { reports ->
        scope.launch {
            for ((item, preserveWatchLater) in reports) update("what was playing") {
                // Asked as it's written, so a late report can't bring back what losing access cleared.
                if (!mayRememberPlaying()) {
                    it
                } else {
                    val enriched = if (item.art == null && tv.tellypad.core.YouTubeVideos.isYouTubePackage(item.packageName)) {
                        val cached = it.watchingYouTubeThumbs[tv.tellypad.core.YouTubeVideos.watchingThumbnailCacheKey(item.title)]
                        if (!cached.isNullOrBlank()) item.copy(art = cached) else item
                    } else {
                        item
                    }
                    val previous = it.seen.find { existing -> existing.key == enriched.key }
                    val completed = tv.tellypad.core.YouTubeChannels.completedVideoIds(
                        item = enriched,
                        followed = it.followedYouTubeChannels,
                        previous = previous,
                    ) + tv.tellypad.core.YouTubePlaylists.completedVideoIds(
                        item = enriched,
                        videos = it.cachedPlaylistVideos,
                        previous = previous,
                    )
                    val nextHidden = if (!preserveWatchLater && Watching.isStarted(enriched)) {
                        WatchLater.hideStartedWatchlist(it.hidden, it.shared + snapshot.value?.shared.orEmpty(), listOf(enriched), now())
                    } else {
                        it.hidden
                    }
                    deferHiddenUpdates(it.hidden, nextHidden)
                    it.copy(
                        seen = Watching.record(it.seen, enriched),
                        finished = Watching.recordFinished(
                            it.finished,
                            item,
                            isMovie = item.isMovie ?: it.shared.find { known -> known.key == item.key }?.isMovie,
                        ),
                        // Now, as what's short or watched to the end isn't kept in what was seen.
                        watchLater = when {
                            preserveWatchLater -> WatchLater.preserveActiveSession(it.watchLater, enriched)
                            Watching.isStarted(enriched) -> WatchLater.finishStarted(it.watchLater, listOf(enriched))
                            else -> it.watchLater
                        },
                        hidden = nextHidden,
                        hiddenYouTubeVideos = tv.tellypad.core.YouTubeChannels.rememberHiddenVideos(
                            existing = it.hiddenYouTubeVideos,
                            adding = completed,
                        ),
                    )
                }
            }
        }
    }

    private fun deferHiddenUpdates(before: Map<String, Long>, after: Map<String, Long>) {
        if (before == after) return
        val current = deferredWatchlistHides.value
        val added = buildMap<String, Long?> {
            for ((key, value) in after) {
                if ((before[key] ?: Long.MIN_VALUE) < value && key !in current) {
                    put(key, before[key])
                }
            }
        }
        if (added.isNotEmpty()) deferredWatchlistHides.value = current + added
    }

    /** Something was playing in an app that may not share it. */
    fun sawPlaying(item: WatchItem, preserveWatchLater: Boolean = false) {
        playing.trySend(item to preserveWatchLater)
    }

    fun hide(item: WatchItem) {
        // Later than what's shown: a newer report of it, from before now, may already be saved.
        val at = maxOf(item.at, now())
        scope.launch {
            update("Continue watching") {
                // Only what's on show or could still come back needs remembering.
                val items = it.shared + it.seen + snapshot.value?.run { shared + seen }.orEmpty()
                val current = items.flatMapTo(HashSet()) { current -> current.hideKeys }
                val keys = Watching.hideKeys(item, items)
                if (deferredWatchlistHides.value.isNotEmpty()) deferredWatchlistHides.value = deferredWatchlistHides.value - keys
                it.copy(hidden = it.hidden.filterKeys { key -> key in current } + keys.associateWith { at })
            }
        }
    }

    /** Saves [item] for later, taking it out of the row it was in. */
    fun watchLater(item: tv.tellypad.core.LaterItem) = changeWatchLater { WatchLater.save(it, item, now()) }

    /** Takes it out of Watch later. It goes back to the row it was in, if it's still there. */
    fun removeFromWatchLater(key: String) {
        scope.launch {
            update("Watch later", sync = false) { current ->
                val nextLater = WatchLater.remove(current.watchLater, key)
                val playlistVideoId = current.cachedPlaylistVideos.firstOrNull { WatchLater.videoKey(it.id) == key }?.id
                val sharedWatchlist = (current.shared + snapshot.value?.shared.orEmpty()).filter { it.isWatchlist }
                val removedWatchlist = sharedWatchlist.firstOrNull { WatchLater.key(it) == key }
                val nextHidden = if (removedWatchlist != null) {
                    val hideAt = maxOf(now(), removedWatchlist.at)
                    val keys = Watching.hideKeys(removedWatchlist, sharedWatchlist)
                    if (deferredWatchlistHides.value.isNotEmpty()) deferredWatchlistHides.value = deferredWatchlistHides.value - keys
                    current.hidden + keys.associateWith { hideAt }
                } else {
                    current.hidden
                }
                val removedVideoIds = listOfNotNull(
                    playlistVideoId,
                    removedWatchlist?.let(tv.tellypad.core.YouTubeVideos::idOf),
                ).distinct()
                current.copy(
                    watchLater = nextLater,
                    hidden = nextHidden,
                    hiddenYouTubeVideos = if (removedVideoIds.isNotEmpty()) {
                        tv.tellypad.core.YouTubeChannels.rememberHiddenVideos(current.hiddenYouTubeVideos, removedVideoIds)
                    } else {
                        current.hiddenYouTubeVideos
                    },
                )
            }
        }
    }

    private fun changeWatchLater(change: (List<tv.tellypad.core.LaterItem>) -> List<tv.tellypad.core.LaterItem>) {
        scope.launch { update("Watch later") { it.copy(watchLater = change(it.watchLater)) } }
    }

    /** False if it couldn't be saved. */
    suspend fun changeReminders(change: (List<tv.tellypad.core.Reminder>) -> List<tv.tellypad.core.Reminder>): Boolean =
        update("reminders") { it.copy(reminders = change(it.reminders)) }

    fun declineReminderBanner() {
        scope.launch { update("reminders over other apps") { it.copy(declinedReminderBanner = true) } }
    }

    fun setSearchesTitles(on: Boolean) {
        scope.launch { update("searching films and shows") { it.copy(searchesTitles = on) } }
    }

    /** Adding a key is asking to use it. */
    fun setTmdbKey(key: String) {
        val cleaned = key.trim()
        if (cleaned.isEmpty()) return
        scope.launch { update("the TMDB key") { it.copy(tmdbKey = cleaned, searchesTitles = true) } }
    }

    fun setChecksForUpdates(on: Boolean) {
        scope.launch { update("checking for updates") { it.copy(checksForUpdates = on) } }
    }

    fun setGameTitleStyle(style: tv.tellypad.core.GameTitleStyle) {
        scope.launch { update("game titles") { it.copy(gameTitleStyle = style) } }
    }

    fun setRegionBadgeStyle(style: tv.tellypad.core.RegionBadgeStyle) {
        scope.launch { update("region badges") { it.copy(regionBadgeStyle = style) } }
    }

    fun setOpeningRows(on: Boolean) {
        scope.launch { update("opening rows") { it.copy(openingRows = on) } }
    }

    fun setShowShorts(show: Boolean) {
        scope.launch { update("show shorts") { it.copy(showShorts = show) } }
    }

    fun setHideScrolledVideos(hide: Boolean) {
        setHideScrolledMode(if (hide) tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE else tv.tellypad.core.HideScrolledMode.OFF)
    }

    fun setHideScrolledMode(mode: tv.tellypad.core.HideScrolledMode) {
        scope.launch {
            update("hide scrolled videos") {
                it.copy(
                    hideScrolledVideos = mode.isEnabled,
                    hideScrolledMode = mode,
                )
            }
        }
    }

    fun setTmdbRecommendations(on: Boolean) {
        scope.launch {
            update("TMDB recommendations") {
                if (on) {
                    it.copy(tmdbRecommendations = true)
                } else {
                    it.clearTmdbRecommendationCaches().copy(
                        tmdbRecommendations = false,
                        watchingTmdbIds = emptyMap(),
                    )
                }
            }
        }
    }

    suspend fun saveUpdates(change: (UpdateRecord) -> UpdateRecord) = update("the new version") { it.copy(updates = change(it.updates)) }

    /** Saves or clears the user's OMDb API key for IMDb/RT/Metacritic ratings. */
    fun setOmdbKey(key: String?) {
        val cleaned = key?.trim()?.takeIf { it.isNotEmpty() }
        scope.launch { update("the OMDb key") { it.copy(omdbKey = cleaned) } }
    }

    /** Saves or clears the user's YouTube Data API v3 key for video search. */
    fun setYoutubeKey(key: String?) {
        val cleaned = key?.trim()?.takeIf { it.isNotEmpty() }
        scope.launch { update("the YouTube key") { it.copy(youtubeKey = cleaned) } }
    }

    /** Saves or clears the user's Streaming Availability API key for direct links. */
    fun setStreamingAvailabilityKey(key: String?) {
        val cleaned = key?.trim()?.takeIf { it.isNotEmpty() }
        scope.launch { update("the Streaming Availability key") { it.copy(streamingAvailabilityKey = cleaned) } }
    }

    /** Saves where to get [guide]'s listings from, or null for none of its channels. */
    suspend fun setListings(guide: ListedGuide, address: String?) = update("where listings come from") { it.withListings(guide, address) }

    /** Applies a portable [tv.tellypad.core.SettingsBundle] onto the saved settings. */
    fun importSettings(bundle: tv.tellypad.core.SettingsBundle) {
        scope.launch { importSettingsNow(bundle) }
    }

    /**
     * Applies [bundle] and awaits persistence, returning false if saving to disk failed.
     * When [updatedAtMillis] is provided (e.g. from cloud sync), records that exact timestamp;
     * otherwise advances the local timestamp so other devices can pull the imported settings.
     */
    suspend fun importSettingsNow(
        bundle: tv.tellypad.core.SettingsBundle,
        updatedAtMillis: Long? = null,
    ): Boolean = try {
        var activeProfileChanged = false
        saved.updateData { current ->
            val before = current.toSettingsBundle()
            val beforeProfilesById = before.profiles.orEmpty().associateBy { it.id }
            // A file only adds to what's followed and favorite here, as it can't say what was taken out.
            val incomingProfiles = bundle.profiles
            val legacyFavorites = if (
                !incomingProfiles.isNullOrEmpty() &&
                incomingProfiles.all { it.favoriteChannels.isEmpty() } &&
                !bundle.favoriteChannels.isNullOrEmpty()
            ) {
                bundle.favoriteChannels
            } else {
                null
            }
            val next = current.applying(
                bundle.copy(
                    follows = bundle.follows?.let {
                        val baseFollows = if (incomingProfiles.isNullOrEmpty()) current.follows.toSynced() else before.follows.orEmpty()
                        baseFollows + it
                    },
                    favoriteChannels = bundle.favoriteChannels?.let {
                        val baseFavorites = if (incomingProfiles.isNullOrEmpty()) current.favoriteChannels else before.favoriteChannels.orEmpty()
                        (baseFavorites + it).distinct()
                    },
                    profiles = incomingProfiles?.mapIndexed { index, incoming ->
                        val existingProfile = beforeProfilesById[incoming.id]
                        val existingFollows = existingProfile?.follows
                            ?: if (index == 0 && before.profiles.isNullOrEmpty()) before.follows.orEmpty() else emptyMap()
                        val existingFavorites = existingProfile?.favoriteChannels
                            ?: if (index == 0 && before.profiles.isNullOrEmpty()) before.favoriteChannels.orEmpty() else emptyList()
                        val incomingFavorites = if (index == 0 && legacyFavorites != null) legacyFavorites else incoming.favoriteChannels
                        incoming.copy(
                            follows = if (existingFollows.isEmpty()) incoming.follows else existingFollows + incoming.follows,
                            favoriteChannels = (existingFavorites + incomingFavorites).distinct(),
                        )
                    },
                ),
            )
            activeProfileChanged = next.activeProfileId != current.activeProfileId
            val changed = tv.tellypad.core.SettingsSync.changedFields(before, next.toSettingsBundle())
            val stamp = updatedAtMillis ?: maxOf(now(), current.settingsUpdatedAtMillis + 1L)
            val baseStamps = tv.tellypad.core.SettingsSync.effectiveTimestamps(
                before,
                current.settingsFieldUpdatedAt,
                current.settingsUpdatedAtMillis,
            )
            next.copy(
                settingsUpdatedAtMillis = stamp,
                settingsFieldUpdatedAt = baseStamps + changed.associateWith { stamp },
            )
        }
        if (activeProfileChanged) {
            cancelProfileRefreshes()
            shown()
        }
        true
    } catch (e: java.io.IOException) {
        TellypadLog.failure(e, "state: couldn't save imported settings")
        false
    }

    /**
     * Applies a cloud pull or merge atomically inside DataStore only if the local
     * `settingsUpdatedAtMillis` still equals [expectedUpdatedAtMillis]. Returns `Applied`,
     * `Stale` (a local edit happened in flight), or `Failed` on disk I/O error.
     */
    suspend fun applyPulledSettings(
        bundle: tv.tellypad.core.SettingsBundle,
        remoteUpdatedAtMillis: Long,
        expectedUpdatedAtMillis: Long,
        remoteFieldUpdatedAt: Map<String, Long> = emptyMap(),
        expectedActiveProfileId: String? = null,
        checkActiveProfile: Boolean = false,
    ): PullApplyResult = try {
        var applied = false
        var activeProfileChanged = false
        saved.updateData { current ->
            if (current.settingsUpdatedAtMillis != expectedUpdatedAtMillis ||
                (checkActiveProfile && current.activeProfileId != expectedActiveProfileId)
            ) {
                current
            } else {
                applied = true
                val next = current.applying(bundle)
                activeProfileChanged = next.activeProfileId != current.activeProfileId
                val stamps = if (remoteFieldUpdatedAt.isNotEmpty()) {
                    remoteFieldUpdatedAt
                } else {
                    tv.tellypad.core.SettingsSync.effectiveTimestamps(
                        next.toSettingsBundle(),
                        emptyMap(),
                        remoteUpdatedAtMillis,
                    )
                }
                next.copy(
                    settingsUpdatedAtMillis = remoteUpdatedAtMillis,
                    settingsFieldUpdatedAt = stamps,
                )
            }
        }
        if (applied && activeProfileChanged) {
            cancelProfileRefreshes()
            shown()
        }
        if (applied) PullApplyResult.APPLIED else PullApplyResult.STALE
    } catch (e: java.io.IOException) {
        TellypadLog.failure(e, "state: couldn't save synced settings")
        PullApplyResult.FAILED
    }

    enum class PullApplyResult { APPLIED, STALE, FAILED }

    /** Records [updatedAtMillis] and [fieldUpdatedAt] after pushing local settings only if the local revision hasn't moved. */
    suspend fun markSettingsUpdatedAt(
        updatedAtMillis: Long,
        expectedUpdatedAtMillis: Long,
        fieldUpdatedAt: Map<String, Long> = emptyMap(),
    ) {
        update("sync timestamp") { current ->
            if (current.settingsUpdatedAtMillis == expectedUpdatedAtMillis) {
                current.copy(
                    settingsUpdatedAtMillis = updatedAtMillis,
                    settingsFieldUpdatedAt = fieldUpdatedAt.ifEmpty { current.settingsFieldUpdatedAt },
                )
            } else {
                current
            }
        }
    }
    fun setHomeButton(on: Boolean) {
        scope.launch { update("the Home button") { it.copy(homeButton = on) } }
    }

    fun setMicButton(on: Boolean) {
        scope.launch { update("the mic button") { it.copy(micButton = on) } }
    }

    fun setButtonShortcut(shortcut: tv.tellypad.core.ButtonShortcut) {
        scope.launch {
            update("button shortcuts") {
                it.copy(buttonShortcuts = tv.tellypad.core.RemoteButtons.put(it.buttonShortcuts, shortcut))
            }
        }
    }

    fun setButtonShortcutAction(
        button: tv.tellypad.core.RemoteButton,
        isHold: Boolean,
        action: tv.tellypad.core.ButtonAction?,
    ) {
        scope.launch {
            update("button shortcuts") {
                it.copy(buttonShortcuts = tv.tellypad.core.RemoteButtons.setAction(it.buttonShortcuts, button, isHold, action))
            }
        }
    }

    fun removeButtonShortcut(button: tv.tellypad.core.RemoteButton) {
        scope.launch {
            update("button shortcuts") {
                it.copy(buttonShortcuts = tv.tellypad.core.RemoteButtons.remove(it.buttonShortcuts, button))
            }
        }
    }

    fun setMine(serviceId: String, mine: Boolean) {
        scope.launch {
            update("your services") {
                val next = if (mine) it.notMyServices - serviceId else it.notMyServices + serviceId
                if (next == it.notMyServices) it else it.clearTmdbRecommendationCaches().copy(notMyServices = next)
            }
        }
    }

    /** Moves a service up (-1) or down (1) past the next of [shown], the services in the list. */
    fun moveService(serviceId: String, shown: Set<String>, by: Int) {
        scope.launch { update("the order of services") { it.copy(serviceOrder = tv.tellypad.core.Services.move(it.serviceOrder, shown, serviceId, by)) } }
    }

    fun setChannel(channelId: String, mine: Boolean) {
        scope.launch {
            update("your channels") {
                val next = if (mine) it.myChannels + channelId else it.myChannels - channelId
                if (next == it.myChannels) it else it.clearTmdbRecommendationCaches().copy(myChannels = next)
            }
        }
    }

    fun setHasPlan(planId: String, has: Boolean) {
        scope.launch {
            update("your plans") {
                val next = if (has) it.myPlans + planId else it.myPlans - planId
                if (next == it.myPlans) it else it.clearTmdbRecommendationCaches().copy(myPlans = next)
            }
        }
    }

    /**
     * Uses [to] for whatever [from] was used for, or for nothing if it's null. Going from no server,
     * it's used for Live TV if [forLiveTv] and nothing else is, and otherwise for search.
     */
    fun changeMediaServer(from: tv.tellypad.core.MediaServerKind?, to: tv.tellypad.core.MediaServerKind?, forLiveTv: Boolean) {
        scope.launch {
            update("your media server") {
                when {
                    from != null -> it.copy(
                        activeMediaServer = if (it.activeMediaServer == from) to else it.activeMediaServer,
                        activeLocalTuner = if (it.activeLocalTuner == from.tuner) to?.tuner else it.activeLocalTuner,
                    )
                    !forLiveTv -> it.copy(activeMediaServer = to)
                    else -> it.copy(activeLocalTuner = it.activeLocalTuner ?: to?.tuner)
                }
            }
        }
    }

    /** Whether Search looks in the user's [kind] server. */
    fun setSearchesServer(kind: tv.tellypad.core.MediaServerKind, on: Boolean) {
        scope.launch { update("searching your media server") { it.copy(activeMediaServer = kind.takeIf { on }) } }
    }

    /** Saves [config]'s address and token, whatever it's used for. */
    fun setMediaServer(config: tv.tellypad.core.MediaServerConfig) {
        scope.launch { update("your media server") { it.copy(mediaServers = it.mediaServers + (config.kind to config)) } }
    }

    fun setActiveLocalTuner(kind: tv.tellypad.core.LocalTunerKind?) {
        scope.launch { update("local live TV") { it.copy(activeLocalTuner = kind) } }
    }

    /** Saves and uses a tuner that isn't a media server: see [setMediaServer] for those. */
    fun setLocalTuner(config: tv.tellypad.core.LocalTunerConfig) {
        require(config.kind.mediaServer == null) { "${config.kind} is a media server" }
        scope.launch {
            update("local live TV") {
                it.copy(activeLocalTuner = config.kind, localTuners = it.localTuners + (config.kind to config))
            }
        }
    }

    fun dismissSetupBanner() {
        scope.launch { update("setup banner") { it.copy(setupBannerDismissed = true) } }
    }

    fun moveHomeSection(section: tv.tellypad.core.HomeSection, by: Int) {
        scope.launch {
            update("the home layout") {
                val next = it.homeLayout.move(section, by)
                it.copy(homeOrder = next.order)
            }
        }
    }

    fun setHomeSectionVisible(section: tv.tellypad.core.HomeSection, visible: Boolean) {
        scope.launch {
            update("the home layout") {
                val next = it.homeLayout.setVisible(section, visible)
                it.copy(hiddenSections = next.hidden)
            }
        }
    }

    fun setAppSort(sort: AppSort) {
        scope.launch { update("the order of apps") { it.copy(appSort = sort) } }
    }

    /** Puts a channel after the other favorites, or takes it back out to its own place. */
    fun setFavoriteChannel(key: String, favorite: Boolean) {
        scope.launch {
            update("favorite channels") { it.copy(favoriteChannels = (it.favoriteChannels - key) + listOf(key).filter { favorite }) }
        }
    }

    /** Puts the channel [key] just before [beside], or [after] it, among all of the TV's [channels]. False if that couldn't be saved. */
    suspend fun moveChannel(channels: List<GuideChannel>, key: String, beside: String, after: Boolean): Boolean =
        // Saved even if whoever asked goes away.
        scope.async {
            update("the order of channels") {
                val moved = Guide.move(it.channelChoices, channels, key, beside, after)
                it.copy(favoriteChannels = moved.favorites, channelOrder = moved.order)
            }
        }.await()

    fun hideChannel(key: String) {
        scope.launch { update("a hidden channel") { it.copy(hiddenChannels = it.hiddenChannels + key) } }
    }

    fun showHiddenChannels() {
        scope.launch { update("hidden channels") { it.copy(hiddenChannels = emptySet()) } }
    }

    fun opened(packageName: String) {
        val at = now()
        scope.launch {
            update("an app being opened") {
                it.copy(usage = it.usage + (packageName to (it.usage[packageName] ?: Usage(0.0, at)).opened(at)))
            }
        }
    }

    /** False if the dock is full. */
    fun addToDock(packageName: String): Boolean {
        val current = home.value?.apps ?: return false
        if (current.dock.size >= Home.DOCK_SIZE) return false
        val app = (current.dock + current.others + current.hidden).firstOrNull { it.packageName == packageName }
        val shown = (current.dock + current.others).mapTo(HashSet()) { it.packageName } + packageName
        val mapped = latestVpnMapped.value
        scope.launch {
            update("the dock") { state ->
                val defaultShown = app == null || Home.isShownByDefault(app, mapped)
                state.copy(
                    dock = Home.addToDock(state.dock ?: Home.defaultDock(shown), shown, packageName) ?: (state.dock ?: Home.defaultDock(shown)),
                    shownApps = if (defaultShown) state.shownApps else state.shownApps + packageName,
                    hiddenApps = state.hiddenApps - packageName,
                )
            }
        }
        return true
    }

    /** Shows [app] in the main Home list or hides it under More. */
    fun setAppVisible(app: TvApp, visible: Boolean) {
        if (app.packageName == Home.LIVE_TV) return
        val mapped = latestVpnMapped.value
        val defaultShown = Home.isShownByDefault(app, mapped)
        scope.launch {
            update("visible apps") { state ->
                if (visible) {
                    state.copy(
                        shownApps = if (defaultShown) state.shownApps - app.packageName else state.shownApps + app.packageName,
                        hiddenApps = state.hiddenApps - app.packageName,
                    )
                } else {
                    state.copy(
                        shownApps = state.shownApps - app.packageName,
                        hiddenApps = if (defaultShown) state.hiddenApps + app.packageName else state.hiddenApps,
                        dock = state.dock?.filterNot { it == app.packageName },
                    )
                }
            }
        }
    }

    fun removeFromDock(packageName: String) = changeDock { dock, _ -> dock - packageName }

    /** Moves an app along the dock: -1 is left, 1 right. */
    fun moveInDock(packageName: String, by: Int) =
        changeDock { dock, shown -> Home.moveInDock(dock, shown, packageName, by) }

    /** Follows or unfollows [series]; when newly followed, refreshes its episode schedule in the background. */
    fun toggleFollow(
        series: FollowedSeries,
        source: TitleSource? = null,
        watchable: Watchable? = null,
        episodeFallback: tv.tellypad.data.EpisodeFallbackSource? = null,
    ) {
        scope.launch {
            var added = false
            update("followed series") { current ->
                val wasFollowed = Following.isFollowed(current.followedSeries, series.tmdbId)
                added = !wasFollowed
                current.copy(followedSeries = Following.toggle(current.followedSeries, series))
            }
            if (added && source != null && watchable != null) {
                refreshFollowing(source, watchable, forceId = series.tmdbId, episodeFallback = episodeFallback)
            }
        }
    }

    fun unfollowSeries(tmdbId: String) {
        scope.launch {
            update("followed series") { it.copy(followedSeries = Following.unfollow(it.followedSeries, tmdbId)) }
        }
    }

    private var followingRefresh: Job? = null

    /**
     * Checks TMDB in the background for any followed series due for a refresh, saving updated
     * episode air dates for the next Home visit so nothing on Home moves while in view.
     * When TMDB is missing `lastEpisode` or `nextEpisode` and knows the show's IMDb ID, falls
     * back to [episodeFallback] (TVmaze) to fill only the missing dates.
     */
    fun refreshFollowing(
        source: TitleSource?,
        watchable: Watchable,
        forceId: String? = null,
        forceAll: Boolean = false,
        episodeFallback: tv.tellypad.data.EpisodeFallbackSource? = null,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ) {
        if (source == null) return
        if (forceId == null && !forceAll && followingRefresh?.isActive == true) return
        followingRefresh?.cancel()
        followingRefresh = scope.launch(dispatcher) {
            val savedAtStart = state.first()
            val originProfileId = savedAtStart.activeProfileId
            val current = savedAtStart.followedSeries
            val at = now()
            val due = current.filter { it.tmdbId == forceId || forceAll || Following.needsRefresh(it, at) }
            if (due.isEmpty()) return@launch
            val refreshed = HashMap<String, FollowedSeries>(due.size)
            for (series in due) {
                try {
                    val tmdbDetails = source.freshDetails(series.tmdbId)
                    val imdbId = tmdbDetails.imdbId
                    val details = if (episodeFallback != null && imdbId != null && (tmdbDetails.lastEpisode == null || tmdbDetails.nextEpisode == null)) {
                        tv.tellypad.core.TvMaze.fillMissing(tmdbDetails, episodeFallback.episodes(imdbId))
                    } else {
                        tmdbDetails
                    }
                    val option = Titles.options(Title(series.tmdbId, series.name, details = details), watchable).firstOrNull()
                    refreshed[series.tmdbId] = Following.applyDetails(series, details, option, at)
                } catch (e: IOException) {
                    TellypadLog.failure(e, "following: couldn't refresh a followed series")
                }
            }
            if (refreshed.isEmpty()) return@launch
            update("followed series") { savedState ->
                if (savedState.activeProfileId != originProfileId) {
                    savedState
                } else {
                    savedState.copy(
                        followedSeries = savedState.followedSeries.map { refreshed[it.tmdbId] ?: it },
                    )
                }
            }
        }
    }

    /** Permanently hides a recommendation from Home. */
    fun hideRecommendation(item: tv.tellypad.core.RecommendedTitle) {
        if (snapshot.value?.keptOpenedVideo?.matchesRecommendation(item) == true) {
            snapshot.value = snapshot.value?.copy(keptOpenedVideo = null)
        }
        val keys = tv.tellypad.core.Recommendations.hideKeys(item)
        scope.launch {
            update("hidden recommendations") { current ->
                current.copy(
                    hiddenRecommendations = current.hiddenRecommendations + keys,
                    cachedTmdbRecommendations = current.cachedTmdbRecommendations.filterNot {
                        tv.tellypad.core.Recommendations.hideKey(it) in keys || it.key == item.key
                    },
                )
            }
        }
    }

    /** Restores a recommendation that was marked hidden when scrolled off screen. */
    fun unhideRecommendation(item: tv.tellypad.core.RecommendedTitle) {
        val keys = tv.tellypad.core.Recommendations.hideKeys(item)
        scope.launch {
            update("unhidden recommendations") { current ->
                val restoreTmdb = item.tmdbId != null && current.cachedTmdbRecommendations.none {
                    tv.tellypad.core.Recommendations.hideKey(it) in keys || it.key == item.key
                }
                current.copy(
                    hiddenRecommendations = current.hiddenRecommendations - keys,
                    cachedTmdbRecommendations = if (restoreTmdb) {
                        listOf(item) + current.cachedTmdbRecommendations
                    } else {
                        current.cachedTmdbRecommendations
                    },
                )
            }
        }
    }

    /** Applies any deferred scroll-off video hides to the live Home state, and when [includeWatched] is true (explicit page close or Home press), drops a finished kept video too. */
    fun flushScrolledHides(includeWatched: Boolean = false) {
        if (deferredScrolledVideos.value.isNotEmpty()) deferredScrolledVideos.value = emptySet()
        if (!includeWatched) return
        val current = snapshot.value
        val kept = current?.keptOpenedVideo
        if (kept != null && kept == finishedKeptVideo) {
            finishedKeptVideo = null
            snapshot.value = current.copy(keptOpenedVideo = null)
        }
    }

    /** Hides one or more videos (uploads and/or video recommendations) in a single atomic update. */
    fun hideVideos(
        videoIds: Collection<String> = emptyList(),
        recommendations: Collection<tv.tellypad.core.RecommendedTitle> = emptyList(),
        deferInView: Boolean = false,
    ) {
        val validIds = videoIds.filter(tv.tellypad.core.YouTubeVideos::isValidVideoId)
        if (validIds.isEmpty() && recommendations.isEmpty()) return
        if (deferInView && validIds.isNotEmpty()) {
            deferredScrolledVideos.value = deferredScrolledVideos.value + validIds
        } else if (!deferInView && validIds.isNotEmpty() && deferredScrolledVideos.value.isNotEmpty()) {
            deferredScrolledVideos.value = deferredScrolledVideos.value - validIds.toSet()
        }
        if (snapshot.value?.keptOpenedVideo?.matchesHidden(validIds, recommendations) == true) {
            snapshot.value = snapshot.value?.copy(keptOpenedVideo = null)
        }
        val recKeys = recommendations.flatMapTo(HashSet()) { tv.tellypad.core.Recommendations.hideKeys(it) }
        val itemKeys = recommendations.mapTo(HashSet()) { it.key }
        scope.launch {
            update("hidden videos") { current ->
                current.copy(
                    hiddenYouTubeVideos = if (validIds.isEmpty()) {
                        current.hiddenYouTubeVideos
                    } else {
                        tv.tellypad.core.YouTubeChannels.rememberHiddenVideos(
                            existing = current.hiddenYouTubeVideos,
                            adding = validIds,
                        )
                    },
                    hiddenRecommendations = if (recKeys.isEmpty()) {
                        current.hiddenRecommendations
                    } else {
                        current.hiddenRecommendations + recKeys
                    },
                    cachedTmdbRecommendations = if (recKeys.isEmpty()) {
                        current.cachedTmdbRecommendations
                    } else {
                        current.cachedTmdbRecommendations.filterNot {
                            tv.tellypad.core.Recommendations.hideKey(it) in recKeys || it.key in itemKeys
                        }
                    },
                )
            }
        }
    }

    private var tmdbRecommendationsRefresh: Job? = null

    /**
     * When the user opted into TMDB recommendations, fetches recommendations separately for Shows
     * and Movies (up to [tv.tellypad.core.Recommendations.MAX_TMDB_SEEDS] seeds each, falling back
     * to TMDB trending shows/movies when needed) at most once every six hours, and saves the
     * filtered results for the next Home visit so nothing moves while in view.
     */
    fun refreshTmdbRecommendations(
        source: TitleSource?,
        watchable: Watchable,
        force: Boolean = false,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ) {
        if (source == null) return
        if (!force && tmdbRecommendationsRefresh?.isActive == true) return
        tmdbRecommendationsRefresh?.cancel()
        tmdbRecommendationsRefresh = scope.launch(dispatcher) {
            val savedState = state.first()
            if (!savedState.tmdbRecommendations) return@launch
            val at = now()
            if (!force && !tv.tellypad.core.Recommendations.needsTmdbRefresh(savedState.tmdbRecommendationsCheckedAtMillis, at)) {
                return@launch
            }
            val followedIds = savedState.followedSeries.mapTo(HashSet()) { it.tmdbId }
            val installedPackages = installedApps.first().ifEmpty { savedState.apps }.mapTo(HashSet()) { it.packageName }
            val watching = Watching.row(savedState.shared, savedState.seen, installedPackages, savedState.hidden)
            val showSeeds = LinkedHashSet<String>()
            val movieSeeds = LinkedHashSet<String>()
            for (series in savedState.followedSeries) {
                if (showSeeds.size >= tv.tellypad.core.Recommendations.MAX_TMDB_SEEDS) break
                showSeeds += series.tmdbId
            }
            val updatedWatchingIds = savedState.watchingTmdbIds.toMutableMap()
            for (item in watching) {
                if (showSeeds.size >= tv.tellypad.core.Recommendations.MAX_TMDB_SEEDS &&
                    movieSeeds.size >= tv.tellypad.core.Recommendations.MAX_TMDB_SEEDS
                ) {
                    break
                }
                val key = tv.tellypad.core.Recommendations.watchingSeedKey(item.title)
                if (key.isEmpty()) continue
                val cachedId = updatedWatchingIds[key]
                val resolvedId = cachedId ?: try {
                    tv.tellypad.core.Recommendations.matchWatchingSeed(item, source.search(item.title))?.also {
                        updatedWatchingIds[key] = it
                    }
                } catch (e: IOException) {
                    TellypadLog.failure(e, "recommendations: couldn't resolve a Continue watching title")
                    null
                }
                if (resolvedId != null) {
                    if (resolvedId.startsWith("movie/") && movieSeeds.size < tv.tellypad.core.Recommendations.MAX_TMDB_SEEDS) {
                        movieSeeds += resolvedId
                    } else if (resolvedId.startsWith("tv/") && showSeeds.size < tv.tellypad.core.Recommendations.MAX_TMDB_SEEDS) {
                        showSeeds += resolvedId
                    }
                }
            }
            val activeWatchingKeys = watching.mapTo(HashSet()) { tv.tellypad.core.Recommendations.watchingSeedKey(it.title) }
            val prunedWatchingIds = updatedWatchingIds.filterKeys { it in activeWatchingKeys }

            val allSeedIds = showSeeds + movieSeeds
            val skipIds = allSeedIds + savedState.hiddenRecommendations

            val ageRange = savedState.activeProfile?.ageRange ?: tv.tellypad.core.ProfileAgeRange.ALL
            val shelves = tv.tellypad.core.Picks.servicesByCountry(watchable)

            suspend fun resolvePool(
                seeds: Set<String>,
                isMovie: Boolean,
                fetchTrending: suspend () -> List<Title>,
            ): List<tv.tellypad.core.RecommendedTitle>? {
                val perSeed = mutableListOf<List<Title>>()
                var poolSucceeded = false
                for (seedId in seeds) {
                    try {
                        perSeed += source.recommendations(seedId)
                        poolSucceeded = true
                    } catch (e: IOException) {
                        TellypadLog.failure(e, "recommendations: couldn't fetch TMDB recommendations")
                    }
                }
                val seedCandidates = tv.tellypad.core.Recommendations.selectTmdbCandidates(
                    perSeed = perSeed,
                    followedIds = followedIds,
                    watching = watching,
                    excludedIds = skipIds,
                    limit = tv.tellypad.core.Recommendations.MAX_TMDB_CANDIDATES_PER_KIND,
                    ageRange = ageRange,
                )
                val trending = if (seedCandidates.size < tv.tellypad.core.Recommendations.MAX_TMDB_CANDIDATES_PER_KIND) {
                    try {
                        fetchTrending().also { poolSucceeded = true }
                    } catch (e: IOException) {
                        TellypadLog.failure(e, "recommendations: couldn't fetch TMDB trending")
                        emptyList()
                    }
                } else {
                    emptyList()
                }
                val candidates = if (poolSucceeded) {
                    tv.tellypad.core.Recommendations.selectTmdbCandidates(
                        perSeed = perSeed,
                        followedIds = followedIds,
                        watching = watching,
                        trending = trending,
                        excludedIds = skipIds,
                        limit = tv.tellypad.core.Recommendations.MAX_TMDB_CANDIDATES_PER_KIND,
                        ageRange = ageRange,
                    )
                } else {
                    emptyList()
                }
                val detailed = mutableListOf<Title>()
                var poolDetailSucceeded = false
                for (candidate in candidates) {
                    try {
                        detailed += candidate.copy(details = source.freshDetails(candidate.id))
                        poolDetailSucceeded = true
                    } catch (e: IOException) {
                        TellypadLog.failure(e, "recommendations: couldn't look up a recommended title")
                    }
                }
                val resolved = if (detailed.isNotEmpty()) {
                    tv.tellypad.core.Recommendations.fromTmdbCandidates(
                        detailed = detailed,
                        followedIds = followedIds + allSeedIds,
                        watching = watching,
                        watchable = watchable,
                        hiddenIds = savedState.hiddenRecommendations,
                        limit = tv.tellypad.core.Recommendations.MAX_ITEMS_PER_KIND,
                        ageRange = ageRange,
                    )
                } else {
                    emptyList()
                }
                val remaining = tv.tellypad.core.Recommendations.MAX_ITEMS_PER_KIND - resolved.size
                if (remaining <= 0 || shelves.isEmpty()) {
                    if (!poolSucceeded || (candidates.isNotEmpty() && !poolDetailSucceeded)) return null
                    return resolved
                }

                // Trending movies are mostly in theaters; top up from TMDB /discover filtered to Your services.
                val backfillLimit = (remaining + 4).coerceAtMost(tv.tellypad.core.Recommendations.MAX_TMDB_CANDIDATES_PER_KIND)
                val triedIds = skipIds + candidates.map { it.id }
                val discovered = mutableListOf<Title>()
                for ((country, services) in shelves) {
                    if (discovered.size >= backfillLimit * 2) break
                    try {
                        val page = source.wellRated(
                            serviceIds = services,
                            country = country,
                            plans = watchable.plans,
                            channels = watchable.channels,
                            isMovie = isMovie,
                            page = 1,
                        )
                        if (page.titles.isNotEmpty()) {
                            discovered += page.titles
                            poolSucceeded = true
                        }
                    } catch (e: IOException) {
                        TellypadLog.failure(e, "recommendations: couldn't fetch TMDB discover backfill")
                    }
                }
                if (!poolSucceeded) return null
                val backfillCandidates = tv.tellypad.core.Recommendations.selectTmdbCandidates(
                    perSeed = emptyList(),
                    followedIds = followedIds,
                    watching = watching,
                    trending = discovered,
                    excludedIds = triedIds,
                    limit = backfillLimit,
                    ageRange = ageRange,
                )
                val backfillDetailed = mutableListOf<Title>()
                for (candidate in backfillCandidates) {
                    try {
                        backfillDetailed += candidate.copy(details = source.freshDetails(candidate.id))
                        poolDetailSucceeded = true
                    } catch (e: IOException) {
                        TellypadLog.failure(e, "recommendations: couldn't look up a backfilled title")
                    }
                }
                if ((candidates.isNotEmpty() || backfillCandidates.isNotEmpty()) && !poolDetailSucceeded) return null
                val backfillResolved = if (backfillDetailed.isNotEmpty()) {
                    tv.tellypad.core.Recommendations.fromTmdbCandidates(
                        detailed = backfillDetailed,
                        followedIds = followedIds + allSeedIds,
                        watching = watching,
                        watchable = watchable,
                        hiddenIds = savedState.hiddenRecommendations,
                        limit = remaining,
                        ageRange = ageRange,
                    )
                } else {
                    emptyList()
                }
                return resolved + backfillResolved
            }

            val resolvedShows = resolvePool(showSeeds, isMovie = false, fetchTrending = source::trendingShows)
            val resolvedMovies = resolvePool(movieSeeds, isMovie = true, fetchTrending = source::trendingMovies)
            if (resolvedShows == null && resolvedMovies == null) return@launch
            update("TMDB recommendations") { latest ->
                val choicesUnchanged = latest.activeProfileId == savedState.activeProfileId &&
                    (latest.activeProfile?.ageRange ?: tv.tellypad.core.ProfileAgeRange.ALL) == ageRange &&
                    latest.tmdbRecommendations &&
                    latest.notMyServices == savedState.notMyServices &&
                    latest.myChannels == savedState.myChannels &&
                    latest.myPlans == savedState.myPlans
                if (!choicesUnchanged) {
                    latest
                } else {
                    val shows = resolvedShows ?: latest.cachedTmdbRecommendations.filterNot(tv.tellypad.core.Recommendations::isMovie)
                    val movies = resolvedMovies ?: latest.cachedTmdbRecommendations.filter(tv.tellypad.core.Recommendations::isMovie)
                    val kept = (shows + movies).filterNot {
                        tv.tellypad.core.Recommendations.hideKey(it) in latest.hiddenRecommendations
                    }
                    latest.copy(
                        cachedTmdbRecommendations = kept,
                        tmdbRecommendationsCheckedAtMillis = if (resolvedShows != null && resolvedMovies != null) at else latest.tmdbRecommendationsCheckedAtMillis,
                        watchingTmdbIds = prunedWatchingIds,
                    )
                }
            }
            discoverCursors.clear()
        }
    }

    private data class DiscoverCursor(
        val profileId: String?,
        val ageRange: tv.tellypad.core.ProfileAgeRange,
        val shelves: Map<String, Set<String>>,
        val plans: Set<String>,
        val channels: Set<String>,
        val nextPageByCountry: MutableMap<String, Int> = HashMap(),
        val exhaustedCountries: MutableSet<String> = HashSet(),
    )

    private val discoverCursors = java.util.concurrent.ConcurrentHashMap<Boolean, DiscoverCursor>()

    /**
     * Loads the next batch of TMDB Shows or Movies from `/discover` filtered to Your services when
     * the user scrolls near the end of a row or full-screen page. Returns the newly resolved titles
     * to append in view without moving existing cards, and tops up [SavedState.cachedTmdbRecommendations]
     * up to [tv.tellypad.core.Recommendations.MAX_CACHED_PER_KIND] per kind.
     */
    suspend fun loadMoreTmdbRecommendations(
        isMovie: Boolean,
        source: TitleSource?,
        watchable: Watchable,
        alreadyShownIds: Set<String> = emptySet(),
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ): List<tv.tellypad.core.RecommendedTitle> = kotlinx.coroutines.withContext(dispatcher) {
        if (source == null) return@withContext emptyList()
        val savedState = state.first()
        if (!savedState.tmdbRecommendations) return@withContext emptyList()
        val shelves = tv.tellypad.core.Picks.servicesByCountry(watchable)
        if (shelves.isEmpty()) return@withContext emptyList()

        val ageRange = savedState.activeProfile?.ageRange ?: tv.tellypad.core.ProfileAgeRange.ALL
        val cursor = discoverCursors.compute(isMovie) { _, existing ->
            if (existing != null &&
                existing.profileId == savedState.activeProfileId &&
                existing.ageRange == ageRange &&
                existing.shelves == shelves &&
                existing.plans == watchable.plans &&
                existing.channels == watchable.channels
            ) {
                existing
            } else {
                DiscoverCursor(
                    profileId = savedState.activeProfileId,
                    ageRange = ageRange,
                    shelves = shelves,
                    plans = watchable.plans,
                    channels = watchable.channels,
                )
            }
        }!!
        if (shelves.keys.all { it in cursor.exhaustedCountries }) return@withContext emptyList()

        val followedIds = savedState.followedSeries.mapTo(HashSet()) { it.tmdbId }
        val installedPackages = installedApps.first().ifEmpty { savedState.apps }.mapTo(HashSet()) { it.packageName }
        val baseWatching = Watching.row(savedState.shared, savedState.seen, installedPackages, savedState.hidden)
        val watching = if (isMovie) {
            baseWatching + savedState.finished.filter { it.isMovie == true }
        } else {
            baseWatching
        }
        val watchLaterIds = savedState.watchLater.mapNotNullTo(HashSet()) { it.tmdbId }
        val triedIds = HashSet<String>(followedIds.size + savedState.hiddenRecommendations.size + alreadyShownIds.size + watchLaterIds.size).apply {
            addAll(followedIds)
            addAll(savedState.hiddenRecommendations)
            addAll(alreadyShownIds)
            addAll(watchLaterIds)
        }
        val resolved = mutableListOf<tv.tellypad.core.RecommendedTitle>()
        val target = tv.tellypad.core.Recommendations.LOAD_MORE_BATCH
        var failed = false
        for (round in 0 until MAX_LOAD_MORE_ROUNDS) {
            if (resolved.size >= target) break
            val activeShelves = shelves.filterKeys { it !in cursor.exhaustedCountries }
            if (activeShelves.isEmpty()) break
            val discovered = mutableListOf<Title>()
            for ((country, services) in activeShelves) {
                val pageNum = cursor.nextPageByCountry[country] ?: 1
                if (pageNum > MAX_DISCOVER_PAGES) {
                    cursor.exhaustedCountries += country
                    continue
                }
                val page = try {
                    source.wellRated(
                        serviceIds = services,
                        country = country,
                        plans = watchable.plans,
                        channels = watchable.channels,
                        isMovie = isMovie,
                        page = pageNum,
                    )
                } catch (e: IOException) {
                    TellypadLog.failure(e, "recommendations: couldn't load more TMDB titles")
                    failed = true
                    break
                }
                cursor.nextPageByCountry[country] = pageNum + 1
                if (page.titles.isEmpty() || pageNum >= page.pages) {
                    cursor.exhaustedCountries += country
                }
                discovered += page.titles
            }
            if (failed && discovered.isEmpty()) break
            val remaining = target - resolved.size
            val candidates = tv.tellypad.core.Recommendations.selectTmdbCandidates(
                perSeed = emptyList(),
                followedIds = followedIds,
                watching = watching,
                trending = discovered,
                excludedIds = triedIds,
                limit = (remaining + 6).coerceAtMost(tv.tellypad.core.Recommendations.MAX_TMDB_CANDIDATES_PER_KIND),
                ageRange = ageRange,
            )
            triedIds += candidates.map { it.id }
            val detailed = mutableListOf<Title>()
            for (candidate in candidates) {
                try {
                    detailed += candidate.copy(details = source.details(candidate.id))
                } catch (e: IOException) {
                    TellypadLog.failure(e, "recommendations: couldn't look up a paginated title")
                }
            }
            if (detailed.isNotEmpty()) {
                val batch = tv.tellypad.core.Recommendations.fromTmdbCandidates(
                    detailed = detailed,
                    followedIds = followedIds,
                    watching = watching,
                    watchable = watchable,
                    hiddenIds = savedState.hiddenRecommendations,
                    limit = remaining,
                    ageRange = ageRange,
                )
                resolved += batch
                triedIds += batch.mapNotNull { it.tmdbId }
            }
            if (failed) break
        }
        if (resolved.isNotEmpty()) {
            TellypadLog.event(
                "recommendations: loaded %s more %s",
                safe(resolved.size),
                safe(if (isMovie) "movies" else "shows"),
            )
            update("more TMDB recommendations") { latest ->
                val choicesUnchanged = latest.activeProfileId == savedState.activeProfileId &&
                    (latest.activeProfile?.ageRange ?: tv.tellypad.core.ProfileAgeRange.ALL) == ageRange &&
                    latest.tmdbRecommendations &&
                    latest.notMyServices == savedState.notMyServices &&
                    latest.myChannels == savedState.myChannels &&
                    latest.myPlans == savedState.myPlans
                if (!choicesUnchanged) {
                    latest
                } else {
                    val (existingMovies, existingShows) = latest.cachedTmdbRecommendations.partition(tv.tellypad.core.Recommendations::isMovie)
                    val nextShows = if (isMovie) {
                        existingShows
                    } else {
                        tv.tellypad.core.Recommendations.appendUnique(
                            existing = existingShows,
                            incoming = resolved,
                            excludedKeys = latest.hiddenRecommendations,
                        ).take(tv.tellypad.core.Recommendations.MAX_CACHED_PER_KIND)
                    }
                    val nextMovies = if (isMovie) {
                        tv.tellypad.core.Recommendations.appendUnique(
                            existing = existingMovies,
                            incoming = resolved,
                            excludedKeys = latest.hiddenRecommendations,
                        ).take(tv.tellypad.core.Recommendations.MAX_CACHED_PER_KIND)
                    } else {
                        existingMovies
                    }
                    latest.copy(cachedTmdbRecommendations = nextShows + nextMovies)
                }
            }
        }
        resolved
    }

    private var youtubeThumbnailsRefresh: Job? = null

    /**
     * Fills missing thumbnails for YouTube items in Continue watching using the user's YouTube API
     * key, caching both hits and misses on disk in [SavedState.watchingYouTubeThumbs] so each video
     * title is looked up at most once. Transient network or quota errors are not cached as misses.
     */
    fun refreshYouTubeThumbnails(
        youtube: tv.tellypad.data.YouTubeSource?,
        force: Boolean = false,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
        hasArt: (String) -> Boolean = { true },
    ) {
        if (youtube == null) return
        if (!force && youtubeThumbnailsRefresh?.isActive == true) return
        youtubeThumbnailsRefresh?.cancel()
        youtubeThumbnailsRefresh = scope.launch(dispatcher) {
            val savedState = state.first()
            val installedPackages = savedState.apps.mapTo(HashSet()) { it.packageName }
            val watching = Watching.row(savedState.shared, savedState.seen, installedPackages, savedState.hidden)
            val missing = watching.filter {
                val art = it.art
                tv.tellypad.core.YouTubeVideos.isYouTubePackage(it.packageName) &&
                    (art == null || !hasArt(art))
            }
            if (missing.isEmpty()) return@launch

            val updatedThumbs = LinkedHashMap(savedState.watchingYouTubeThumbs)
            var cacheChanged = false
            var anyArtResolved = false

            for (item in missing) {
                val fromLink = tv.tellypad.core.YouTubeVideos.idOf(item)?.let(tv.tellypad.core.YouTubeVideos::thumbnailUrl)
                if (fromLink != null) {
                    anyArtResolved = true
                    continue
                }
                val key = tv.tellypad.core.YouTubeVideos.watchingThumbnailCacheKey(item.title)
                if (key.isEmpty()) continue
                val existing = updatedThumbs[key]
                if (existing != null && (!force || existing.isNotEmpty())) {
                    if (existing.isNotEmpty()) anyArtResolved = true
                    continue
                }
                val resolved = try {
                    youtube.searchThumbnail(item.title)
                } catch (e: tv.tellypad.data.YouTubeQuotaExceededException) {
                    TellypadLog.failure(e, "youtube: thumbnail lookup hit daily quota")
                    break
                } catch (e: tv.tellypad.data.KeyRefusedException) {
                    TellypadLog.failure(e, "youtube: thumbnail lookup key refused")
                    break
                } catch (e: java.io.IOException) {
                    TellypadLog.failure(e, "youtube: thumbnail lookup failed")
                    continue
                }
                updatedThumbs[key] = resolved.orEmpty()
                cacheChanged = true
                if (!resolved.isNullOrEmpty()) anyArtResolved = true
            }

            if (!cacheChanged && !anyArtResolved) return@launch

            val activeKeys = watching
                .filter { tv.tellypad.core.YouTubeVideos.isYouTubePackage(it.packageName) }
                .mapTo(HashSet()) { tv.tellypad.core.YouTubeVideos.watchingThumbnailCacheKey(it.title) }
            val prunedThumbs = pruneThumbCache(updatedThumbs, activeKeys)

            update("YouTube thumbnails") { latest ->
                latest.copy(
                    seen = applyCachedYouTubeThumbs(latest.seen, prunedThumbs, hasArt),
                    shared = applyCachedYouTubeThumbs(latest.shared, prunedThumbs, hasArt),
                    watchingYouTubeThumbs = prunedThumbs,
                )
            }
            if (anyArtResolved) {
                snapshot.value?.let { current ->
                    val enrichedSeen = applyCachedYouTubeThumbs(current.seen, prunedThumbs, hasArt)
                    val enrichedShared = applyCachedYouTubeThumbs(current.shared, prunedThumbs, hasArt)
                    if (enrichedSeen != current.seen || enrichedShared != current.shared) {
                        snapshot.value = current.copy(seen = enrichedSeen, shared = enrichedShared)
                    }
                }
            }
        }
    }

    private fun applyCachedYouTubeThumbs(
        items: List<WatchItem>,
        thumbs: Map<String, String>,
        hasArt: (String) -> Boolean = { true },
    ): List<WatchItem> = items.map { item ->
        val art = item.art
        val artMissing = art == null || !hasArt(art)
        if (!artMissing || !tv.tellypad.core.YouTubeVideos.isYouTubePackage(item.packageName)) {
            item
        } else {
            val url = tv.tellypad.core.YouTubeVideos.idOf(item)?.let(tv.tellypad.core.YouTubeVideos::thumbnailUrl)
                ?: thumbs[tv.tellypad.core.YouTubeVideos.watchingThumbnailCacheKey(item.title)]
            if (!url.isNullOrBlank()) item.copy(art = url) else item
        }
    }

    private fun pruneThumbCache(
        cache: Map<String, String>,
        activeKeys: Set<String>,
        maxEntries: Int = 50,
    ): Map<String, String> {
        if (cache.size <= maxEntries) return cache
        val kept = LinkedHashMap<String, String>()
        cache.forEach { (k, v) -> if (k in activeKeys) kept[k] = v }
        val extras = cache.entries.filter { it.key !in kept }
        val room = (maxEntries - kept.size).coerceAtLeast(0)
        extras.takeLast(room).forEach { kept[it.key] = it.value }
        return kept
    }

    /** Follows a YouTube channel and immediately refreshes its public RSS feed when newly followed. */
    fun followYouTubeChannel(
        channel: tv.tellypad.core.FollowedYouTubeChannel,
        feedSource: tv.tellypad.data.YouTubeFeedSource? = null,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ) {
        scope.launch {
            var added = false
            update("followed YouTube channels") { current ->
                val wasFollowed = tv.tellypad.core.YouTubeChannels.isFollowed(current.followedYouTubeChannels, channel.channelId)
                added = !wasFollowed
                current.copy(
                    followedYouTubeChannels = tv.tellypad.core.YouTubeChannels.follow(current.followedYouTubeChannels, channel),
                )
            }
            if (added && feedSource != null) {
                refreshYouTubeChannels(feedSource, forceId = channel.channelId, dispatcher = dispatcher)
            }
        }
    }

    fun unfollowYouTubeChannel(channelId: String) {
        scope.launch {
            update("followed YouTube channels") { current ->
                current.copy(
                    followedYouTubeChannels = tv.tellypad.core.YouTubeChannels.unfollow(current.followedYouTubeChannels, channelId),
                )
            }
        }
    }

    /** Dismisses one YouTube upload from Home without unfollowing its channel. */
    fun hideYouTubeVideo(videoId: String) {
        if (!tv.tellypad.core.YouTubeVideos.isValidVideoId(videoId)) return
        if (videoId in deferredScrolledVideos.value) {
            deferredScrolledVideos.value = deferredScrolledVideos.value - videoId
        }
        if (snapshot.value?.keptOpenedVideo?.matchesUpload(videoId) == true) {
            snapshot.value = snapshot.value?.copy(keptOpenedVideo = null)
        }
        scope.launch {
            update("hidden YouTube uploads") { current ->
                current.copy(
                    hiddenYouTubeVideos = tv.tellypad.core.YouTubeChannels.rememberHiddenVideos(
                        existing = current.hiddenYouTubeVideos,
                        adding = listOf(videoId),
                    ),
                )
            }
        }
    }

    /** Restores a YouTube upload that was marked hidden when scrolled off screen. */
    fun unhideYouTubeVideo(videoId: String) {
        if (!tv.tellypad.core.YouTubeVideos.isValidVideoId(videoId)) return
        scope.launch {
            val saved = update("unhidden YouTube uploads") { current ->
                current.copy(
                    hiddenYouTubeVideos = current.hiddenYouTubeVideos - videoId,
                )
            }
            if (saved && videoId in deferredScrolledVideos.value) {
                deferredScrolledVideos.value = deferredScrolledVideos.value - videoId
            }
        }
    }

    private var youtubeChannelsRefresh: Job? = null

    /**
     * Fetches YouTube's public Atom RSS feeds (0 API quota) for any followed channels due for a
     * refresh, saving updated uploads for the next Home visit so nothing on Home moves in view.
     */
    fun refreshYouTubeChannels(
        feedSource: tv.tellypad.data.YouTubeFeedSource,
        forceId: String? = null,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ) {
        youtubeChannelsRefresh?.cancel()
        youtubeChannelsRefresh = scope.launch(dispatcher) {
            val savedAtStart = state.first()
            val originProfileId = savedAtStart.activeProfileId
            val current = savedAtStart.followedYouTubeChannels
            if (current.isEmpty()) return@launch
            val at = now()
            val due = current.filter { it.channelId == forceId || tv.tellypad.core.YouTubeChannels.needsRefresh(it, at) }
            if (due.isEmpty()) return@launch
            val refreshed = HashMap<String, tv.tellypad.core.FollowedYouTubeChannel>(due.size)
            for (channel in due) {
                refreshed[channel.channelId] = try {
                    val feed = feedSource.feed(channel.channelId)
                    if (feed != null) {
                        tv.tellypad.core.YouTubeChannels.applyFeed(channel, feed, at)
                    } else {
                        tv.tellypad.core.YouTubeChannels.markChecked(channel, at)
                    }
                } catch (e: IOException) {
                    TellypadLog.failure(e, "youtube-feed: couldn't refresh a followed channel")
                    tv.tellypad.core.YouTubeChannels.markChecked(channel, at)
                }
            }
            if (refreshed.isEmpty()) return@launch
            update("followed YouTube channels") { savedState ->
                if (savedState.activeProfileId != originProfileId) {
                    savedState
                } else {
                    savedState.copy(
                        followedYouTubeChannels = savedState.followedYouTubeChannels.map { refreshed[it.channelId] ?: it },
                    )
                }
            }
        }
    }

    private var youtubeSubscriptionsRefresh: Job? = null

    /** Outcome of saving an interactive YouTube subscription import. */
    sealed interface YouTubeImportResult {
        data class Saved(val addedCount: Int) : YouTubeImportResult
        data object ProfileChanged : YouTubeImportResult
        data object Failed : YouTubeImportResult
    }

    /**
     * Merges [channels] imported from YouTube into the active profile's followed channels, records
     * [accountName] locally for daily silent refresh, and fetches their RSS feeds. When
     * [checkProfile] is true, aborts without writing if the active profile changed since
     * [expectedProfileId] was captured.
     */
    suspend fun importYouTubeSubscriptions(
        accountName: String?,
        channels: List<tv.tellypad.core.YouTubeChannelRef>,
        feedSource: tv.tellypad.data.YouTubeFeedSource? = null,
        expectedProfileId: String? = null,
        checkProfile: Boolean = false,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ): YouTubeImportResult {
        val cleanAccount = accountName?.trim()?.ifEmpty { null }
        val at = now()
        var addedCount = 0
        var profileChanged = false
        val ok = update("YouTube subscriptions") { current ->
            if (checkProfile && current.activeProfileId != expectedProfileId) {
                profileChanged = true
                current
            } else {
                val merged = tv.tellypad.core.YouTubeSubscriptions.merge(current.followedYouTubeChannels, channels)
                addedCount = (merged.size - current.followedYouTubeChannels.size).coerceAtLeast(0)
                current.copy(
                    followedYouTubeChannels = merged,
                    youtubeAccount = cleanAccount ?: current.youtubeAccount,
                    youtubeSubscriptionsCheckedAtMillis = at,
                )
            }
        }
        if (!ok) return YouTubeImportResult.Failed
        if (profileChanged) return YouTubeImportResult.ProfileChanged
        if (feedSource != null) {
            refreshYouTubeChannels(feedSource, dispatcher = dispatcher)
        }
        return YouTubeImportResult.Saved(addedCount)
    }

    /** Disconnects the active profile's linked YouTube account (stops daily refresh; keeps followed channels). */
    fun disconnectYouTubeAccount() {
        youtubeSubscriptionsRefresh?.cancel()
        scope.launch {
            update("YouTube account", sync = false) { current ->
                if (current.youtubeAccount == null && current.youtubeSubscriptionsCheckedAtMillis == 0L) {
                    current
                } else {
                    current.copy(
                        youtubeAccount = null,
                        youtubeSubscriptionsCheckedAtMillis = 0L,
                    )
                }
            }
        }
    }

    /**
     * Silently refreshes the active profile's connected YouTube subscriptions at most once per day
     * without showing any consent UI on Home.
     */
    fun refreshYouTubeSubscriptionsIfDue(
        context: android.content.Context,
        authClient: tv.tellypad.data.YouTubeAuthClient,
        source: tv.tellypad.data.YouTubeSubscriptionsSource,
        feedSource: tv.tellypad.data.YouTubeFeedSource? = null,
        force: Boolean = false,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ) {
        youtubeSubscriptionsRefresh?.cancel()
        youtubeSubscriptionsRefresh = scope.launch(dispatcher) {
            val savedAtStart = state.first()
            val account = savedAtStart.youtubeAccount?.trim()?.ifEmpty { null } ?: return@launch
            val originProfileId = savedAtStart.activeProfileId
            val at = now()
            if (!force && !tv.tellypad.core.YouTubeSubscriptions.needsRefresh(account, savedAtStart.youtubeSubscriptionsCheckedAtMillis, at)) {
                return@launch
            }
            val auth = authClient.authorize(context, account)
            val authorized = auth as? tv.tellypad.data.YouTubeAuthResult.Authorized ?: return@launch
            val imported = try {
                source.listSubscriptions(authorized.accessToken)
            } catch (e: IOException) {
                TellypadLog.failure(e, "youtube-subs: couldn't refresh subscriptions")
                return@launch
            }
            var mergedAny = false
            val ok = update("YouTube subscriptions") { latest ->
                if (latest.activeProfileId != originProfileId || latest.youtubeAccount != savedAtStart.youtubeAccount) {
                    latest
                } else {
                    val merged = tv.tellypad.core.YouTubeSubscriptions.merge(latest.followedYouTubeChannels, imported)
                    mergedAny = merged != latest.followedYouTubeChannels
                    latest.copy(
                        followedYouTubeChannels = merged,
                        youtubeSubscriptionsCheckedAtMillis = at,
                    )
                }
            }
            if (ok && mergedAny && feedSource != null) {
                refreshYouTubeChannels(feedSource, dispatcher = dispatcher)
            }
        }
    }

    private var youtubePlaylistRefresh: Job? = null

    /** Sets or clears the active profile's linked Unlisted/Public YouTube playlist for Watch later. */
    fun setYouTubePlaylist(playlistId: String?, feedSource: tv.tellypad.data.YouTubeFeedSource? = null) {
        val cleaned = playlistId?.trim()?.takeIf { tv.tellypad.core.YouTubePlaylists.isValidPlaylistId(it) }
        if (cleaned == null) youtubePlaylistRefresh?.cancel()
        scope.launch {
            update("YouTube playlist", sync = false) { current ->
                if (cleaned == current.youtubePlaylistId) {
                    current
                } else {
                    current.copy(
                        youtubePlaylistId = cleaned,
                        youtubePlaylistName = null,
                        cachedPlaylistVideos = emptyList(),
                        youtubePlaylistCheckedAtMillis = 0L,
                    )
                }
            }
            if (cleaned != null && feedSource != null) {
                refreshYouTubePlaylist(feedSource, force = true)
            }
        }
    }

    /**
     * Fetches YouTube's public Atom RSS feed (0 API quota) for the active profile's linked
     * playlist if due for a refresh, saving updated videos for the next Home visit.
     */
    fun refreshYouTubePlaylist(
        feedSource: tv.tellypad.data.YouTubeFeedSource,
        force: Boolean = false,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ) {
        if (!force && youtubePlaylistRefresh?.isActive == true) return
        youtubePlaylistRefresh?.cancel()
        youtubePlaylistRefresh = scope.launch(dispatcher) {
            val savedAtStart = state.first()
            val originProfileId = savedAtStart.activeProfileId
            val playlistId = savedAtStart.youtubePlaylistId ?: return@launch
            val at = now()
            if (!force && !tv.tellypad.core.YouTubePlaylists.needsRefresh(savedAtStart.youtubePlaylistCheckedAtMillis, at)) {
                return@launch
            }
            val feed = try {
                feedSource.playlistFeed(playlistId)
            } catch (e: IOException) {
                TellypadLog.failure(e, "youtube-playlist: couldn't refresh playlist feed")
                null
            }
            val videos = feed?.videos?.take(tv.tellypad.core.YouTubePlaylists.MAX_CACHED_VIDEOS)
            if (videos != null) {
                TellypadLog.event("youtube-playlist: refreshed %s videos", safe(videos.size))
            } else {
                TellypadLog.event("youtube-playlist: no feed returned")
            }
            update("YouTube playlist", sync = false) { savedState ->
                if (savedState.activeProfileId != originProfileId || savedState.youtubePlaylistId != playlistId) {
                    savedState
                } else if (feed != null && videos != null) {
                    savedState.copy(
                        youtubePlaylistName = feed.name?.trim()?.ifEmpty { null } ?: savedState.youtubePlaylistName,
                        cachedPlaylistVideos = videos,
                        youtubePlaylistCheckedAtMillis = at,
                    )
                } else {
                    savedState.copy(youtubePlaylistCheckedAtMillis = at)
                }
            }
        }
    }

    /** Follows or unfollows a sports league or team; refreshes ESPN scoreboards when newly followed. */
    fun toggleFollowSport(sport: FollowedSport, source: SportsSource? = null) {
        scope.launch {
            var added = false
            update("followed sports") { current ->
                val wasFollowed = Sports.isFollowed(current.followedSports, sport.key)
                added = !wasFollowed
                val updated = Sports.toggle(current.followedSports, sport)
                val activeLeagues = updated.mapTo(HashSet()) { it.leagueId }
                current.copy(
                    followedSports = updated,
                    cachedSportEvents = current.cachedSportEvents.filter { it.leagueId in activeLeagues },
                    sportsCheckedAtMillis = current.sportsCheckedAtMillis.filterKeys { it in activeLeagues },
                )
            }
            if (added && source != null) {
                refreshSports(source, force = true)
            }
        }
    }

    fun unfollowSport(key: String) {
        scope.launch {
            update("followed sports") { current ->
                val updated = Sports.unfollow(current.followedSports, key)
                val activeLeagues = updated.mapTo(HashSet()) { it.leagueId }
                current.copy(
                    followedSports = updated,
                    cachedSportEvents = current.cachedSportEvents.filter { it.leagueId in activeLeagues },
                    sportsCheckedAtMillis = current.sportsCheckedAtMillis.filterKeys { it in activeLeagues },
                )
            }
        }
    }

    private var sportsRefresh: Job? = null

    /** When each league was last asked for, whether or not ESPN answered. */
    private val sportsAskedAtMillis = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Keeps followed games' progress up to date for as long as it's running, which is while Home shows.
     * A refresh already started then still finishes, so a short visit has new games for the next one.
     */
    suspend fun keepSportsFresh(
        source: SportsSource,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ) {
        while (true) {
            refreshSports(source, dispatcher = dispatcher)
            delay(SPORTS_TICK_MILLIS)
        }
    }

    /**
     * [games] as far along as they're known to be, for as long as it's collected. It looks again as time
     * passes too, so if ESPN stops answering, a game doesn't stay at half time.
     */
    fun progress(games: List<tv.tellypad.core.FollowedGame>): Flow<List<tv.tellypad.core.FollowedGame>> {
        val ticks = kotlinx.coroutines.flow.flow {
            while (true) {
                emit(Unit)
                delay(SPORTS_TICK_MILLIS)
            }
        }
        val saved = state.map { it.cachedSportEvents to it.sportsCheckedAtMillis }.distinctUntilChanged()
        return kotlinx.coroutines.flow.flow {
            // Kept here as well as in what's saved, which drops a game once ESPN leaves it out.
            var last = games.map { it.copy(event = it.event.copy(checkedAtMillis = now())) }
            combine(saved, ticks) { (latest, checkedAt), _ ->
                last = Sports.updateGames(last, latest, checkedAt)
                Sports.asKnown(last, now())
            }.collect { emit(it) }
        }.distinctUntilChanged()
    }

    /**
     * Refreshes ESPN scoreboards in the background for any followed leagues due for a refresh, and
     * checks on the games being played in the others. Home shows how far along its games are at once,
     * and anything that would move its cards at the next visit.
     */
    fun refreshSports(
        source: SportsSource,
        force: Boolean = false,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    ) {
        if (!force && sportsRefresh?.isActive == true) return
        sportsRefresh?.cancel()
        sportsRefresh = scope.launch(dispatcher) {
            val savedState = state.first()
            val originProfileId = savedState.activeProfileId
            val at = now()
            val (on, others) = savedState.followedSports.map { it.leagueId }.distinct()
                .filter { force || at - (sportsAskedAtMillis[it] ?: 0L) !in 0 until Sports.GAME_CHECK_INTERVAL_MILLIS }
                .partition { Sports.hasGameOn(it, savedState.followedSports, savedState.cachedSportEvents, at) }
            // The leagues with a game on come first, as what they show is the most out of date.
            for (leagueId in on + others) {
                val league = Sports.league(leagueId) ?: continue
                val whole = force || Sports.needsRefresh(savedState.sportsCheckedAtMillis[leagueId] ?: 0L, at)
                if (!whole && leagueId !in on) continue
                sportsAskedAtMillis[leagueId] = at
                try {
                    if (whole) {
                        val saved = savedState.cachedSportEvents.filter { it.leagueId == leagueId }
                        saveScoreboard(leagueId, source.scoreboard(league, saved), at, originProfileId)
                    } else {
                        val current = source.current(league).map { it.copy(checkedAtMillis = at) }
                        update("games being played") {
                            if (it.activeProfileId != originProfileId) it
                            else it.copy(cachedSportEvents = Sports.updateEvents(it.cachedSportEvents, current))
                        }
                    }
                } catch (e: IOException) {
                    TellypadLog.failure(e, "sports: couldn't refresh league %s", safe(leagueId))
                }
            }
        }
    }

    private suspend fun saveScoreboard(leagueId: String, events: List<SportEvent>, at: Long, originProfileId: String?) {
        update("followed sports") { current ->
            if (current.activeProfileId != originProfileId || current.followedSports.none { it.leagueId == leagueId }) {
                return@update current
            }
            current.copy(
                cachedSportEvents = current.cachedSportEvents.filter { it.leagueId != leagueId } + events,
                sportsCheckedAtMillis = current.sportsCheckedAtMillis + (leagueId to at),
            )
        }
    }

    /** Adds a new household profile. Returns true if saved. */
    suspend fun addProfileNow(
        name: String,
        colorIndex: Int? = null,
        defaultName: String = tv.tellypad.core.Profiles.DEFAULT_NAME,
    ): Boolean {
        var addedCount = 0
        val ok = update("profiles") { current ->
            val result = tv.tellypad.core.Profiles.add(
                profiles = current.profiles,
                activeId = current.activeProfileId,
                currentData = current.currentProfileData(),
                rawName = name,
                colorIndex = colorIndex,
                defaultName = defaultName,
            ) ?: return@update current
            addedCount = result.profiles.size
            current.copy(
                profiles = result.profiles,
                activeProfileId = result.activeProfileId,
            )
        }
        if (ok && addedCount > 0) TellypadLog.event("profiles: added profile (%s total)", safe(addedCount))
        return ok && addedCount > 0
    }

    fun addProfile(
        name: String,
        colorIndex: Int? = null,
        defaultName: String = tv.tellypad.core.Profiles.DEFAULT_NAME,
    ) {
        scope.launch { addProfileNow(name, colorIndex, defaultName) }
    }

    /** Switches to [profileId], stashing the active profile's state and loading the target's. */
    suspend fun switchProfileNow(profileId: String): Boolean {
        var switched = false
        val ok = update("active profile", sync = false) { current ->
            val result = tv.tellypad.core.Profiles.switchTo(
                profiles = current.profiles,
                activeId = current.activeProfileId,
                currentData = current.currentProfileData(),
                targetId = profileId,
            ) ?: return@update current
            switched = true
            current.withProfileData(result.nextData).copy(
                profiles = result.profiles,
                activeProfileId = result.activeProfileId,
            )
        }
        if (ok && switched) {
            cancelProfileRefreshes()
            TellypadLog.event("profiles: switched active profile")
            shown()
        }
        return ok && switched
    }

    fun switchProfile(profileId: String) {
        scope.launch { switchProfileNow(profileId) }
    }

    fun renameProfile(profileId: String, name: String) {
        scope.launch {
            var renamed = false
            val ok = update("profile name") { current ->
                val updated = tv.tellypad.core.Profiles.rename(current.profiles, profileId, name)
                if (updated == current.profiles) return@update current
                renamed = true
                current.copy(profiles = updated)
            }
            if (ok && renamed) TellypadLog.event("profiles: renamed profile")
        }
    }

    fun setProfileColor(profileId: String, colorIndex: Int) {
        scope.launch {
            update("profile color") { current ->
                current.copy(profiles = tv.tellypad.core.Profiles.setColor(current.profiles, profileId, colorIndex))
            }
        }
    }

    /** Updates [profileId]'s age range and clears its cached TMDB recommendations when changed. */
    fun setProfileAgeRange(profileId: String, ageRange: tv.tellypad.core.ProfileAgeRange) {
        scope.launch {
            update("profile age range") { current ->
                val activeId = current.activeProfile?.id
                val existing = current.profiles.firstOrNull { it.id == profileId } ?: return@update current
                if (existing.ageRange == ageRange) return@update current
                val updatedProfiles = tv.tellypad.core.Profiles.setAgeRange(current.profiles, profileId, ageRange)
                if (profileId == activeId) {
                    tmdbRecommendationsRefresh?.cancel()
                    current.copy(
                        profiles = updatedProfiles,
                        cachedTmdbRecommendations = emptyList(),
                        tmdbRecommendationsCheckedAtMillis = 0L,
                    )
                } else {
                    current.copy(profiles = updatedProfiles)
                }
            }
        }
    }

    /** Deletes [profileId] if another profile remains, switching active profile if needed. */
    suspend fun deleteProfileNow(profileId: String): Boolean {
        var remainingCount = 0
        var activeChanged = false
        val ok = update("profiles") { current ->
            val result = tv.tellypad.core.Profiles.delete(
                profiles = current.profiles,
                activeId = current.activeProfileId,
                currentData = current.currentProfileData(),
                targetId = profileId,
            ) ?: return@update current
            remainingCount = result.profiles.size
            activeChanged = result.activeProfileId != current.activeProfileId
            current.withProfileData(result.nextData).copy(
                profiles = result.profiles,
                activeProfileId = result.activeProfileId,
            )
        }
        if (ok && remainingCount > 0) {
            TellypadLog.event("profiles: deleted profile (%s left)", safe(remainingCount))
            if (activeChanged) {
                cancelProfileRefreshes()
                shown()
            }
        }
        return ok && remainingCount > 0
    }

    fun deleteProfile(profileId: String) {
        scope.launch { deleteProfileNow(profileId) }
    }

    /** Moves a Continue watching [item] from the active profile to [targetProfileId]. */
    fun moveWatchingToProfile(item: WatchItem, targetProfileId: String) {
        val at = maxOf(item.at, now())
        scope.launch {
            var moved = false
            val ok = update("Continue watching", sync = false) { current ->
                val shared = current.shared + snapshot.value?.shared.orEmpty()
                val result = tv.tellypad.core.Profiles.moveWatchItem(
                    profiles = current.profiles,
                    activeId = current.activeProfileId,
                    currentData = current.currentProfileData(),
                    item = item,
                    targetId = targetProfileId,
                    hiddenAt = at,
                    shared = shared,
                ) ?: return@update current
                val keys = Watching.hideKeys(item, shared + current.seen)
                if (deferredWatchlistHides.value.isNotEmpty()) deferredWatchlistHides.value = deferredWatchlistHides.value - keys
                moved = true
                current.withProfileData(result.nextCurrentData).copy(
                    profiles = result.profiles,
                    activeProfileId = result.activeProfileId,
                )
            }
            if (ok && moved) TellypadLog.event("profiles: moved Continue watching item to another profile")
        }
    }

    /** Moves a Watch later [item] from the active profile to [targetProfileId]. */
    fun moveLaterToProfile(item: tv.tellypad.core.LaterItem, targetProfileId: String) {
        val at = now()
        scope.launch {
            var moved = false
            val ok = update("Watch later", sync = false) { current ->
                val shared = current.shared + snapshot.value?.shared.orEmpty()
                val result = tv.tellypad.core.Profiles.moveLaterItem(
                    profiles = current.profiles,
                    activeId = current.activeProfileId,
                    currentData = current.currentProfileData(),
                    item = item,
                    targetId = targetProfileId,
                    nowMillis = at,
                    shared = shared,
                ) ?: return@update current
                item.watching?.let { underlying ->
                    val keys = Watching.hideKeys(underlying, shared + current.seen)
                    if (deferredWatchlistHides.value.isNotEmpty()) deferredWatchlistHides.value = deferredWatchlistHides.value - keys
                }
                moved = true
                current.withProfileData(result.nextCurrentData).copy(
                    profiles = result.profiles,
                    activeProfileId = result.activeProfileId,
                )
            }
            if (ok && moved) TellypadLog.event("profiles: moved Watch later item to another profile")
        }
    }

    /** Moves a followed TV [series] from the active profile to [targetProfileId]. */
    fun moveFollowedSeriesToProfile(series: FollowedSeries, targetProfileId: String) {
        scope.launch {
            var moved = false
            val ok = update("followed shows") { current ->
                val result = tv.tellypad.core.Profiles.moveFollowedSeries(
                    profiles = current.profiles,
                    activeId = current.activeProfileId,
                    currentData = current.currentProfileData(),
                    series = series,
                    targetId = targetProfileId,
                ) ?: return@update current
                moved = true
                current.withProfileData(result.nextCurrentData).copy(
                    profiles = result.profiles,
                    activeProfileId = result.activeProfileId,
                )
            }
            if (ok && moved) TellypadLog.event("profiles: moved followed series to another profile")
        }
    }

    /** Moves a followed YouTube [channel] from the active profile to [targetProfileId]. */
    fun moveFollowedYouTubeChannelToProfile(channel: tv.tellypad.core.FollowedYouTubeChannel, targetProfileId: String) {
        scope.launch {
            var moved = false
            val ok = update("followed YouTube channels") { current ->
                val result = tv.tellypad.core.Profiles.moveFollowedYouTubeChannel(
                    profiles = current.profiles,
                    activeId = current.activeProfileId,
                    currentData = current.currentProfileData(),
                    channel = channel,
                    targetId = targetProfileId,
                ) ?: return@update current
                moved = true
                current.withProfileData(result.nextCurrentData).copy(
                    profiles = result.profiles,
                    activeProfileId = result.activeProfileId,
                )
            }
            if (ok && moved) TellypadLog.event("profiles: moved followed YouTube channel to another profile")
        }
    }

    /** Hides [item] from the active profile's recommendations and saves it to [targetProfileId]'s Watch later. */
    fun moveRecommendationToProfile(item: tv.tellypad.core.RecommendedTitle, targetProfileId: String) {
        if (snapshot.value?.keptOpenedVideo?.matchesRecommendation(item) == true) {
            snapshot.value = snapshot.value?.copy(keptOpenedVideo = null)
        }
        val at = now()
        scope.launch {
            var moved = false
            val ok = update("recommendations", sync = false) { current ->
                val result = tv.tellypad.core.Profiles.moveRecommendation(
                    profiles = current.profiles,
                    activeId = current.activeProfileId,
                    currentData = current.currentProfileData(),
                    item = item,
                    targetId = targetProfileId,
                    nowMillis = at,
                ) ?: return@update current
                moved = true
                current.withProfileData(result.nextCurrentData).copy(
                    profiles = result.profiles,
                    activeProfileId = result.activeProfileId,
                )
            }
            if (ok && moved) TellypadLog.event("profiles: moved recommendation to another profile")
        }
    }

    /** Moves a followed [sport] from the active profile to [targetProfileId]. */
    fun moveFollowedSportToProfile(sport: FollowedSport, targetProfileId: String) {
        scope.launch {
            var moved = false
            val ok = update("followed sports") { current ->
                val result = tv.tellypad.core.Profiles.moveFollowedSport(
                    profiles = current.profiles,
                    activeId = current.activeProfileId,
                    currentData = current.currentProfileData(),
                    sport = sport,
                    targetId = targetProfileId,
                ) ?: return@update current
                moved = true
                current.withProfileData(result.nextCurrentData).copy(
                    profiles = result.profiles,
                    activeProfileId = result.activeProfileId,
                )
            }
            if (ok && moved) TellypadLog.event("profiles: moved followed sport to another profile")
        }
    }

    private fun cancelProfileRefreshes() {
        followingRefresh?.cancel()
        tmdbRecommendationsRefresh?.cancel()
        youtubeThumbnailsRefresh?.cancel()
        youtubeChannelsRefresh?.cancel()
        youtubeSubscriptionsRefresh?.cancel()
        youtubePlaylistRefresh?.cancel()
        sportsRefresh?.cancel()
        sportsAskedAtMillis.clear()
    }

    private fun changeDock(change: (dock: List<String>, shown: Set<String>) -> List<String>) {
        val home = home.value?.apps ?: return
        val shown = (home.dock + home.others).mapTo(HashSet()) { it.packageName }
        scope.launch {
            update("the dock") { it.copy(dock = change(it.dock ?: Home.defaultDock(shown), shown)) }
        }
    }

    /** False if it couldn't be saved. Pass [sync] = false for local profile swaps so they don't overwrite other TVs. */
    private suspend fun update(what: String, sync: Boolean = true, change: (SavedState) -> SavedState): Boolean {
        return try {
            saved.updateData { current ->
                val next = change(current)
                if (!sync) return@updateData next
                val beforeBundle = current.toSettingsBundle()
                val afterBundle = next.toSettingsBundle()
                val changed = tv.tellypad.core.SettingsSync.changedFields(beforeBundle, afterBundle)
                if (changed.isNotEmpty()) {
                    val stamp = maxOf(now(), current.settingsUpdatedAtMillis + 1L)
                    val baseStamps = tv.tellypad.core.SettingsSync.effectiveTimestamps(
                        beforeBundle,
                        current.settingsFieldUpdatedAt,
                        current.settingsUpdatedAtMillis,
                    )
                    next.copy(
                        settingsUpdatedAtMillis = stamp,
                        settingsFieldUpdatedAt = baseStamps + changed.associateWith { stamp },
                    )
                } else {
                    next
                }
            }
            true
        } catch (e: IOException) {
            // Full or failing storage: Home keeps working, and this change is lost.
            TellypadLog.failure(e, "home: couldn't save %s", safe(what))
            false
        }
    }

    private companion object {
        /** Short enough that Home still seems to come up at once. */
        const val LONGEST_WAIT_MILLIS = 300L

        /** How often to look for a league that's due. */
        const val SPORTS_TICK_MILLIS = 60_000L

        /** Maximum TMDB `/discover` page rounds per scroll-triggered load-more call. */
        const val MAX_LOAD_MORE_ROUNDS = 3

        /** TMDB caps `/discover` pagination at 500 pages. */
        const val MAX_DISCOVER_PAGES = 500
    }
}
