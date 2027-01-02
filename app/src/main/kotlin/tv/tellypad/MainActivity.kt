package tv.tellypad

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.mikelward.androidlog.safe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tv.tellypad.apps.ButtonService
import tv.tellypad.apps.label
import tv.tellypad.core.FollowedSeries
import tv.tellypad.core.FollowedUpdate
import tv.tellypad.core.PairedBluetoothAudio
import tv.tellypad.core.Setup
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem
import tv.tellypad.core.WikidataLinks
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.AudioOverlayState
import tv.tellypad.ui.HomeActions
import tv.tellypad.ui.HomeScreen
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.TellypadTheme
import java.io.IOException
import java.util.Date

class MainActivity : ComponentActivity(), HomeActions {
    private val app get() = application as TellypadApp
    private var homePresses by mutableIntStateOf(0)

    /** What the TV allows, as it stood when Home came up; null until it's known. */
    private data class Allowed(val buttons: Boolean, val watching: Boolean, val buttonsLost: Boolean)

    private var allowed by mutableStateOf<Allowed?>(null)

    /** Android didn't start the accessibility service, given time to. */
    private var buttonsLost = false
    private var waitingForButtons: Job? = null
    private var refreshFollowingJob: Job? = null
    private var resolveGamesJob: Job? = null
    private var sportsJob: Job? = null
    private var audioLoadJob: Job? = null
    private var audioChangesJob: Job? = null
    private var currentVisitId by mutableStateOf(0L)
    private var visitGames by mutableStateOf<Pair<Long, List<tv.tellypad.core.FollowedGame>>?>(null)
    private var visitLiveChannels by mutableStateOf<Pair<Long, List<tv.tellypad.core.LiveChannel>>?>(null)
    /** Live channels that came after the games were on screen go last, so they don't move a game. */
    private var visitChannelsLast by mutableStateOf(false)
    /** The games with what each is on, or null while Home shows them without the guide. */
    private val gamesWithGuide = MutableStateFlow<List<tv.tellypad.core.FollowedGame>?>(emptyList())
    private var openingGame: Job? = null
    private var visitRecommendations by mutableStateOf<Pair<Long, List<tv.tellypad.core.RecommendedTitle>>?>(null)
    private var visitWatchedRecommendationKeys by mutableStateOf<Pair<Long, Set<String>>?>(null)
    private var visitRecommendationsWithoutWatched: Pair<Pair<Long, List<tv.tellypad.core.RecommendedTitle>>, Pair<Long, List<tv.tellypad.core.RecommendedTitle>>>? = null
    private var deferredScrolledRecommendationKeys: Set<String> = emptySet()
    private var pendingFlushedRecommendationKeys: Set<String> = emptySet()
    private var flushRecommendationsJob: Job? = null
    private val loadMoreRecommendationJobs = mutableMapOf<tv.tellypad.core.HomeSection, Job>()
    private var audioOverlay by mutableStateOf(AudioOverlayState())
    private var cycleTargetProfileId by mutableStateOf<String?>(null)
    private var cycleDwellJob: Job? = null
    private var cycleLoadJob: Job? = null
    /** Presses of the Switch profile button since [cycleLoadJob] started, which it then counts. */
    private var cyclePressesWaiting = 0
    /** These are as Home last drew them, so a press of the Switch profile button needn't wait for what's saved. */
    internal var cachedProfiles: List<tv.tellypad.core.UserProfile> = emptyList()
        private set
    internal var cachedActiveProfileId: String? = null
        private set
    internal var cycleDwellMillis: Long = tv.tellypad.core.Profiles.CYCLE_DWELL_MILLIS
    private var tvMediaOutputUnavailable = false
    private var tvMediaOutputLaunchedAt = 0L

    internal var elapsedRealtime: () -> Long = SystemClock::elapsedRealtime

    /** What's saved, which takes a moment to read when Tellypad has only just started. */
    internal var readSaved: suspend () -> tv.tellypad.data.SavedState = { app.home.state.first() }

