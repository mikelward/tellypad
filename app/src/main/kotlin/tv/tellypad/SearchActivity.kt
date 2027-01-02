package tv.tellypad

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import tv.tellypad.apps.SearchTarget
import tv.tellypad.apps.Voice
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.Title
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem
import tv.tellypad.core.WatchOption
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.Listening
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.SearchActions
import tv.tellypad.ui.SearchScreen
import tv.tellypad.ui.TellypadTheme

/** The search page, for typing, or listening straight away when opened with [byVoice]. */
class SearchActivity : ComponentActivity(), SearchActions, Voice.Listener {
    /** Keeps the search while the screen is redrawn. */
    class Holder : ViewModel() {
        private var model: SearchModel? = null
        fun model(create: (CoroutineScope) -> SearchModel): SearchModel =
            model ?: create(viewModelScope + Dispatchers.Default).also { model = it }
    }

    private val app get() = application as TellypadApp
    private val holder by viewModels<Holder>()
    private val model by lazy { holder.model { SearchModel(app.home.home, app.searchable, app.titles, app.watchable, it, app.library, app.catalog, app.liveChannels, app.youtube) } }
    private val voice by lazy { Voice(this, this) }
    private var listening by mutableStateOf(Listening.NO)

    private val askForMicrophone = registerForActivityResult(RequestPermission()) { allowed ->
        val rationale = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        TellypadLog.event(
            "permissions: %s allowed=%s (rationale=%s)",
            com.mikelward.androidlog.safe(Manifest.permission.RECORD_AUDIO),
            com.mikelward.androidlog.safe(allowed),
            com.mikelward.androidlog.safe(rationale),
        )
        if (allowed) startListening() else onNothingHeard()
    }

