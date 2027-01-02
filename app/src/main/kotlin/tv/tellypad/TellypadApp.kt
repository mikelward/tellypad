package tv.tellypad

import android.app.Application
import android.content.Context
import android.os.Build
import com.mikelward.androidlog.DebugLog
import com.mikelward.androidlog.android.CollectedReport
import com.mikelward.androidlog.android.DebugFileSink
import com.mikelward.androidlog.android.DebugReport
import com.mikelward.androidlog.android.LogcatSink
import com.mikelward.androidlog.android.ProcessExits
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import tv.tellypad.apps.AppUpdater
import tv.tellypad.apps.GuideState
import tv.tellypad.apps.HomeSignal
import tv.tellypad.apps.InstalledApps
import tv.tellypad.apps.Opener
import tv.tellypad.apps.PlaybackListener
import tv.tellypad.apps.SearchIn
import tv.tellypad.apps.SharedWatching
import tv.tellypad.apps.Tellyport
import tv.tellypad.apps.UpdateMemory
import tv.tellypad.apps.audioDevice
import tv.tellypad.apps.label
import tv.tellypad.apps.quickTvSettings
import tv.tellypad.apps.settingsOnThisTv
import tv.tellypad.apps.watchable
import tv.tellypad.core.AudioDevice
import tv.tellypad.core.AvailableUpdate
import tv.tellypad.core.BugReport
import tv.tellypad.core.ChannelArrangement
import tv.tellypad.core.Guide
import tv.tellypad.core.Home
import tv.tellypad.core.ListedGuide
import tv.tellypad.core.OrderedChannels
import tv.tellypad.core.Services
import tv.tellypad.core.QuickTvSetting
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvApp
import tv.tellypad.ui.isTv
import tv.tellypad.core.Watchable
import tv.tellypad.data.AddedGuide
import tv.tellypad.data.ArtLoader
import tv.tellypad.data.ListingsSource
import tv.tellypad.data.TitleSource
import tv.tellypad.data.TmdbSource
import tv.tellypad.data.createSavedState
import tv.tellypad.ui.AppArtLoader

open class TellypadApp : Application() {
    /** Where Home asks the TV what's allowed. Tests hold it back. */
    internal var io: CoroutineDispatcher = Dispatchers.IO

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The persisted debug log; null if it couldn't be set up. */
    var diagnosticSink: DebugFileSink? = null
        internal set

    val tellyport by lazy { Tellyport(this) }
    private val homeSignal by lazy {
        HomeSignal(
            appScope,
            isScreenOn = { getSystemService(android.os.PowerManager::class.java)?.isInteractive != false },
            say = tellyport::sayHome,
        )
    }
    val opener by lazy { Opener(this, tellyport, onOpening = homeSignal::opening) }
    open val updater by lazy { AppUpdater(this, memory = updateMemory) }
    protected val updateMemory by lazy { UpdateMemory(home.state.map { it.updates }, home::saveUpdates) }