    private val openTvMediaOutput = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val elapsed = elapsedRealtime() - tvMediaOutputLaunchedAt
        if (elapsed < TV_MEDIA_OUTPUT_MIN_OPEN_MS) {
            TellypadLog.event("audio: TV media output dialog exited immediately (%sms), falling back", safe(elapsed))
            tvMediaOutputUnavailable = true
            showAudioOverlay()
        }
    }

    private val askForBluetooth = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val fallback = !allowed && !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)
        TellypadLog.event(
            "audio: BLUETOOTH_CONNECT %s (fallbackAppInfo=%s)",
            safe(if (allowed) "granted" else "denied"),
            safe(fallback),
        )
        if (allowed) {
            if (audioOverlay.visible) {
                refreshAudioOverlay(showLoading = true)
                observeAudioChanges()
            }
        } else if (fallback) {
            opening(getString(R.string.app_info)) { app.opener.openAppInfo(packageName) }
            say(getString(R.string.app_info_bluetooth))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleCycleProfileIntent(intent)
        setContent {
            val state by app.home.state.collectAsStateWithLifecycle(null)
            TellypadTheme(profileColorSlot = state?.activeProfile?.colorSlot) {
                CompositionLocalProvider(LocalAppArt provides app.appArt, LocalArt provides app.art) {
                    val home by app.home.home.collectAsStateWithLifecycle()
                    val audio by app.audio.collectAsStateWithLifecycle()
                    val regions by app.tellyport.regions.collectAsStateWithLifecycle()
                    val activeRegion by app.tellyport.activeRegion.collectAsStateWithLifecycle()
                    val profiles by app.tellyport.profiles.collectAsStateWithLifecycle()
                    val tellyportInstalled by app.tellyport.isInstalled.collectAsStateWithLifecycle()
                    val buttonsConnected by ButtonService.connected.collectAsStateWithLifecycle()
                    val newVersion by app.newVersion.collectAsStateWithLifecycle()
                    val quickTvSettings by app.quickTvSettings.collectAsStateWithLifecycle()
                    val sharedCatalog by app.catalog.collectAsStateWithLifecycle()
                    val sharedCatalogPackages = androidx.compose.runtime.remember(sharedCatalog) {
                        sharedCatalog.filterNot { it.isClip }.mapTo(HashSet()) { it.packageName }
                    }
                    // Keep the previous visit visible on warm returns while the new visit refreshes in the background.
                    val readyGames = visitGames?.second
                    val readyRecommendations = visitRecommendations?.second
                    val followedSports = state?.followedSports.orEmpty()
                    val followingGames = androidx.compose.runtime.remember(readyGames, followedSports) {
                        tv.tellypad.core.Sports.retainFollowed(readyGames.orEmpty(), followedSports)
                    }
                    val setupPrompt = state?.let { saved ->
                        allowed?.let {
                            Setup.banner(
                                homeButton = saved.homeButton,
                                micButton = saved.micButton,
                                buttonsAllowed = it.buttons,
                                buttonsLost = it.buttonsLost && !buttonsConnected,
                                sharesWatching = it.watching,
                                setupBannerDismissed = saved.setupBannerDismissed,
                                buttonShortcuts = saved.buttonShortcuts.isNotEmpty(),
                            )
                        }
                    }
                    // The apps wait until it's known whether there's a banner, which would move them.
                    HomeScreen(
                        home.takeIf { state != null && allowed != null && readyGames != null && readyRecommendations != null },
                        audio,
                        currentTime(),
                        this,
                        homePresses,
                        regions,
                        activeRegion,
                        setupPrompt,
                        profiles,
                        updateAvailable = newVersion != null,
                        sharedCatalogPackages = sharedCatalogPackages,
                        followingGames = followingGames,
                        liveChannels = visitLiveChannels?.second.orEmpty(),
                        channelsLast = visitChannelsLast,
                        recommendations = readyRecommendations.orEmpty().filterNot {
                            tv.tellypad.core.WatchLater.key(it) in home?.laterKeys.orEmpty()
                        },
                        regionBadgeStyle = state?.regionBadgeStyle ?: tv.tellypad.core.RegionBadgeStyle.ICON,
                        gameTitleStyle = state?.gameTitleStyle ?: tv.tellypad.core.GameTitleStyle.AUTO,
                        tvSettings = quickTvSettings,
                        tellyportInstalled = tellyportInstalled,
                        openingRows = state?.openingRows ?: false,
                        hideScrolledMode = state?.effectiveHideScrolledMode ?: tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE,
                        canFollowFromHome = state?.usableKey != null,
                        canFollowYouTubeChannel = !state?.youtubeKey.isNullOrBlank(),
                        audioOverlay = audioOverlay,
                        userProfiles = state?.profiles.orEmpty().also {
                            cachedProfiles = it
                            cachedActiveProfileId = state?.activeProfileId
                        },
                        activeUserProfile = state?.activeProfile,
                        watchedRecommendationKeys = visitWatchedRecommendationKeys?.second.orEmpty(),
                        cyclingProfileId = cycleTargetProfileId,
                        onCommitProfileCycle = ::commitProfileCycleNow,
                        onCancelProfileCycle = ::cancelProfileCycle,
                    )
                }
            }
        }
    }

    private var profileObserverJob: Job? = null

    override fun onStart() {
        super.onStart()
        startVisit()
        profileObserverJob?.cancel()
        profileObserverJob = lifecycleScope.launch {
            var initialized = false
            var lastProfileId: String? = null
            app.home.state.map { it.activeProfileId }.distinctUntilChanged().collect { id ->
                if (!initialized) {
                    initialized = true
                    lastProfileId = id
                } else if (id != lastProfileId) {
                    lastProfileId = id
                    visitRecommendations = null
                    visitWatchedRecommendationKeys = null
                    visitRecommendationsWithoutWatched = null
                    pendingFlushedRecommendationKeys = emptySet()
                    flushRecommendationsJob?.cancel()
                    visitGames = null
                    followingWatching?.cancel()
                    followingChannel?.cancel()
                    startVisit()
                }
            }
        }
        ButtonService.visitGoogle(false)
        checkSetup()
        app.checkForUpdate()
        if (audioOverlay.visible) {
            if (app.bluetoothAudio.hasPermission()) {
                refreshAudioOverlay(showLoading = audioOverlay.devices.isEmpty())
                observeAudioChanges()
            } else {
                audioOverlay = AudioOverlayState(visible = true, needsPermission = true)
            }
        }
    }

    private fun startVisit() {
        deferredScrolledRecommendationKeys = emptySet()
        pendingFlushedRecommendationKeys = emptySet()
        flushRecommendationsJob?.cancel()
        loadMoreRecommendationJobs.values.forEach { it.cancel() }
        loadMoreRecommendationJobs.clear()
        visitRecommendationsWithoutWatched = null
        val visitId = app.home.shown()
        currentVisitId = visitId
        val guideRefresh = lifecycleScope.launch(Dispatchers.IO) { app.refreshSharedCatalog() }
        val tellyportReady = lifecycleScope.launch { app.tellyport.prepare() }
        val startedAt = SystemClock.elapsedRealtime()
        resolveGamesJob?.cancel()
        resolveGamesJob = lifecycleScope.launch(Dispatchers.Default) {
            val h = app.home.home.filterNotNull().first { it.visitId >= visitId }
            val w = app.watchable.first()
            val saved = app.home.state.first()
            val installed = h.apps.all.mapTo(HashSet()) { it.packageName }
            fun liveHere() = tv.tellypad.core.LiveTv.onThisTv(app.liveChannels.value, installed)
            val recs = recommendedOnHome(h, saved, w, app.catalog.value)
            val watchedRecKeys = tv.tellypad.core.Watching.finishedRecommendationKeys(recs, saved.finished)
            val recsPair = visitId to recs
            val withoutWatched = if (watchedRecKeys.isEmpty()) null else (recsPair to (visitId to recs.filterNot { it.key in watchedRecKeys }))
            visitRecommendations = recsPair
            visitWatchedRecommendationKeys = visitId to watchedRecKeys
            visitRecommendationsWithoutWatched = withoutWatched
            suspend fun games() = tv.tellypad.core.Sports.games(
                h.followedSports,
                h.sportEvents,
                app.watchable.first(),
                liveHere(),
                h.snapshotAtMillis,
                h.sportsCheckedAtMillis,
            )
            var shownWithoutGuide = false
            val resolved = if (h.followedSports.isEmpty() || h.sportEvents.isEmpty()) {
                emptyList()
            } else {
                val whereToWatch = launch {
                    guideRefresh.join()
                    tellyportReady.join()
                }
                // The same games show in the same order without the guide, which only says what each is on. So an
                // empty Home doesn't wait for it.
                if (visitGames == null && withTimeoutOrNull(LONGEST_GUIDE_WAIT_MILLIS) { whereToWatch.join() } == null) {
                    val early = games()
                    shownWithoutGuide = early.isNotEmpty()
                    gamesWithGuide.value = null
                    visitGames = visitId to early
                    TellypadLog.event("home: showing without the guide after %s ms", safe(SystemClock.elapsedRealtime() - startedAt))
                }
                whereToWatch.join()
                games()
            }
            TellypadLog.event("home: visit ready after %s ms", safe(SystemClock.elapsedRealtime() - startedAt))
            val liveGameChannelIds = resolved.filter { it.event.isLive }.mapNotNull { it.liveChannel?.id }.toSet()
            val initialLive = tv.tellypad.core.LiveTv.homeChannels(
                liveHere(),
                saved.channelChoices,
                excludeChannelIds = liveGameChannelIds,
                nowMillis = h.snapshotAtMillis,
            )
            visitChannelsLast = shownWithoutGuide
            visitLiveChannels = visitId to initialLive
            if (initialLive.isEmpty()) {
                launch {
                    guideRefresh.join()
                    val loaded = tv.tellypad.core.LiveTv.homeChannels(
                        liveHere(),
                        saved.channelChoices,
                        excludeChannelIds = liveGameChannelIds,
                        nowMillis = System.currentTimeMillis(),
                    )
                    if (loaded.isNotEmpty() && currentVisitId == visitId) {
                        visitLiveChannels = visitId to loaded
                    }
                }
            }
            gamesWithGuide.value = resolved
            // Which games show is settled for this visit; how far along they are isn't.
            app.home.progress(resolved).collect { visitGames = visitId to it }
        }
        sportsJob?.cancel()
        sportsJob = lifecycleScope.launch { app.home.keepSportsFresh(app.sports) }
        refreshFollowingJob?.cancel()
        refreshFollowingJob = lifecycleScope.launch(Dispatchers.IO) {
            launch {
                val source = app.titles.filterNotNull().first()
                val watchable = app.watchable.firstOrNull() ?: return@launch
                app.home.refreshFollowing(source, watchable, episodeFallback = app.episodeFallback)
            }
            launch {
                val recSource = app.recommendationTitles.filterNotNull().first()
                val watchable = app.watchable.firstOrNull() ?: return@launch
                app.home.refreshTmdbRecommendations(recSource, watchable)
            }
            launch {
                val yt = app.youtube.filterNotNull().first()
                app.home.refreshYouTubeThumbnails(yt, hasArt = app.art::hasArt)
            }
            launch {
                app.home.refreshYouTubeSubscriptionsIfDue(
                    context = app,
                    authClient = app.youtubeAuth,
                    source = app.youtubeSubscriptions,
                    feedSource = app.youtubeFeeds,
                )
            }
            launch {
                app.home.refreshYouTubeChannels(app.youtubeFeeds)
            }
            launch {
                app.home.refreshYouTubePlaylist(app.youtubeFeeds)
            }
        }
    }

    override fun onStop() {
        profileObserverJob?.cancel()
        sportsJob?.cancel()
        resolveGamesJob?.cancel()
        openingGame?.cancel()
        audioLoadJob?.cancel()
        audioChangesJob?.cancel()
        cancelProfileCycle()
        cachedProfiles = emptyList()
        cachedActiveProfileId = null
        super.onStop()
    }

    /**
     * Android can take a moment to start the accessibility service after Tellypad starts, so it isn't
     * called lost until it's had time to. That shows the next time Home comes up, so nothing moves
     * while the user is choosing.
     */
    private fun checkSetup() {
        waitingForButtons?.cancel()
        // Already known, so it's there from the first frame rather than once the rest is read again.
        allowed = allowed?.copy(buttonsLost = buttonsLost)
        waitingForButtons = lifecycleScope.launch {
            val now = withContext(app.io) { ButtonService.isAllowed(app) to (app.sharedWatching.isAllowed() || !app.sharedWatching.isAvailable()) }
            allowed = Allowed(now.first, now.second, buttonsLost)
            buttonsLost = now.first && withTimeoutOrNull(SERVICE_START_MILLIS) { ButtonService.connected.first { it } } == null
            if (buttonsLost) TellypadLog.warning("buttons: allowed, but Android didn't start the service")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (handleCycleProfileIntent(intent)) return
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            cancelProfileCycle()
            homePresses++
        }
    }

    private fun cancelProfileCycle() {
        cycleLoadJob?.cancel()
        cycleLoadJob = null
        cyclePressesWaiting = 0
        cycleDwellJob?.cancel()
        cycleDwellJob = null
        cycleTargetProfileId = null
    }

    private fun commitProfileCycleNow() {
        val targetId = cycleTargetProfileId ?: return
        cancelProfileCycle()
        lifecycleScope.launch { commitProfileCycle(targetId) }
    }

    private suspend fun commitProfileCycle(targetId: String) {
        val latest = app.home.state.first()
        val target = latest.profiles.firstOrNull { it.id == targetId } ?: return
        if (target.id == latest.activeProfileId) return
        followingWatching?.cancel()
        followingChannel?.cancel()
        if (app.home.switchProfileNow(target.id)) {
            say(getString(R.string.switched_to_profile, target.name))
        }
    }

    private fun scheduleProfileCycleStep(profiles: List<tv.tellypad.core.UserProfile>, activeId: String?) {
        val next = tv.tellypad.core.Profiles.stepCycle(profiles, activeId, cycleTargetProfileId)
        if (next == null) {
            cancelProfileCycle()
            openProfiles()
            return
        }
        cycleTargetProfileId = next.id
        cycleDwellJob?.cancel()
        cycleDwellJob = lifecycleScope.launch {
            delay(cycleDwellMillis)
            val targetId = cycleTargetProfileId ?: return@launch
            cycleTargetProfileId = null
            cycleDwellJob = null
            commitProfileCycle(targetId)
        }
    }

    internal fun handleCycleProfileIntent(intent: Intent?): Boolean {
        if (intent?.getBooleanExtra(EXTRA_CYCLE_PROFILE, false) != true) return false
        intent.removeExtra(EXTRA_CYCLE_PROFILE)
        if (cachedProfiles.size >= 2) {
            scheduleProfileCycleStep(cachedProfiles, cachedActiveProfileId)
        } else {
            cyclePressesWaiting++
            if (cycleLoadJob?.isActive == true) return true
            cycleLoadJob = lifecycleScope.launch {
                val saved = readSaved()
                cachedProfiles = saved.profiles
                cachedActiveProfileId = saved.activeProfileId
                // With nothing to switch to, however many presses open Profiles once.
                val steps = if (saved.profiles.size >= 2) cyclePressesWaiting else 1
                cyclePressesWaiting = 0
                repeat(steps) { scheduleProfileCycleStep(saved.profiles, saved.activeProfileId) }
            }
        }
        return true
    }

    override fun open(app: TvApp) = opening(app.label) {
        this.app.opener.openApp(app.packageName).also { if (it) this.app.home.opened(app.packageName) }
    }

    override fun openInRegion(app: TvApp, profileId: String?) = opening(app.label) {
        this.app.opener.openApp(app.packageName, profileId).also { if (it) this.app.home.opened(app.packageName) }
    }

    override fun setRegion(app: TvApp, profileId: String?) {
        lifecycleScope.launch {
            if (!this@MainActivity.app.tellyport.assignProfile(app.packageName, profileId)) {
                say(getString(R.string.could_not_change_profile))
            }
        }
    }

    override fun resume(item: WatchItem) = opening(item.title) {
        app.opener.resume(item).also { if (it) app.home.opened(item.packageName) }
    }

    override fun resumeInRegion(item: WatchItem, profileId: String?) = opening(item.title) {
        app.opener.resume(item, profileId).also { if (it) app.home.opened(item.packageName) }
    }

    override fun openChannel(item: WatchItem) {
        val channel = item.channel?.trim()?.ifEmpty { null } ?: return
        opening(channel) {
            app.opener.searchIn(item.packageName, channel).also { if (it) app.home.opened(item.packageName) }
        }
    }

    override fun hide(item: WatchItem) = app.home.hide(item)

    private var followingWatching: Job? = null

    override fun followWatching(item: WatchItem) {
        if (followingWatching?.isActive == true) return
        followingWatching = lifecycleScope.launch { app.followShow(item.title, item.art, item.packageName)?.let(::say) }
    }

    private var followingChannel: Job? = null

    override fun followYouTubeChannel(item: WatchItem) {
        if (followingChannel?.isActive == true) return
        followingChannel = lifecycleScope.launch {
            val saved = app.home.state.first()
            val originProfileId = saved.activeProfileId
            val key = saved.youtubeKey?.trim()?.takeIf { it.isNotEmpty() } ?: return@launch
            val source = app.youtube.value ?: tv.tellypad.data.HttpYouTubeSource(key)
            val fallbackLabel = item.channel?.trim()?.ifEmpty { null } ?: item.title
            val resolved = try {
                withContext(Dispatchers.IO) {
                    val videoId = tv.tellypad.core.YouTubeVideos.extractVideoId(item.link)
                        ?: tv.tellypad.core.YouTubeVideos.extractVideoId(item.art)
                    videoId?.let { source.videoChannel(it) }
                        ?: item.channel?.trim()?.ifEmpty { null }?.let { source.searchChannel(it) }
                        ?: source.searchVideoChannel(item.title)
                }
            } catch (e: tv.tellypad.data.YouTubeQuotaExceededException) {
                TellypadLog.failure(e, "youtube: channel lookup hit daily quota")
                say(getString(R.string.could_not_open, fallbackLabel))
                return@launch
            } catch (e: tv.tellypad.data.KeyRefusedException) {
                TellypadLog.failure(e, "youtube: channel lookup key refused")
                say(getString(R.string.could_not_open, fallbackLabel))
                return@launch
            } catch (e: IOException) {
                TellypadLog.failure(e, "youtube: couldn't resolve channel to follow")
                say(getString(R.string.could_not_open, fallbackLabel))
                return@launch
            }
            if (resolved == null) {
                say(getString(R.string.no_youtube_channel_found, fallbackLabel))
                return@launch
            }
            val current = app.home.state.first()
            if (current.activeProfileId != originProfileId) return@launch
            if (tv.tellypad.core.YouTubeChannels.isFollowed(current.followedYouTubeChannels, resolved.channelId)) {
                say(getString(R.string.already_following_show, resolved.name))
                return@launch
            }
            val channel = tv.tellypad.core.FollowedYouTubeChannel(
                channelId = resolved.channelId,
                name = resolved.name,
            )
            app.home.followYouTubeChannel(channel, app.youtubeFeeds)
            say(getString(R.string.following_show, resolved.name))
        }
    }

    override fun openYouTubeUpload(update: tv.tellypad.core.FollowedYouTubeUpdate) = opening(update.video.title) {
        app.opener.openYouTubeVideo(update.toYouTubeVideo()).also { opened ->
            if (opened) app.home.rememberOpenedVideo(tv.tellypad.core.OpenedVideo.fromUpload(update))
        }
    }

    override fun openYouTubeChannel(channel: tv.tellypad.core.FollowedYouTubeChannel) = opening(channel.name) {
        app.opener.openYouTubeChannel(channel.channelId)
    }

    override fun unfollowYouTubeChannel(channel: tv.tellypad.core.FollowedYouTubeChannel) {
        app.home.unfollowYouTubeChannel(channel.channelId)
    }

    override fun hideYouTubeVideo(videoId: String) {
        app.home.hideYouTubeVideo(videoId)
    }

    private var openingFollowed: Job? = null

    override fun openFollowed(update: FollowedUpdate) {
        val series = update.series
        val pkg = series.packageName
        if (pkg == null) {
            openSearch()
            return
        }
        if (openingFollowed?.isActive == true) return
        openingFollowed = lifecycleScope.launch {
            val link = withContext(Dispatchers.IO) {
                val country = series.regionCountry ?: tv.tellypad.apps.homeCountry()
                app.streamingLinksSource()?.deepLink(series.tmdbId, pkg, country)
                    ?.takeIf { app.opener.takesLink(pkg, it) }
                    ?: if (WikidataLinks.supportsPackage(pkg)) {
                        val qid = series.wikidataId ?: try {
                            app.titles.value?.details(series.tmdbId)?.wikidataId
                        } catch (e: IOException) {
                            TellypadLog.failure(e, "following: couldn't look up direct link")
                            null
                        }
                        qid?.let { app.directLinks.deepLink(it, pkg, isMovie = false) }
                    } else {
                        null
                    }
            }
            val opened = app.opener.openTitle(pkg, series.name, link, series.profileId)
            if (opened) {
                app.home.opened(pkg)
            } else {
                say(getString(R.string.could_not_open, series.serviceName ?: series.name))
            }
        }
    }

    override fun unfollow(series: FollowedSeries) = app.home.unfollowSeries(series.tmdbId)

    override fun openGame(game: tv.tellypad.core.FollowedGame) {
        openingGame?.cancel()
        if (gamesWithGuide.value != null) return openKnownGame(game)
        // What it's on isn't known yet, so it'd open the wrong app, or none.
        say(getString(R.string.finding_where))
        openingGame = lifecycleScope.launch {
            val known = gamesWithGuide.filterNotNull().first()
            openKnownGame(known.firstOrNull { it.key == game.key } ?: game)
        }
    }

    private fun openKnownGame(game: tv.tellypad.core.FollowedGame) {
        val channel = game.liveChannel
        if (channel != null) {
            opening(channel.name) { app.opener.openLiveChannel(channel) }
            return
        }
        val option = game.watchOption
        if (option != null) {
            opening(option.serviceName) {
                app.opener.openApp(option.packageName, option.profileId).also { if (it) app.home.opened(option.packageName) }
            }
            return
        }
        say(getString(R.string.no_sports_app))
    }

    override fun openLiveTv() = opening(getString(R.string.live_tv)) { app.opener.openApp(tv.tellypad.core.Home.LIVE_TV) }

    override fun openLiveChannel(channel: tv.tellypad.core.LiveChannel) = opening(channel.name) { app.opener.openLiveChannel(channel) }

    override fun unfollowSport(sport: tv.tellypad.core.FollowedSport) = app.home.unfollowSport(sport.key)

    override fun openRecommendation(item: tv.tellypad.core.RecommendedTitle) =
        openRecommendationInRegion(item, item.profileId)

    override fun openRecommendationInRegion(item: tv.tellypad.core.RecommendedTitle, profileId: String?) =
        opening(item.title) {
            app.openRecommended(item, profileId).also { opened ->
                if (opened) app.home.rememberOpenedVideo(tv.tellypad.core.OpenedVideo.fromRecommendation(item))
            }
        }

    override fun followRecommendation(item: tv.tellypad.core.RecommendedTitle) {
        val tmdbId = item.tmdbId ?: return
        if (!tv.tellypad.core.Following.canFollow(tmdbId)) return
        visitRecommendationsWithoutWatched = null
        visitRecommendations = visitRecommendations?.let { (id, list) ->
            id to list.filterNot { it.key == item.key }
        }
        lifecycleScope.launch {
            val current = app.home.state.first()
            if (tv.tellypad.core.Following.isFollowed(current.followedSeries, tmdbId)) {
                say(getString(R.string.already_following_show, item.title))
                return@launch
            }
            val source = app.titles.value ?: current.usableKey?.let { tv.tellypad.data.TmdbSource(it) }
            val watchable = app.watchable.firstOrNull()
            val series = FollowedSeries(
                tmdbId = tmdbId,
                name = item.title,
                art = item.art,
                packageName = item.packageName,
                serviceName = item.serviceName,
                regionName = item.regionName,
                regionCountry = item.regionCountry,
                regionIcon = item.regionIcon,
                profileId = item.profileId,
                wikidataId = item.wikidataId,
            )
            app.home.toggleFollow(series, source, watchable, app.episodeFallback)
            say(getString(R.string.following_show, item.title))
        }
    }

    override fun hideRecommendation(item: tv.tellypad.core.RecommendedTitle) {
        app.home.hideRecommendation(item)
        if (item.key in deferredScrolledRecommendationKeys) {
            deferredScrolledRecommendationKeys = deferredScrolledRecommendationKeys - item.key
        }
        visitRecommendationsWithoutWatched = null
        visitRecommendations = visitRecommendations?.let { (id, list) ->
            id to list.filterNot { it.key == item.key }
        }
    }

    override fun unhideRecommendation(item: tv.tellypad.core.RecommendedTitle) {
        if (item.key in deferredScrolledRecommendationKeys) {
            deferredScrolledRecommendationKeys = deferredScrolledRecommendationKeys - item.key
        }
        app.home.unhideRecommendation(item)
    }

    override fun unhideYouTubeVideo(videoId: String) = app.home.unhideYouTubeVideo(videoId)

    override fun hideVideos(
        videoIds: Collection<String>,
        recommendations: Collection<tv.tellypad.core.RecommendedTitle>,
        deferInView: Boolean,
    ) {
        app.home.hideVideos(videoIds, recommendations, deferInView)
        if (recommendations.isNotEmpty()) {
            val keys = recommendations.mapTo(HashSet()) { it.key }
            if (deferInView) {
                deferredScrolledRecommendationKeys = deferredScrolledRecommendationKeys + keys
            } else {
                deferredScrolledRecommendationKeys = deferredScrolledRecommendationKeys - keys
                visitRecommendationsWithoutWatched = null
                visitWatchedRecommendationKeys = visitWatchedRecommendationKeys?.let { (id, watched) ->
                    id to (watched - keys)
                }
                visitRecommendations = visitRecommendations?.let { (id, list) ->
                    id to list.filterNot { it.key in keys }
                }
            }
        }
    }

    override fun loadMoreRecommendations(section: tv.tellypad.core.HomeSection) {
        val isMovie = when (section) {
            tv.tellypad.core.HomeSection.SHOWS -> false
            tv.tellypad.core.HomeSection.MOVIES -> true
            else -> return
        }
        if (loadMoreRecommendationJobs[section]?.isActive == true) return
        val visitId = currentVisitId
        loadMoreRecommendationJobs[section] = lifecycleScope.launch {
            val recSource = app.recommendationTitles.value ?: return@launch
            val watchable = app.watchable.firstOrNull() ?: return@launch
            val alreadyShown = visitRecommendations?.second.orEmpty().flatMapTo(HashSet()) { item ->
                buildList {
                    add(item.key)
                    add(tv.tellypad.core.Recommendations.hideKey(item))
                    addAll(item.aliasKeys)
                }
            }
            val loaded = app.home.loadMoreTmdbRecommendations(
                isMovie = isMovie,
                source = recSource,
                watchable = watchable,
                alreadyShownIds = alreadyShown,
            )
            if (loaded.isEmpty() || currentVisitId != visitId) return@launch
            val current = visitRecommendations ?: return@launch
            if (current.first != visitId) return@launch
            val excluded = deferredScrolledRecommendationKeys + pendingFlushedRecommendationKeys
            val merged = tv.tellypad.core.Recommendations.appendUnique(
                existing = current.second,
                incoming = loaded,
                excludedKeys = excluded,
            )
            if (merged !== current.second) {
                visitRecommendationsWithoutWatched = null
                visitRecommendations = visitId to merged
            }
        }
    }

    override fun flushScrolledHides(includeWatched: Boolean) {
        app.home.flushScrolledHides(includeWatched)
        val watchedRecs = if (includeWatched) visitWatchedRecommendationKeys?.second.orEmpty() else emptySet()
        val scrolledKeys = deferredScrolledRecommendationKeys
        if (watchedRecs.isEmpty() && scrolledKeys.isEmpty()) return
        deferredScrolledRecommendationKeys = emptySet()
        if (watchedRecs.isNotEmpty()) visitWatchedRecommendationKeys = null
        val prepared = visitRecommendationsWithoutWatched
        visitRecommendationsWithoutWatched = null
        val current = visitRecommendations ?: return
        if (scrolledKeys.isEmpty() && pendingFlushedRecommendationKeys.isEmpty() && prepared != null && prepared.first === current) {
            visitRecommendations = prepared.second
        } else {
            pendingFlushedRecommendationKeys = pendingFlushedRecommendationKeys + scrolledKeys + watchedRecs
            val visitId = current.first
            flushRecommendationsJob?.cancel()
            flushRecommendationsJob = lifecycleScope.launch {
                while (true) {
                    val snapshot = visitRecommendations
                    if (snapshot == null || snapshot.first != visitId) {
                        pendingFlushedRecommendationKeys = emptySet()
                        return@launch
                    }
                    val keysToRemove = pendingFlushedRecommendationKeys
                    val filtered = withContext(Dispatchers.Default) {
                        snapshot.second.filterNot { it.key in keysToRemove }
                    }
                    if (visitRecommendations === snapshot && pendingFlushedRecommendationKeys === keysToRemove) {
                        pendingFlushedRecommendationKeys = emptySet()
                        visitRecommendations = visitId to filtered
                        return@launch
                    }
                }
            }
        }
    }

    override fun watchLater(item: tv.tellypad.core.LaterItem) = app.home.watchLater(item)

    override fun removeFromWatchLater(item: tv.tellypad.core.LaterItem) = app.home.removeFromWatchLater(item.key)

    override fun openLater(item: tv.tellypad.core.LaterItem, profileId: String?) {
        if (item.needsSearch) {
            startActivity(SearchActivity.intent(this, byVoice = false, query = item.title))
        } else {
            opening(item.title) { app.openSaved(item, profileId) }
        }
    }

    override fun openWatchLater(section: tv.tellypad.core.HomeSection) = startActivity(WatchLaterActivity.intent(this, section))

    override fun pickForMe(kind: tv.tellypad.core.PickKind) = startActivity(PickActivity.intent(this, kind))

    override fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    override fun openUpdate() = startActivity(SettingsActivity.updateIntent(this))

    override fun openSetup() = startActivity(SettingsActivity.setupIntent(this))

    override fun openProfiles() = startActivity(SettingsActivity.profilesIntent(this))

    override fun switchUserProfile(profileId: String) {
        followingWatching?.cancel()
        followingChannel?.cancel()
        lifecycleScope.launch { app.home.switchProfileNow(profileId) }
    }

    override fun moveWatchingToProfile(item: WatchItem, profile: tv.tellypad.core.UserProfile) {
        app.home.moveWatchingToProfile(item, profile.id)
        say(getString(R.string.moved_to_profile, profile.name))
    }

    override fun moveLaterToProfile(item: tv.tellypad.core.LaterItem, profile: tv.tellypad.core.UserProfile) {
        app.home.moveLaterToProfile(item, profile.id)
        say(getString(R.string.moved_to_profile, profile.name))
    }

    override fun moveFollowedSeriesToProfile(series: tv.tellypad.core.FollowedSeries, profile: tv.tellypad.core.UserProfile) {
        app.home.moveFollowedSeriesToProfile(series, profile.id)
        say(getString(R.string.moved_to_profile, profile.name))
    }

    override fun moveFollowedYouTubeChannelToProfile(channel: tv.tellypad.core.FollowedYouTubeChannel, profile: tv.tellypad.core.UserProfile) {
        app.home.moveFollowedYouTubeChannelToProfile(channel, profile.id)
        say(getString(R.string.moved_to_profile, profile.name))
    }

    override fun moveRecommendationToProfile(item: tv.tellypad.core.RecommendedTitle, profile: tv.tellypad.core.UserProfile) {
        app.home.moveRecommendationToProfile(item, profile.id)
        visitRecommendations = visitRecommendations?.let { (id, list) ->
            id to list.filterNot { it.key == item.key }
        }
        say(getString(R.string.moved_to_profile, profile.name))
    }

    override fun moveFollowedSportToProfile(sport: tv.tellypad.core.FollowedSport, profile: tv.tellypad.core.UserProfile) {
        app.home.moveFollowedSportToProfile(sport, profile.id)
        say(getString(R.string.moved_to_profile, profile.name))
    }

    override fun openAccessibility() = opening(getString(R.string.setting_accessibility)) { app.opener.open(TvSetting.ACCESSIBILITY) }

    override fun dismissSetup() = app.home.dismissSetupBanner()

    override fun openSearch() = startActivity(SearchActivity.intent(this, byVoice = false))

    override fun openVoiceSearch() = startActivity(SearchActivity.intent(this, byVoice = true))

    /** The mic or search button, on remotes that send it to apps. */
    override fun onSearchRequested(): Boolean {
        startActivity(SearchActivity.intent(this, byVoice = true))
        return true
    }

    override fun openTvSettings() = opening(getString(R.string.tv_settings)) { app.opener.open(TvSetting.TV) }

    override fun openTvSetting(setting: TvSetting) = opening(getString(setting.label)) { app.opener.open(setting) }

    override fun openAudio() {
        lifecycleScope.launch {
            val nativeIntent = if (tvMediaOutputUnavailable) {
                null
            } else {
                withContext(app.io) { app.tvMediaOutputIntent() }
            }
            if (nativeIntent != null) {
                try {
                    tvMediaOutputLaunchedAt = elapsedRealtime()
                    openTvMediaOutput.launch(nativeIntent)
                    TellypadLog.event("audio: opened TV media output dialog")
                    return@launch
                } catch (e: ActivityNotFoundException) {
                    TellypadLog.failure(e, "audio: TV media output dialog missing")
                    tvMediaOutputUnavailable = true
                } catch (e: SecurityException) {
                    TellypadLog.failure(e, "audio: TV media output dialog not permitted")
                    tvMediaOutputUnavailable = true
                }
            }
            showAudioOverlay()
        }
    }

    override fun closeAudio() {
        audioLoadJob?.cancel()
        audioChangesJob?.cancel()
        audioOverlay = audioOverlay.copy(visible = false, loading = false)
    }

    override fun requestBluetoothPermission() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            askForBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            refreshAudioOverlay(showLoading = true)
            observeAudioChanges()
        }
    }

    override fun toggleBluetoothDevice(device: PairedBluetoothAudio) {
        if (device.state == PairedBluetoothAudio.ConnectionState.CONNECTING ||
            device.state == PairedBluetoothAudio.ConnectionState.DISCONNECTING
        ) {
            return
        }
        val connect = device.state != PairedBluetoothAudio.ConnectionState.CONNECTED
        val pendingState = if (connect) {
            PairedBluetoothAudio.ConnectionState.CONNECTING
        } else {
            PairedBluetoothAudio.ConnectionState.DISCONNECTING
        }
        audioOverlay = audioOverlay.copy(
            devices = audioOverlay.devices.map { existing ->
                if (existing.address == device.address) {
                    existing.copy(state = pendingState, batteryPercent = null)
                } else {
                    existing
                }
            },
        )
        lifecycleScope.launch {
            val accepted = app.bluetoothAudio.setConnected(device.address, connect)
            if (!accepted) {
                val message = if (connect) R.string.could_not_connect_device else R.string.could_not_disconnect_device
                say(getString(message, device.name))
            }
            if (audioOverlay.visible) {
                refreshAudioOverlay(showLoading = false)
            }
        }
    }

    private fun showAudioOverlay() {
        if (!app.bluetoothAudio.hasPermission()) {
            audioLoadJob?.cancel()
            audioChangesJob?.cancel()
            audioOverlay = AudioOverlayState(visible = true, needsPermission = true)
            return
        }
        audioOverlay = audioOverlay.copy(
            visible = true,
            needsPermission = false,
            loading = audioOverlay.devices.isEmpty(),
        )
        refreshAudioOverlay(showLoading = audioOverlay.devices.isEmpty())
        observeAudioChanges()
    }

    private fun refreshAudioOverlay(showLoading: Boolean) {
        audioLoadJob?.cancel()
        if (showLoading) {
            audioOverlay = audioOverlay.copy(needsPermission = false, loading = true)
        }
        audioLoadJob = lifecycleScope.launch {
            val devices = app.bluetoothAudio.pairedDevices()
            if (audioOverlay.visible) {
                audioOverlay = audioOverlay.copy(
                    needsPermission = !app.bluetoothAudio.hasPermission(),
                    loading = false,
                    devices = devices,
                )
            }
        }
    }

    private fun observeAudioChanges() {
        audioChangesJob?.cancel()
        audioChangesJob = lifecycleScope.launch {
            app.bluetoothAudio.changes().collect {
                if (audioOverlay.visible && app.bluetoothAudio.hasPermission()) {
                    refreshAudioOverlay(showLoading = false)
                }
            }
        }
    }

    override fun openTellyport() = opening(getString(R.string.tellyport)) { app.opener.openTellyport() }

    override fun openTellyportSettings(app: TvApp) =
        opening(getString(R.string.tellyport)) { this.app.opener.openTellyportSettings(app.packageName) }

    override fun openAppInfo(app: TvApp) = opening(getString(R.string.app_info)) { this.app.opener.openAppInfo(app.packageName) }

    override fun openPlayStore(app: TvApp) = opening(getString(R.string.play_store)) { this.app.opener.openPlayStore(app.packageName) }

    override fun openCatalog(app: TvApp) = startActivity(CatalogActivity.intent(this, app))

    /** Runs [open], and says so if nothing opened. */
    private fun opening(what: String, open: suspend () -> Boolean) {
        openingGame?.cancel()
        lifecycleScope.launch { if (!open()) say(getString(R.string.could_not_open, what)) }
    }

    override fun addToDock(app: TvApp) {
        if (!this.app.home.addToDock(app.packageName)) say(getString(R.string.dock_full))
    }

    override fun removeFromDock(app: TvApp) = this.app.home.removeFromDock(app.packageName)

    override fun moveInDock(app: TvApp, by: Int) = this.app.home.moveInDock(app.packageName, by)

    override fun setAppVisible(app: TvApp, visible: Boolean) = this.app.home.setAppVisible(app, visible)

    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_CYCLE_PROFILE = "tv.tellypad.extra.CYCLE_PROFILE"

        fun cycleProfileIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .putExtra(EXTRA_CYCLE_PROFILE, true)
    }
}

/** The time in the TV's own format, changing on the minute while Home is showing. */
@Composable
private fun currentTime(): String {
    val context = LocalContext.current
    return DateFormat.getTimeFormat(context).format(Date(currentMinute()))
}

/** The time now, changing on the minute while the screen is showing. */
@Composable
internal fun currentMinute(): Long {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val time by produceState(System.currentTimeMillis(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = System.currentTimeMillis()
                delay(MINUTE - System.currentTimeMillis() % MINUTE)
            }
        }
    }
    return time
}

private const val MINUTE = 60_000L

/** Short enough that Home still seems to come up at once. */
private const val LONGEST_GUIDE_WAIT_MILLIS = 300L

/** If `TvMediaOutputDialogActivity` exits faster than this, its firmware flag is likely off. */
internal const val TV_MEDIA_OUTPUT_MIN_OPEN_MS = 350L

/** Long enough for Android to start an accessibility service, even just after the TV turns on. */
internal const val SERVICE_START_MILLIS = 10_000L