    private val listenElsewhere = registerForActivityResult(StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (text.isNullOrEmpty()) onNothingHeard() else onHeard(text)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            intent.getStringExtra(EXTRA_QUERY)?.let(model::edit)
            if (wantsVoice(intent)) listen()
        }
        setContent {
            val savedState by app.home.state.collectAsStateWithLifecycle(null)
            TellypadTheme(
                profileColorSlot = savedState?.activeProfile?.colorSlot,
                lightTheme = savedState?.activeProfile?.lightTheme == true,
            ) {
                CompositionLocalProvider(LocalAppArt provides app.appArt, LocalArt provides app.art) {
                    val query by model.query.collectAsStateWithLifecycle()
                    val results by model.results.collectAsStateWithLifecycle()
                    val searchable by app.searchable.collectAsStateWithLifecycle()
                    val home by app.home.home.collectAsStateWithLifecycle()
                    val library by app.library.collectAsStateWithLifecycle()
                    val catalog by app.catalog.collectAsStateWithLifecycle()
                    val liveChannels by app.liveChannels.collectAsStateWithLifecycle()
                    val youtube by app.youtube.collectAsStateWithLifecycle()
                    androidx.compose.runtime.LaunchedEffect(liveChannels) {
                        val nextBoundary = tv.tellypad.core.LiveTv.nextBoundaryMillis(liveChannels, System.currentTimeMillis())
                            ?: return@LaunchedEffect
                        kotlinx.coroutines.delay((nextBoundary - System.currentTimeMillis()).coerceAtLeast(1_000L))
                        app.refreshCatalog()
                    }
                    val regionLabels by app.searchRegionLabels.collectAsStateWithLifecycle()
                    val ratingsSource by app.ratings.collectAsStateWithLifecycle()
                    val followedIds = androidx.compose.runtime.remember(savedState?.followedSeries) {
                        savedState?.followedSeries.orEmpty().mapTo(HashSet()) { it.tmdbId }
                    }
                    val laterKeys = androidx.compose.runtime.remember(savedState?.watchLater) {
                        savedState?.watchLater.orEmpty().filterNot { it.done }.mapTo(HashSet()) { it.key }
                    }
                    val names = home?.apps?.run { dock + others + hidden }.orEmpty().associate { it.packageName to it.label }
                    SearchScreen(
                        query,
                        results,
                        listening,
                        home?.searchesTitles == true || library != null || catalog.isNotEmpty() || liveChannels.isNotEmpty() || youtube != null,
                        searchable.settings,
                        names,
                        this,
                        regionLabels.regionNames,
                        ratingsSource,
                        followedIds,
                        regionBadges = regionLabels.regionBadges,
                        regionMenuLabels = regionLabels.regionMenuLabels,
                        regionBadgeStyle = regionLabels.badgeStyle,
                        laterKeys = laterKeys,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_QUERY)?.let(::edit)
        if (wantsVoice(intent)) listen()
    }

    override fun onStart() {
        super.onStart()
        app.home.needed()
        app.refreshCatalog()
        lifecycleScope.launch { app.tellyport.prepare() }
    }

    override fun onStop() {
        super.onStop()
        voice.stop()
        if (listening == Listening.YES) listening = Listening.NOTHING_HEARD
    }

    /** The mic button, on remotes that send it to apps. */
    override fun onSearchRequested(): Boolean {
        listen()
        return true
    }

    /** Typing on a real keyboard, or the remote in a phone app. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val char = event.unicodeChar
        when {
            keyCode == KeyEvent.KEYCODE_DEL -> delete()
            char != 0 && !Character.isISOControl(char) -> type(String(Character.toChars(char)))
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun stopListening() {
        voice.stop()
        listening = Listening.NO
    }

    override fun type(text: String) {
        stopListening()
        model.type(text)
    }

    override fun delete() {
        stopListening()
        model.delete()
    }

    override fun edit(text: String) {
        stopListening()
        model.edit(text)
    }

    override fun listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startListening()
        } else {
            TellypadLog.event(
                "permissions: requesting %s (rationale=%s)",
                com.mikelward.androidlog.safe(Manifest.permission.RECORD_AUDIO),
                com.mikelward.androidlog.safe(shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)),
            )
            askForMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startListening() {
        model.query.value = ""
        listening = Listening.YES
        if (voice.start()) return
        try {
            listenElsewhere.launch(Voice.speechIntent())
        } catch (e: ActivityNotFoundException) {
            TellypadLog.failure(e, "voice: nothing on this TV listens")
            Toast.makeText(this, R.string.no_voice, Toast.LENGTH_LONG).show()
            listening = Listening.NOTHING_HEARD
        }
    }

    override fun onHearing(text: String) {
        model.query.value = text
    }

    override fun onHeard(text: String) {
        model.hear(text)
        listening = Listening.HEARD
    }

    override fun onNothingHeard() {
        listening = Listening.NOTHING_HEARD
    }

    override fun open(app: TvApp) = opening(app.label) {
        this.app.opener.openApp(app.packageName).also { if (it) this.app.home.opened(app.packageName) }
    }

    override fun open(setting: TvSetting) = opening(getString(R.string.tv_settings)) { app.opener.open(setting) }

    override fun open(channel: tv.tellypad.core.LiveChannel) = opening(channel.label) {
        app.opener.openLiveChannel(channel)
    }

    override fun open(video: tv.tellypad.core.YouTubeVideo) = opening(video.title) {
        app.opener.openYouTubeVideo(video)
    }

    override fun resume(item: WatchItem) = opening(item.title) {
        app.opener.resume(item).also { if (it) app.home.opened(item.packageName) }
    }

    internal var openingTitle: kotlinx.coroutines.Job? = null

    override fun watch(title: Title, option: WatchOption) {
        if (openingTitle?.isActive == true) return
        openingTitle = lifecycleScope.launch {
            val qid = title.details?.wikidataId
            val link = option.directLink
                ?: app.streamingLinksSource()?.deepLink(title.id, option.packageName, option.country.ifBlank { tv.tellypad.apps.homeCountry() })
                    ?.takeIf { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.opener.takesLink(option.packageName, it) } }
                ?: if (qid != null && tv.tellypad.core.WikidataLinks.supportsPackage(option.packageName)) {
                    app.directLinks.deepLink(qid, option.packageName, isMovie = title.id.startsWith("movie/"))
                } else {
                    null
                }
            val opened = app.opener.openTitle(option.packageName, title.name, link, option.profileId)
            if (opened) {
                app.home.opened(option.packageName)
            } else {
                Toast.makeText(this@SearchActivity, getString(R.string.could_not_open, option.serviceName), Toast.LENGTH_LONG).show()
            }
        }
    }

    override suspend fun opensDirectly(title: Title, options: List<WatchOption>): Set<WatchOption> {
        val unknownOptions = options.filter { it.directLink == null }
        val streamingLinkedOptions = if (unknownOptions.isEmpty()) {
            emptySet()
        } else {
            val source = app.streamingLinksSource()
            if (source == null) {
                emptySet()
            } else {
                unknownOptions.groupBy { it.country.ifBlank { tv.tellypad.apps.homeCountry() } }
                    .flatMap { (country, group) ->
                        val pkgs = group.mapTo(HashSet()) { it.packageName }
                        val found = source.deepLinks(title.id, pkgs, country)
                            .filter { (packageName, link) -> app.opener.takesLink(packageName, link) }
                        group.filter { it.packageName in found }
                    }
                    .toSet()
            }
        }
        val remaining = unknownOptions.filterNot { it in streamingLinkedOptions }.mapTo(HashSet()) { it.packageName }
        val qid = title.details?.wikidataId
        val wikidataLinked = if (qid == null || remaining.isEmpty()) {
            emptySet()
        } else {
            app.directLinks.deepLinks(qid, remaining, isMovie = title.id.startsWith("movie/"))
                .filter { (packageName, link) -> app.opener.takesLink(packageName, link) }.keys
        }
        return options.filterTo(HashSet()) { option ->
            option.directLink?.let { app.opener.takesLink(option.packageName, it) }
                ?: (option in streamingLinkedOptions || option.packageName in wikidataLinked)
        }
    }

    override suspend fun extraWatchOptions(title: Title, existing: List<WatchOption>): List<WatchOption> {
        if (!tv.tellypad.core.StreamingAvailability.isValidTmdbId(title.id)) return existing
        val source = app.streamingLinksSource() ?: return existing
        val links = source.links(title.id)
        if (links.isEmpty()) return existing
        val watchable = app.watchable.firstOrNull() ?: return existing
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val extra = tv.tellypad.core.StreamingAvailability.watchOptions(links, watchable).map { option ->
                option.copy(directLink = option.directLink?.takeIf { app.opener.takesLink(option.packageName, it) })
            }
            tv.tellypad.core.StreamingAvailability.mergeWatchOptions(existing, extra, watchable)
        }
    }

    override fun toggleFollow(found: FoundTitle) {
        val title = found.title
        if (!tv.tellypad.core.Following.canFollow(title.id)) return
        val option = found.options.firstOrNull()
        val series = tv.tellypad.core.FollowedSeries(
            tmdbId = title.id,
            name = title.name,
            art = title.art,
            packageName = option?.packageName,
            serviceName = option?.serviceName,
            regionName = option?.regionName,
            regionCountry = option?.country?.takeIf { option.regionName != null || option.profileId != null },
            regionIcon = option?.regionIcon,
            profileId = option?.profileId,
            wikidataId = title.details?.wikidataId,
            lastEpisode = title.details?.lastEpisode,
            nextEpisode = title.details?.nextEpisode,
        )
        lifecycleScope.launch {
            val watchable = app.watchable.firstOrNull()
            app.home.toggleFollow(series, app.titles.value, watchable, app.episodeFallback)
        }
    }

    override fun watchLater(item: tv.tellypad.core.LaterItem) = app.home.watchLater(item)

    override fun removeFromWatchLater(key: String) = app.home.removeFromWatchLater(key)

    override fun searchIn(target: SearchTarget, title: Title?) =
        searchIn(target.packageName, target.label, title?.name ?: model.query.value.trim())

    /** Searches for a query in an app when no direct title link is available. */
    private fun searchIn(packageName: String, label: String, query: String, profileId: String? = null) = opening(label) {
        app.opener.searchIn(packageName, query, profileId).also { if (it) app.home.opened(packageName) }
    }

    override fun close() = finish()

    private fun opening(what: String, open: suspend () -> Boolean) {
        lifecycleScope.launch { if (!open()) Toast.makeText(this@SearchActivity, getString(R.string.could_not_open, what), Toast.LENGTH_LONG).show() }
    }

    companion object {
        private const val EXTRA_VOICE = "voice"

        private const val EXTRA_QUERY = "query"

        /** The search page, already searching for [query] if there is one. */
        fun intent(context: Context, byVoice: Boolean, query: String? = null): Intent =
            Intent(context, SearchActivity::class.java).putExtra(EXTRA_VOICE, byVoice).putExtra(EXTRA_QUERY, query)

        internal fun wantsVoice(intent: Intent): Boolean =
            intent.getBooleanExtra(EXTRA_VOICE, false) ||
                intent.action == Intent.ACTION_ASSIST ||
                intent.action == Intent.ACTION_VOICE_COMMAND
    }
}

/** Pre-formatted Tellyport region maps for [SearchScreen], computed off the main thread. */
internal data class SearchRegionLabels(
    val badgeStyle: tv.tellypad.core.RegionBadgeStyle = tv.tellypad.core.RegionBadgeStyle.ICON,
    val regionNames: Map<String, String> = emptyMap(),
    val regionBadges: Map<String, String> = emptyMap(),
    val regionMenuLabels: Map<String, String> = emptyMap(),
)

internal fun buildSearchRegionLabels(
    regions: Map<String, List<tv.tellypad.apps.Tellyport.Region>>,
    badgeStyle: tv.tellypad.core.RegionBadgeStyle,
): SearchRegionLabels = SearchRegionLabels(
    badgeStyle = badgeStyle,
    regionNames = regions.mapValues { (_, list) -> list.map { it.name }.distinct().joinToString(" · ") },
    regionBadges = regions.mapValues { (_, list) ->
        tv.tellypad.core.formatRegionBadges(
            list.map { tv.tellypad.core.AppRegion(it.country, it.name, it.profileId, it.icon) },
            badgeStyle,
        ).orEmpty()
    },
    regionMenuLabels = regions.mapValues { (_, list) ->
        list.mapNotNull { tv.tellypad.core.formatRegionMenuLabel(it.icon, it.country, it.name) }
            .distinct()
            .joinToString(" · ")
    },
)