    /** The new version to point out on Home and in settings; null when there's none, or the user turned checking off. */
    val newVersion: StateFlow<AvailableUpdate?> by lazy {
        combine(updater.newVersion, home.state.map { it.checksForUpdates }) { found, checks -> found.takeIf { checks } }
            .stateIn(appScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    /** Looks for a new version if it's time to and the user hasn't turned that off. */
    fun checkForUpdate() {
        appScope.launch { if (home.state.first().checksForUpdates) updater.checkInBackground() }
    }

    open val appArt by lazy { AppArtLoader(this) }
    open val art by lazy { ArtLoader(this) }
    open val shimmerEnabled: Boolean = true
    open val sharedWatching by lazy { SharedWatching(this) }
    open val sharedPrograms by lazy { tv.tellypad.apps.SharedPrograms(this) }
    open val liveTvGuide by lazy { tv.tellypad.apps.LiveTvGuide(this) }
    private val _catalog = kotlinx.coroutines.flow.MutableStateFlow<List<tv.tellypad.core.SharedProgram>>(emptyList())
    private val _liveChannels = kotlinx.coroutines.flow.MutableStateFlow<List<tv.tellypad.core.LiveChannel>>(emptyList())

    /** Films and shows apps already share on this TV's home screen rows; never leaves the TV. */
    open val catalog: StateFlow<List<tv.tellypad.core.SharedProgram>> get() = _catalog

    /** Live TV channels and currently-airing programs from this TV's guide; never leaves the TV. */
    open val liveChannels: StateFlow<List<tv.tellypad.core.LiveChannel>> get() = _liveChannels

    open val sports: tv.tellypad.data.SportsSource by lazy {
        val espn = tv.tellypad.data.EspnSportsSource()
        if (BuildConfig.SERVER.isEmpty()) espn else tv.tellypad.data.ServerSportsSource(BuildConfig.SERVER, others = espn)
    }

    /** Call off the main thread. */
    suspend fun refreshSharedCatalog() {
        _catalog.value = sharedPrograms.load()
        val now = System.currentTimeMillis()
        _liveChannels.value = liveTvGuide.load() + addedLocalGuide.live(now) + addedGuides.flatMap { it.live(now) }
    }

    fun refreshCatalog() {
        appScope.launch(io) { refreshSharedCatalog() }
    }

    /** Channels from a configured home server or tuner (Plex, Jellyfin, Emby, HDHomeRun, Tvheadend). */
    val addedLocalGuide: tv.tellypad.data.AddedLocalGuide by lazy {
        tv.tellypad.data.AddedLocalGuide(localGuideSource(), home.state.map { it.localTuner }, appScope)
    }

    protected open fun localGuideSource() = tv.tellypad.data.LocalGuideSource(this)

    /** Every guide the user can add, each with no channels unless they did. */
    val addedGuides: List<AddedGuide> by lazy {
        ListedGuide.all.map { guide -> AddedGuide(guide, listingsSource(guide), home.state.map { it.listings(guide) }, appScope) }
    }

    protected open fun listingsSource(guide: ListedGuide) = ListingsSource(this, guide, ListingsSource.nameFor(guide))

    private val _guide = kotlinx.coroutines.flow.MutableStateFlow<GuideState>(GuideState.Loading)
    private val _readingGuide = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** The TV guide as it was last read; never leaves the TV. */
    val guide: StateFlow<GuideState> get() = _guide
    private var readingGuide: kotlinx.coroutines.Job? = null

    /** Reads the guide again, showing what was read before until that's done. Call on the main thread. */
    fun refreshGuide() {
        addedLocalGuide.refresh(io)
        addedGuides.forEach { it.refresh(io) }
        if (readingGuide?.isActive == true) return
        readingGuide = appScope.launch(io) {
            if (!liveTvGuide.isAllowed()) {
                _guide.value = GuideState.NotAllowed
                return@launch
            }
            _readingGuide.value = true
            try {
                val earlier = (_guide.value as? GuideState.Channels)?.let { Guide.stillKnown(it.channels, System.currentTimeMillis()) }
                earlier?.let { _guide.value = GuideState.Channels(it) }
                val read = liveTvGuide.loadGuide(home.state.first().channelChoices, earlier.orEmpty()) { _guide.value = it }
                // Yesterday's answer is better than none, and what failed is in the log.
                if (read != GuideState.Unreadable || _guide.value !is GuideState.Channels) _guide.value = read
            } finally {
                _readingGuide.value = false
            }
        }
    }

    open val reminders: tv.tellypad.apps.ProgramReminders by lazy { tv.tellypad.apps.ProgramReminders(this, home, appScope) }

    /** When what the user is to be reminded of starts, by channel. */
    val remindersByChannel: StateFlow<Map<String, Set<Long>>> by lazy {
        home.state.map { it.reminders }.distinctUntilChanged().map(tv.tellypad.core.Reminders::byChannel)
            .flowOn(Dispatchers.Default)
            .stateIn(appScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    }

    /** Which channels Live TV shows, and when it came up, which is what's on is told by. */
    internal val guideFilter = kotlinx.coroutines.flow.MutableStateFlow(tv.tellypad.core.GuideFilter.ALL to 0L)

    /** The guide in the user's order, arranged off the main thread. Null until that order is known, so nothing moves once shown. */
    internal val lineup: StateFlow<Lineup?> by lazy {
        val isReadingAny = combine(listOf(_readingGuide, addedLocalGuide.isReading) + addedGuides.map { it.isReading }) { flags ->
            flags.any { it }
        }
        combine(
            _guide,
            combine(listOf(addedLocalGuide.channels.filterNotNull()) + addedGuides.map { it.channels.filterNotNull() }) { it.toList().flatten() },
            home.state.map { it.channelChoices }.distinctUntilChanged().map(::ChannelArrangement),
            isReadingAny,
            guideFilter,
        ) { own, added, arrangement, readingAny, (filter, cameUpAt) ->
            val guide = own.with(added)
            val arranged = (guide as? GuideState.Channels)?.let { Guide.arrange(it.channels, arrangement.choices) }.orEmpty()
            Lineup(
                guide,
                arrangement,
                OrderedChannels(Guide.filter(arranged, arrangement, filter, cameUpAt)),
                isLoading = guide == GuideState.Loading || readingAny,
                filter = filter,
                hasHidden = arranged.size < (guide as? GuideState.Channels)?.channels.orEmpty().size,
            )
        }.stateIn(appScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    /** What to say each channel is from, by app: its region, or the app's name. */
    val channelSources: StateFlow<Map<String, String>> by lazy {
        val localNames = tv.tellypad.core.LocalTunerKind.entries.flatMap { kind -> kind.packages.map { it to kind.label } }.toMap()
        combine(home.home, tellyport.regions) { home, regions ->
            localNames + Services.names + home?.apps?.all.orEmpty().associate { it.packageName to it.label } +
                regions.mapValues { (_, list) -> list.map(Tellyport.Region::name).distinct().joinToString(" · ") }
        }.stateIn(appScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    }

    /** Whose picture stands in for a channel's logo, by the app the channel is from. Only apps on this TV have one. */
    val channelApps: StateFlow<Map<String, String>> by lazy {
        home.home.filterNotNull().map { it.apps.all.mapTo(HashSet()) { app -> app.packageName } }.distinctUntilChanged()
            .map { installed ->
                val localInstalled = buildMap {
                    for (kind in tv.tellypad.core.LocalTunerKind.entries) {
                        val actual = kind.packages.firstOrNull { it in installed } ?: continue
                        kind.packages.forEach { put(it, actual) }
                    }
                }
                localInstalled + Services.installedFor(installed)
            }.flowOn(Dispatchers.Default)
            .stateIn(appScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    }

    private val installedApps by lazy { InstalledApps(this, onPackageChanged = appArt::clear) }
    private val installedAppsFlow: Flow<List<TvApp>> by lazy {
        installedApps.apps.shareIn(appScope, SharingStarted.Lazily, replay = 1)
    }
    open val home: HomeModel by lazy {
        HomeModel(
            createSavedState(this, appScope),
            installedAppsFlow,
            appScope,
            sharedWatching = { withContext(Dispatchers.IO) { sharedWatching.load() } },
            mayRememberPlaying = { PlaybackListener.isAllowed(this) },
            builtIn = listOf(TvApp(Home.LIVE_TV, getString(R.string.live_tv))),
            vpnMappedPackages = tellyport.regions.map { it.keys }.distinctUntilChanged(),
        )
    }

    /** The settings pages and searching apps this TV has, worked out again when its apps change. */
    val searchable: StateFlow<Searchable> by lazy {
        home.home.filterNotNull().map { it.apps.all }.distinctUntilChanged().map { apps ->
            Searchable(settingsOnThisTv(this).associateWith { getString(it.label) }, SearchIn(this).targets(apps))
        }.flowOn(Dispatchers.IO).stateIn(appScope, SharingStarted.WhileSubscribed(5_000), Searchable())
    }

    /** Direct TV settings shortcuts available in Home's compact Settings menu, resolved off the main thread. */
    val quickTvSettings: StateFlow<List<QuickTvSetting>> by lazy {
        home.home.filterNotNull().map { it.apps.all.mapTo(HashSet()) { a -> a.packageName } }.distinctUntilChanged().map {
            quickTvSettings(this)
        }.flowOn(io).stateIn(appScope, SharingStarted.Lazily, emptyList())
    }

    /** Pre-formatted Tellyport region labels for Search, computed off the main thread. */
    internal val searchRegionLabels: StateFlow<SearchRegionLabels> by lazy {
        combine(
            tellyport.regions,
            home.state.map { it.regionBadgeStyle }.distinctUntilChanged(),
            ::buildSearchRegionLabels,
        ).flowOn(Dispatchers.Default).stateIn(appScope, SharingStarted.WhileSubscribed(5_000), SearchRegionLabels())
    }

    /** Null while searching films and shows is off, or has no key. */
    open val titles: StateFlow<TitleSource?> by lazy {
        home.state.map { it.usableKey.takeIf { _ -> it.canSearchTitles } }.distinctUntilChanged()
            .map { key -> key?.let { TmdbSource(it) } }
            .stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /** Null while opt-in TMDB recommendations are off, or no TMDB key is configured. */
    open val recommendationTitles: StateFlow<TitleSource?> by lazy {
        home.state.map { it.usableKey.takeIf { _ -> it.tmdbRecommendations } }.distinctUntilChanged()
            .map { key -> key?.let { TmdbSource(it) } }
            .stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /** Looks up direct streaming deep-links lazily from Wikidata when opening a TMDB title. */
    open val directLinks: tv.tellypad.data.DirectLinkSource by lazy { tv.tellypad.data.WikidataSource(io) }

    /** Keyless TVmaze fallback for missing followed-series episode air dates (by IMDb ID only). */
    open val episodeFallback: tv.tellypad.data.EpisodeFallbackSource by lazy { tv.tellypad.data.TvMazeSource(io) }

    /** Looks up IMDb, Rotten Tomatoes, and Metacritic ratings lazily when an OMDb key is configured. */
    open val ratings: StateFlow<tv.tellypad.data.RatingsSource?> by lazy {
        home.state.map { it.omdbKey?.takeIf { k -> k.isNotBlank() } }.distinctUntilChanged()
            .map { key -> key?.let { tv.tellypad.data.OmdbSource(it) } }
            .stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /** Null while no YouTube Data API v3 key is configured. */
    open val youtube: StateFlow<tv.tellypad.data.YouTubeSource?> by lazy {
        home.state.map { it.youtubeKey?.takeIf { k -> k.isNotBlank() } }.distinctUntilChanged()
            .map { key -> key?.let { tv.tellypad.data.HttpYouTubeSource(it) } }
            .stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /** Public YouTube channel RSS feed reader (0 API quota, no key required). */
    open val youtubeFeeds: tv.tellypad.data.YouTubeFeedSource by lazy {
        tv.tellypad.data.HttpYouTubeFeedSource(io)
    }

    /** Optional per-profile Google OAuth client for `youtube.readonly` subscription import. */
    open val youtubeAuth: tv.tellypad.data.YouTubeAuthClient by lazy {
        tv.tellypad.data.PlayServicesYouTubeAuthClient()
    }

    /** YouTube Data API v3 `subscriptions.list` client for importing subscribed channels. */
    open val youtubeSubscriptions: tv.tellypad.data.YouTubeSubscriptionsSource by lazy {
        tv.tellypad.data.HttpYouTubeSubscriptionsSource(io)
    }

    private val streamingLinksLock = Any()
    private var cachedStreamingLinksKey: String? = null
    private var cachedStreamingLinks: tv.tellypad.data.StreamingLinksSource? = null

    /**
     * Returns the Streaming Availability client for the currently saved key, reading saved state
     * directly so the first lookup after startup doesn't miss a saved key.
     */
    open suspend fun streamingLinksSource(): tv.tellypad.data.StreamingLinksSource? {
        val key = home.state.first().streamingAvailabilityKey?.trim()?.takeIf { it.isNotEmpty() }
        return synchronized(streamingLinksLock) {
            if (key == null) {
                cachedStreamingLinksKey = null
                cachedStreamingLinks = null
                null
            } else if (cachedStreamingLinksKey == key) {
                cachedStreamingLinks
            } else {
                tv.tellypad.data.StreamingAvailabilitySource(key, io, cacheDir = cacheDir).also {
                    cachedStreamingLinksKey = key
                    cachedStreamingLinks = it
                }
            }
        }
    }

    /**
     * Emits the current [tv.tellypad.data.StreamingLinksSource] whenever the saved Streaming
     * Availability key changes, so screens like Browse catalog reload immediately after Settings.
     */
    open val streamingLinksFlow: Flow<tv.tellypad.data.StreamingLinksSource?> by lazy {
        home.state
            .map { it.streamingAvailabilityKey?.trim()?.takeIf { k -> k.isNotEmpty() } }
            .distinctUntilChanged()
            .map { streamingLinksSource() }
    }

    /** Checks a newly saved API key against its service without sending any user query. */
    open suspend fun verifyApiKey(kind: tv.tellypad.data.ApiKeyKind, key: String): tv.tellypad.data.KeyCheckResult =
        when (kind) {
            tv.tellypad.data.ApiKeyKind.TMDB -> TmdbSource(key, io).verify()
            tv.tellypad.data.ApiKeyKind.OMDB -> tv.tellypad.data.OmdbSource(key, io).verify()
            tv.tellypad.data.ApiKeyKind.YOUTUBE -> tv.tellypad.data.HttpYouTubeSource(key, io).verify()
            tv.tellypad.data.ApiKeyKind.STREAMING_AVAILABILITY -> tv.tellypad.data.StreamingAvailabilitySource(key, io).verify()
        }

    private val keyRefreshJobs = java.util.concurrent.ConcurrentHashMap<tv.tellypad.data.ApiKeyKind, kotlinx.coroutines.Job>()

    /** Starts any background Home refreshes enabled by a newly added or changed API key. */
    open fun refreshForKey(kind: tv.tellypad.data.ApiKeyKind, key: String) {
        val cleaned = key.trim()
        if (cleaned.isEmpty()) return
        keyRefreshJobs.remove(kind)?.cancel()
        val job = when (kind) {
            tv.tellypad.data.ApiKeyKind.TMDB -> appScope.launch(io) {
                val saved = home.state.first { it.tmdbKey?.trim() == cleaned }
                val currentWatchable = watchable.first()
                val source = TmdbSource(cleaned, io)
                home.refreshFollowing(
                    source,
                    currentWatchable,
                    forceAll = true,
                    episodeFallback = episodeFallback,
                    dispatcher = io,
                )
                if (saved.tmdbRecommendations) {
                    home.refreshTmdbRecommendations(source, currentWatchable, force = true, dispatcher = io)
                }
            }
            tv.tellypad.data.ApiKeyKind.YOUTUBE -> appScope.launch(io) {
                home.state.first { it.youtubeKey?.trim() == cleaned }
                val yt = tv.tellypad.data.HttpYouTubeSource(cleaned, io)
                home.refreshYouTubeThumbnails(yt, force = true, dispatcher = io, hasArt = art::hasArt)
            }
            tv.tellypad.data.ApiKeyKind.OMDB,
            tv.tellypad.data.ApiKeyKind.STREAMING_AVAILABILITY,
            -> null
        }
        if (job != null) keyRefreshJobs[kind] = job
    }

    /** Null while no personal media server (Plex, Jellyfin, or Emby) is configured. */
    open val library: StateFlow<tv.tellypad.data.LibrarySource?> by lazy {
        home.state.map { it.mediaServer?.takeIf { s -> s.isReady } }.distinctUntilChanged()
            .map { config -> config?.let { tv.tellypad.data.HttpLibrarySource(it) } }
            .stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /** What's chosen under Your services. */
    private data class ServiceChoices(val notMine: Set<String>, val channels: Set<String>, val plans: Set<String>, val order: List<String>)

    val watchable: Flow<Watchable> by lazy {
        combine(
            home.home.filterNotNull().map { it.apps.all },
            home.state.map { ServiceChoices(it.notMyServices, it.myChannels, it.myPlans, it.serviceOrder) }.distinctUntilChanged(),
            tellyport.regions,
            tellyport.activeRegion,
        ) { apps, choices, regions, active ->
            watchable(
                apps,
                choices.notMine,
                appRegions = regions.mapValues { (_, list) ->
                    list.map { tv.tellypad.core.AppRegion(it.country, it.name, it.profileId, it.icon) }
                },
                activeCountry = active?.country,
                activeProfileId = active?.profileId,
                myChannels = choices.channels,
                plans = choices.plans,
                serviceOrder = choices.order,
            )
        }.distinctUntilChanged()
    }

    /** What sound is coming out of, or null for the TV's own speakers. */
    open val audio: StateFlow<AudioDevice?> by lazy {
        audioDevice(this).stateIn(appScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    /** Paired Bluetooth audio devices and direct A2DP connect/disconnect (no Shizuku needed). */
    open val bluetoothAudio: tv.tellypad.apps.BluetoothAudioController by lazy {
        tv.tellypad.apps.AndroidBluetoothAudioController(this, io = io)
    }

    /** Native Android TV Audio output dialog intent (`TvMediaOutputDialogActivity`), or null when unavailable. */
    open fun tvMediaOutputIntent(): android.content.Intent? =
        tv.tellypad.apps.tvMediaOutputDialogIntent(this)

    /** Optional Google/Firebase settings sync; dormant in builds without `app/google-services.json`. */
    open val sync: tv.tellypad.data.SettingsSyncClient by lazy {
        tv.tellypad.data.FirebaseSettingsSync(this, home, appScope, io = io)
    }

    override fun onCreate() {
        super.onCreate()
        installDiagnosticLog()
        TellypadLog.pinnedEvent("app: started, version %s", safe(BuildConfig.VERSION_NAME))
        logProcessExits()
        registerActivityLifecycleCallbacks(homeSignal)
        (sync as? tv.tellypad.data.FirebaseSettingsSync)?.start()
        appScope.launch(io) { importPendingSettings() }
        rescheduleReminders()
    }

    /**
     * Merges a staged settings bundle written by `scripts/setup-tv.sh --config` into `SavedState`
     * via `HomeModel.importSettingsNow` and deletes the staging file only once persisted (or invalid),
     * so transient read/write failures can retry on the next launch.
     */
    internal suspend fun importPendingSettings(): Boolean {
        val candidates = listOfNotNull(
            getExternalFilesDir(null)?.let { java.io.File(it, PENDING_SETTINGS_FILE) },
            java.io.File(filesDir, PENDING_SETTINGS_FILE),
        )
        val pending = candidates.firstOrNull { it.isFile } ?: return false
        val raw = try {
            pending.readText()
        } catch (e: java.io.IOException) {
            TellypadLog.failure(e, "settings: couldn't read staged settings")
            return false
        }
        val bundle = tv.tellypad.core.SettingsBundle.decode(raw)
        if (bundle == null) {
            TellypadLog.warning("settings: ignored invalid staged settings file")
            if (!pending.delete() && pending.exists()) {
                TellypadLog.warning("settings: couldn't delete invalid staged settings file")
            }
            return false
        }
        if (!home.importSettingsNow(bundle)) {
            return false
        }
        if (!pending.delete() && pending.exists()) {
            TellypadLog.warning("settings: couldn't delete staged settings file")
        }
        TellypadLog.event("settings: applied staged settings")
        return true
    }

    /**
     * Logcat plus the persisted file, before anything else runs, so a crash anywhere after
     * onCreate is captured. A failure to set up the file is logged, which still reaches logcat,
     * and the app carries on without it.
     */
    protected open fun installDiagnosticLog() {
        try {
            diagnosticSink = installDiagnosticSinks(TellypadLog, this)
        } catch (e: Exception) {
            TellypadLog.failure(e, "app: saving the debug log failed")
        }
    }

    /** Android forgets alarms when the app is stopped. */
    protected open fun rescheduleReminders() {
        appScope.launch(io) { reminders.reschedule() }
    }

    /** Why the previous processes ended (ANR, crash, update), off the main thread. */
    protected open fun logProcessExits() {
        Thread {
            try {
                ProcessExits.logRecent(this, TellypadLog)
            } catch (e: Exception) {
                TellypadLog.failure(e, "app: process exit collection failed")
            }
        }.start()
    }

    /**
     * This run's log and earlier ones', with what's on, to send to whoever can fix a problem.
     * Blocks on the saved log, so call it off the main thread.
     */
    fun collectBugReport(features: List<Pair<String, Boolean>>, appCount: Int): CollectedReport {
        val device = BugReport.Device(BuildConfig.VERSION_NAME, "${Build.MANUFACTURER} ${Build.MODEL}", Build.VERSION.SDK_INT, isTv)
        val raw = DebugReport.collect(TellypadLog, diagnosticSink) {
            val rest = BugReport.section(device, features, appCount, emptyList())
            val budget = maxOf(DebugReport.APP_SECTION_CHARS - rest.length, 0)
            BugReport.section(device, features, appCount, DebugReport.logLines(TellypadLog, budget))
        }
        val sanitized = BugReport.withoutExceptionMessages(raw.text)
        return DebugReport.collect(TellypadLog, null) { sanitized }
    }

    /** Plain text of [collectBugReport] for the TV's local QR download page. */
    fun bugReport(features: List<Pair<String, Boolean>>, appCount: Int): String =
        collectBugReport(features, appCount).text

    /** Only tests end an app this way: wait for its work to stop, so none runs into the next one. */
    override fun onTerminate() {
        super.onTerminate()
        runBlocking { appScope.coroutineContext.job.cancelAndJoin() }
    }

    companion object {
        const val TAG = "Tellypad"
        const val PENDING_SETTINGS_FILE = "pending-settings.json"
    }
}

/** What Live TV shows: the [guide] as it was read, and its [channels] for [filter] by the user's [arrangement]. */
internal class Lineup(
    val guide: GuideState,
    val arrangement: ChannelArrangement,
    val channels: OrderedChannels,
    val isLoading: Boolean = false,
    val filter: tv.tellypad.core.GuideFilter = tv.tellypad.core.GuideFilter.ALL,
    val hasHidden: Boolean = false,
)

/** Registers logcat and the persisted file on [log]; the file's rotation runs before this run's writes. */
internal fun installDiagnosticSinks(log: DebugLog, context: Context, installCrashHandler: Boolean = true): DebugFileSink {
    log.addSink(LogcatSink(TellypadApp.TAG), DebugLog.Destination.DEVICE)
    val fileSink = DebugFileSink(log, context)
    fileSink.start(installCrashHandler)
    log.addSink(fileSink, DebugLog.Destination.OFF_DEVICE)
    return fileSink
}
