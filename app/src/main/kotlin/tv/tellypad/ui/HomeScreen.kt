package tv.tellypad.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import tv.tellypad.core.OpeningRows
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import kotlin.math.abs
import tv.tellypad.HomeState
import tv.tellypad.R
import tv.tellypad.apps.Tellyport
import tv.tellypad.apps.label
import tv.tellypad.core.AudioDevice
import tv.tellypad.core.BluetoothAudio
import tv.tellypad.core.FollowedGame
import tv.tellypad.core.FollowedSeries
import tv.tellypad.core.FollowedSport
import tv.tellypad.core.FollowedUpdate
import tv.tellypad.core.GameTitleStyle
import tv.tellypad.core.Home
import tv.tellypad.core.HomeApps
import tv.tellypad.core.HomeSection
import tv.tellypad.core.PairedBluetoothAudio
import tv.tellypad.core.QuickTvSetting
import tv.tellypad.core.RecommendedTitle
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.LaterItem
import tv.tellypad.core.PickKind
import tv.tellypad.core.WatchItem
import tv.tellypad.core.UpNext
import tv.tellypad.core.WatchLater
import tv.tellypad.core.title

/** State for Home's right-hand Bluetooth audio overlay. */
data class AudioOverlayState(
    val visible: Boolean = false,
    val needsPermission: Boolean = false,
    val loading: Boolean = false,
    val devices: List<PairedBluetoothAudio> = emptyList(),
)

/** What the user can do on Home. */
interface HomeActions : LaterActions {
    fun openInRegion(app: TvApp, profileId: String?) = open(app)
    fun setRegion(app: TvApp, profileId: String?) {}
    fun resume(item: WatchItem)
    fun resumeInRegion(item: WatchItem, profileId: String?) = resume(item)
    fun openChannel(item: WatchItem) {}
    fun hide(item: WatchItem)
    fun followWatching(item: WatchItem) {}
    fun followYouTubeChannel(item: WatchItem) {}
    fun openFollowed(update: FollowedUpdate) {}
    fun unfollow(series: FollowedSeries) {}
    fun openYouTubeUpload(update: tv.tellypad.core.FollowedYouTubeUpdate) {}
    fun openYouTubeChannel(channel: tv.tellypad.core.FollowedYouTubeChannel) {}
    fun unfollowYouTubeChannel(channel: tv.tellypad.core.FollowedYouTubeChannel) {}
    fun hideYouTubeVideo(videoId: String) {}
    fun openGame(game: FollowedGame) {}
    fun openLiveTv() {}
    fun openLiveChannel(channel: tv.tellypad.core.LiveChannel) {}
    fun unfollowSport(sport: FollowedSport) {}
    fun openRecommendation(item: RecommendedTitle) {}
    fun openRecommendationInRegion(item: RecommendedTitle, profileId: String?) = openRecommendation(item)
    fun followRecommendation(item: RecommendedTitle) {}
    fun hideRecommendation(item: RecommendedTitle) {}
    fun unhideRecommendation(item: RecommendedTitle) {}
    fun unhideYouTubeVideo(videoId: String) {}
    fun hideVideos(
        videoIds: Collection<String>,
        recommendations: Collection<RecommendedTitle>,
        deferInView: Boolean = false,
    ) {
        videoIds.forEach(::hideYouTubeVideo)
        recommendations.forEach(::hideRecommendation)
    }
    fun flushScrolledHides(includeWatched: Boolean = false) {}
    fun watchLater(item: LaterItem) {}
    fun watchLater(item: LaterItem, deferInView: Boolean) = watchLater(item)
    fun removeFromWatchLater(item: LaterItem, deferInView: Boolean) = removeFromWatchLater(item)
    fun openWatchLater(section: HomeSection) {}
    fun pickForMe(kind: PickKind) {}
    fun openSettings()
    fun openSearch()
    fun openVoiceSearch()
    fun openTvSettings()
    fun openTvSetting(setting: TvSetting) = openTvSettings()
    fun openAudio()
    fun closeAudio() {}
    fun requestBluetoothPermission() {}
    fun toggleBluetoothDevice(device: PairedBluetoothAudio) {}
    fun openTellyport() {}

    /** Tellyport's own page for choosing [app]'s profile. */
    fun openTellyportSettings(app: TvApp) {}
    fun openAppInfo(app: TvApp)
    fun openPlayStore(app: TvApp)
    fun openCatalog(app: TvApp) {}
    fun addToDock(app: TvApp)
    fun removeFromDock(app: TvApp)
    fun moveInDock(app: TvApp, by: Int)
    fun setAppVisible(app: TvApp, visible: Boolean) {}
    fun openSetup() {}
    fun openProfiles() {}
    fun switchUserProfile(profileId: String) {}
    fun moveWatchingToProfile(item: WatchItem, profile: tv.tellypad.core.UserProfile) {}
    fun moveFollowedSeriesToProfile(series: FollowedSeries, profile: tv.tellypad.core.UserProfile) {}
    fun moveFollowedYouTubeChannelToProfile(channel: tv.tellypad.core.FollowedYouTubeChannel, profile: tv.tellypad.core.UserProfile) {}
    fun moveRecommendationToProfile(item: RecommendedTitle, profile: tv.tellypad.core.UserProfile) {}
    fun moveFollowedSportToProfile(sport: FollowedSport, profile: tv.tellypad.core.UserProfile) {}
    fun openUpdate() {}
    fun openAccessibility() {}
    fun dismissSetup() {}
}

private val DockTile = Modifier.size(width = 115.dp, height = 63.dp)
private val GridTile = Modifier.size(width = 99.dp, height = 55.dp)
private val PhoneMinGridTileWidth = 104.dp
private val TileGap = 10.dp
private val SectionTop = 14.dp
private const val COLUMNS = 8
private const val PAGE_SLIDE_MS = 150

/** [homePresses] goes up each time Home is pressed while Home is showing: it returns to the top. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    home: HomeState?,
    audio: AudioDevice?,
    time: String,
    actions: HomeActions,
    homePresses: Int = 0,
    regions: Map<String, List<Tellyport.Region>> = emptyMap(),
    activeRegion: Tellyport.Region? = null,
    setupPrompt: tv.tellypad.core.SetupPrompt? = null,
    profiles: List<Tellyport.Region> = emptyList(),
    updateAvailable: Boolean = false,
    sharedCatalogPackages: Set<String> = emptySet(),
    followingGames: List<FollowedGame> = emptyList(),
    liveChannels: List<tv.tellypad.core.LiveChannel> = emptyList(),
    /** Whether [liveChannels] go after every game, as the games were on screen first. */
    channelsLast: Boolean = false,
    recommendations: List<RecommendedTitle> = emptyList(),
    regionBadgeStyle: tv.tellypad.core.RegionBadgeStyle = tv.tellypad.core.RegionBadgeStyle.ICON,
    gameTitleStyle: GameTitleStyle = GameTitleStyle.AUTO,
    tvSettings: List<QuickTvSetting> = emptyList(),
    tellyportInstalled: Boolean = false,
    /** Going right past a row's end opens the rest on a full page instead of scrolling the row. */
    openingRows: Boolean = true,
    /** When to hide un-saved titles and videos that have scrolled off screen. */
    hideScrolledMode: tv.tellypad.core.HideScrolledMode = tv.tellypad.core.HideScrolledMode.OFF,
    canFollowFromHome: Boolean = false,
    canFollowYouTubeChannel: Boolean = false,
    audioOverlay: AudioOverlayState = AudioOverlayState(),
    userProfiles: List<tv.tellypad.core.UserProfile> = emptyList(),
    activeUserProfile: tv.tellypad.core.UserProfile? = null,
    watchedRecommendationKeys: Set<String> = emptySet(),
    cyclingProfileId: String? = null,
    onCommitProfileCycle: () -> Unit = {},
    onCancelProfileCycle: () -> Unit = {},
) {
    val hideScrolledVideos = hideScrolledMode.isEnabled
    val hideScrolledRightAway = hideScrolledMode == tv.tellypad.core.HideScrolledMode.RIGHT_AWAY
    val deferWatchLater = hideScrolledMode == tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE
    val laterKeys = home?.laterKeys.orEmpty()
    fun saveWatchLater(item: LaterItem) = if (deferWatchLater) actions.watchLater(item, true) else actions.watchLater(item)
    fun unsaveWatchLater(item: LaterItem) = if (deferWatchLater) actions.removeFromWatchLater(item, true) else actions.removeFromWatchLater(item)
    val scroll = rememberScrollState()
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    val settings = remember { FocusRequester() }
    val moreAppsTile = remember { FocusRequester() }
    val topAudio = remember { FocusRequester() }
    val topSettings = remember { FocusRequester() }
    val topProfile = remember { FocusRequester() }
    val setupButton = remember { FocusRequester() }
    var menuFor by remember { mutableStateOf<Any?>(null) }
    var showMoreApps by remember { mutableStateOf(false) }
    var toTop by remember { mutableIntStateOf(0) }
    val markedHidden = remember(home?.visitId, hideScrolledMode) { mutableStateMapOf<String, Boolean>() }
    val resolvedActiveProfile = activeUserProfile ?: userProfiles.firstOrNull()
    val showProfileSwitcher = userProfiles.size > 1 && resolvedActiveProfile != null
    val otherUserProfiles = remember(userProfiles, resolvedActiveProfile) {
        if (resolvedActiveProfile == null) emptyList() else userProfiles.filter { it.id != resolvedActiveProfile.id }
    }

    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }

    val hiddenApps = home?.apps?.hidden.orEmpty()
    if (showMoreApps && hiddenApps.isEmpty()) showMoreApps = false

    // Something is always selected. When what was selected goes (a menu closing, an app moving in
    // or out of the dock or being removed), its app is selected again, or whatever took its place.
    val visibleSections = remember(home) { home?.layout?.visible.orEmpty() }
    val showDock = HomeSection.DOCK in visibleSections
    val gridApps = remember(home, showDock) { home?.let { if (showDock) it.apps.others else it.apps.dock + it.apps.others }.orEmpty() }
    // Settled once a visit's games are in, so a finishing game never moves the rest.
    val settledLiveGameKeys = remember(home?.visitId, followingGames.isEmpty()) {
        followingGames.filter { it.event.isLive }.mapTo(HashSet()) { it.key }
    }
    val kindRows = remember(home, followingGames, liveChannels, channelsLast, recommendations, settledLiveGameKeys, openingRows) {
        home?.let {
            UpNext.rows(
                searchesTitles = it.searchesTitles,
                games = followingGames,
                liveChannels = liveChannels,
                channelsLast = channelsLast,
                liveGameKeys = settledLiveGameKeys,
                episodes = it.following,
                uploads = it.youtubeUpdates,
                later = it.later,
                recommendations = recommendations,
                watchingIds = it.watchingIds,
                maxLater = if (openingRows) OpeningRows.MAX_LATER else WatchLater.MAX_UP_NEXT,
            )
        }.orEmpty()
    }
    val watchedUploadIds = home?.watchedUploadIds.orEmpty()
    val watchedLaterKeys = home?.watchedLaterKeys.orEmpty()
    fun isWatchedCard(card: UpNext): Boolean = when (card) {
        is UpNext.Upload -> card.update.video.id in watchedUploadIds
        is UpNext.Later -> card.item.key in watchedLaterKeys
        is UpNext.Recommendation -> card.title.key in watchedRecommendationKeys
        else -> false
    }
    // The rest of the apps are what's past the end of the dock. Without one, or where there's no room beside it, they're a section as usual.
    val isTv = LocalContext.current.isTv
    val dockOpens = isTv && openingRows && showDock && HomeSection.APPS in visibleSections && home?.apps?.dock?.isNotEmpty() == true
    val horizontalMargin = Overscan.Horizontal
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val screenWidth = maxWidth
    val screenHeight = maxHeight
    val contentWidth = (screenWidth - horizontalMargin * 2).coerceAtLeast(1.dp)
    val perLine = ((contentWidth + CardGap) / (CardWidth + CardGap)).toInt().coerceAtLeast(1)
    val cardsInRow = if (isTv) {
        OpeningRows.AT_ONCE
    } else {
        val available = (screenWidth - horizontalMargin - maxOf(horizontalMargin, ChevronSize)).coerceAtLeast(1.dp)
        ((available + CardGap) / (CardWidth + CardGap)).toInt().coerceAtLeast(1)
    }
    val pages = remember { RowPages() }
    fun <T> splitRow(cards: List<T>) = if (openingRows) OpeningRows.split(cards, atOnce = cardsInRow, allowOneExtra = isTv) else cards to emptyList()
    fun <T> splitRowFor(section: HomeSection, cards: List<T>, keyOf: (T) -> String): Pair<List<T>, List<T>> {
        if (!openingRows) return cards to emptyList()
        val hiddenOnOpen = pages.hiddenFromHome
        if (hiddenOnOpen.isNotEmpty() && pages.opened == section) {
            val remaining = cards.filterNot { keyOf(it) in hiddenOnOpen }
            val keepOnHome = (cardsInRow - hiddenOnOpen.size).coerceAtLeast(0)
            return remaining.take(keepOnHome) to remaining.drop(keepOnHome)
        }
        return OpeningRows.split(cards, atOnce = cardsInRow, allowOneExtra = isTv)
    }
    /** The keys of what's in each section, and of what's on its page. */
    val sectionKeys = remember(home, kindRows, visibleSections, gridApps, hiddenApps, showMoreApps, openingRows, dockOpens, cardsInRow, isTv, pages.hiddenFromHome) {
        val apps = buildList {
            addAll(gridApps.map { it.packageName })
            if (hiddenApps.isNotEmpty()) {
                add(MORE_APPS_KEY)
                if (showMoreApps) addAll(hiddenApps.map { it.packageName })
            }
        }
        visibleSections.associateWith { section ->
            when (section) {
                HomeSection.CONTINUE_WATCHING -> splitRow(home?.watching.orEmpty().map { it.key })
                HomeSection.DOCK -> home?.apps?.dock.orEmpty().map { it.packageName } to if (dockOpens) apps else emptyList()
                HomeSection.APPS -> (if (dockOpens) emptyList() else apps) to emptyList()
                else -> splitRowFor(section, kindRows[section].orEmpty(), UpNext::key).let { (row, page) ->
                    row.map(UpNext::key) to page.map(UpNext::key)
                }
            }
        }
    }
    /** The sections that have a page. */
    val withPages = remember(sectionKeys, dockOpens) {
        sectionKeys.filter { (section, keys) -> (section == HomeSection.DOCK && dockOpens) || keys.second.isNotEmpty() }.keys
    }
    SideEffect { pages.available = withPages }
    val homeKeys = remember(sectionKeys) { sectionKeys.values.flatMap { it.first } }
    /** Everything that can be selected now, in order. Not for composition: see [RowPages]. */
    fun selectable() = pages.inFront()?.let { sectionKeys[it]?.second } ?: homeKeys
    val appsByPackage = remember(home) {
        home?.apps?.let { (it.dock + it.others + it.hidden).associateBy(TvApp::packageName) }.orEmpty()
    }
    val appNames = remember(appsByPackage) { appsByPackage.mapValues { it.value.label } }
    val regionBadges = remember(regions, regionBadgeStyle) { regions.mapValues { it.value.badgeLabel(regionBadgeStyle) } }
    val regionDescriptions = remember(regions) { regions.mapValues { it.value.nameLabel() } }
    val profilesById = remember(profiles, regions) {
        (profiles + regions.values.flatten()).filter { it.profileId != null }.associateBy { it.profileId }
    }
    val laterLabels = remember(appNames, regionBadges, regionDescriptions, profilesById, regionBadgeStyle) {
        LaterLabels(appNames, regionBadges, regionDescriptions, profilesById, regionBadgeStyle)
    }
    // Plain holder (not snapshot state): focus moves must not recompose the entire Home screen.
    val selection = remember { Selection() }
    var hasFocus by remember { mutableStateOf(false) }
    fun requesterFor(key: String?): FocusRequester = when (key) {
        TOP_AUDIO_KEY -> topAudio
        TOP_SETTINGS_KEY -> topSettings
        TOP_PROFILE_KEY -> if (showProfileSwitcher) topProfile else topSettings
        MORE_APPS_KEY -> moreAppsTile
        TELLYPAD_SETTINGS_KEY, null -> settings
        else -> requester(key)
    }
    fun select(key: String?) = requesterFor(key).requestFocus()
    val placed = remember { mutableMapOf<String, LayoutCoordinates>() }
    val rowScrollStates = remember { mutableMapOf<HomeSection, LazyListState>() }
    /** What's selected, if the next press of Left or Right goes to or from a page. */
    val atEdge = remember { mutableStateOf<String?>(null) }
    fun onSelected(key: String) {
        val place = selectable().indexOf(key)
        if (place < 0) return
        selection.key = key
        selection.place = place
        val openSection = pages.inFront()
        if (openSection == null) pages.near = withPages.firstOrNull { key in sectionKeys.getValue(it).first }
    }
    fun selectFirstOn(page: HomeSection) = select(sectionKeys[page]?.second?.firstOrNull() ?: TELLYPAD_SETTINGS_KEY)
    fun openPage(section: HomeSection) {
        val hiddenKeys = if (hideScrolledVideos) {
            val rowCards = kindRows[section]?.let { splitRow(it).first }.orEmpty()
            val toHide = rowCards.filter { tv.tellypad.core.VideoScrolling.isHideable(it, laterKeys) }
            if (toHide.isNotEmpty()) {
                val videoIds = toHide.mapNotNull { (it as? UpNext.Upload)?.update?.video?.id }
                val recs = toHide.mapNotNull { (it as? UpNext.Recommendation)?.title }
                actions.hideVideos(videoIds, recs)
                toHide.mapTo(HashSet()) { it.key }
            } else {
                emptySet()
            }
        } else {
            emptySet()
        }
        pages.open(section, hiddenKeys)
        if (!pages.isOpening) selectFirstOn(section)
    }
    var pendingCloseFocus by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingCloseFocus) {
        val target = pendingCloseFocus ?: return@LaunchedEffect
        pendingCloseFocus = null
        if (pages.inFront() == null && target in selectable()) select(target)
    }
    fun closePage() {
        val opened = pages.opened
        val hidden = pages.hiddenFromHome
        val row = opened?.let { sectionKeys[it] }?.first.orEmpty()
        pages.close()
        markedHidden.clear()
        actions.flushScrolledHides(includeWatched = true)
        if (row.isNotEmpty()) {
            select(row.last())
        } else {
            val restored = opened?.let { section ->
                kindRows[section]?.filterNot { it.key in hidden }?.let { splitRow(it).first.lastOrNull()?.key }
            }
            val fallback = restored ?: homeKeys.firstOrNull()
            selection.key = fallback
            pendingCloseFocus = fallback
        }
    }
    val slide = remember { Animatable(0f) }
    LaunchedEffect(pages) {
        snapshotFlow { pages.inFront() != null }.collectLatest { isOpen ->
            if (isOpen) {
                // Its first line takes a moment to draw, which would otherwise use up the slide.
                if (pages.isOpening) repeat(2) { withFrameNanos {} }
                slide.animateTo(1f, tween(PAGE_SLIDE_MS))
            } else {
                // Home stays in place underneath, so closing a page uncovers it at once.
                slide.snapTo(0f)
            }
        }
    }
    LaunchedEffect(pages) {
        snapshotFlow { pages.near }.collectLatest { section ->
            if (section == null || section == pages.drawn) return@collectLatest
            // Home draws first, and starts scrolling to the row.
            repeat(2) { withFrameNanos {} }
            // Another may still be in front, or sliding away.
            snapshotFlow { pages.inFront() == null && slide.value == 0f && !scroll.isScrollInProgress }.first { it }
            pages.draw(section)
        }
    }
    LaunchedEffect(home, menuFor, audioOverlay.visible, cyclingProfileId != null, showMoreApps, showProfileSwitcher, sectionKeys) {
        if (home == null || menuFor != null || audioOverlay.visible || cyclingProfileId != null) return@LaunchedEffect
        fun isTopBarSelection(key: String?) =
            pages.inFront() == null && (key == TOP_SETTINGS_KEY || key == TOP_AUDIO_KEY || (key == TOP_PROFILE_KEY && showProfileSwitcher))
        /** The settings tiles are always after the apps, which aren't always on Home. */
        fun isSettingsSelection(key: String?) = (key == TELLYPAD_SETTINGS_KEY || key == TV_SETTINGS_KEY) &&
            if (dockOpens) pages.inFront() == HomeSection.DOCK else pages.inFront() == null && HomeSection.APPS in visibleSections
        fun isFixedSelection(key: String?) = isTopBarSelection(key) || isSettingsSelection(key)
        suspend fun ensureRowItemComposed(key: String?) {
            if (key == null || pages.inFront() != null || isFixedSelection(key)) return
            if (placed[key]?.isAttached == true) return
            for ((section, pair) in sectionKeys) {
                val index = pair.first.indexOf(key)
                if (index >= 0) {
                    val state = rowScrollStates[section] ?: break
                    state.scrollToItem(index)
                    withFrameNanos {}
                    break
                }
            }
        }
        suspend fun restoreFocus() {
            val all = selectable()
            val onHome = pages.inFront() == null
            val key = selection.key.takeIf { isFixedSelection(it) || it in all }
                // Its page has closed with it.
                ?: pages.opened?.takeIf { onHome }?.let { sectionKeys[it]?.first?.lastOrNull() }
                ?: all.takeIf { it.isNotEmpty() }?.let { it[selection.place.coerceIn(0, it.lastIndex)] }
            if (onHome && pages.opened != null) {
                pages.close()
                markedHidden.clear()
                actions.flushScrolledHides()
            }
            ensureRowItemComposed(key)
            select(key)
        }
        // If the selected item disappeared (e.g. saved to Watch later) and Compose moved focus to a
        // hidden layer behind an open page, hasFocus stays true — restore focus to the active layer.
        val current = selection.key
        if (current != null && !isFixedSelection(current) && current !in selectable()) {
            restoreFocus()
        }
        // Not a key of this, as it changes and changes back whenever something else is selected, and drawing Home again is slow.
        snapshotFlow { hasFocus }.collect { isSelected ->
            if (!isSelected) restoreFocus()
        }
    }

    BackHandler { if (pages.inFront() != null) closePage() else toTop++ }
    val showProfileCycleOverlay = cyclingProfileId != null && userProfiles.size >= 2
    LaunchedEffect(showProfileCycleOverlay) {
        if (showProfileCycleOverlay) {
            menuFor = null
            if (audioOverlay.visible) actions.closeAudio()
        }
    }
    LaunchedEffect(homePresses, toTop) {
        if (home == null || homePresses + toTop == 0) return@LaunchedEffect
        menuFor = null
        if (audioOverlay.visible) actions.closeAudio()
        showMoreApps = false
        pages.close()
        markedHidden.clear()
        actions.flushScrolledHides(includeWatched = true)
        rowScrollStates.values.forEach { state ->
            if (state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset != 0) {
                state.scrollToItem(0)
            }
        }
        withFrameNanos {}
        select(homeKeys.firstOrNull())
        scroll.animateScrollTo(0)
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val currentHome by androidx.compose.runtime.rememberUpdatedState(home)
    val currentKindRows by androidx.compose.runtime.rememberUpdatedState(kindRows)
    val currentDeferWatchLater by androidx.compose.runtime.rememberUpdatedState(deferWatchLater)
    val currentActions by androidx.compose.runtime.rememberUpdatedState(actions)
    val currentMarkedHidden by androidx.compose.runtime.rememberUpdatedState(markedHidden)
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val handler: () -> Boolean = {
            val key = selection.key
            val item: LaterItem? = if (key == null) {
                null
            } else {
                currentHome?.watching?.firstOrNull { it.key == key }?.let(WatchLater::from)
                    ?: currentKindRows.values.asSequence().flatten().firstOrNull { it.key == key }?.let { card ->
                        when (card) {
                            is UpNext.Episode -> WatchLater.from(card.update)
                            is UpNext.Upload -> {
                                if (card.key in currentMarkedHidden) {
                                    currentMarkedHidden.remove(card.key)
                                    currentActions.unhideYouTubeVideo(card.update.video.id)
                                }
                                WatchLater.from(card.update.toYouTubeVideo())
                            }
                            is UpNext.Recommendation -> {
                                if (card.key in currentMarkedHidden) {
                                    currentMarkedHidden.remove(card.key)
                                    currentActions.unhideRecommendation(card.title)
                                }
                                WatchLater.from(card.title)
                            }
                            is UpNext.Later -> card.item
                            else -> null
                        }
                    }
            }
            if (item != null) {
                if (currentDeferWatchLater) {
                    currentActions.watchLater(item, true)
                } else {
                    currentActions.watchLater(item)
                }
                true
            } else {
                false
            }
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> tv.tellypad.apps.ButtonService.setFocusedWatchLaterHandler(handler)
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> tv.tellypad.apps.ButtonService.setFocusedWatchLaterHandler(null)
                else -> Unit
            }
        }
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            tv.tellypad.apps.ButtonService.setFocusedWatchLaterHandler(handler)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            tv.tellypad.apps.ButtonService.setFocusedWatchLaterHandler(null)
        }
    }

    Box(
        Modifier.fillMaxSize().onFocusChanged { hasFocus = it.hasFocus }.onPreviewKeyEvent { pages.isOpening && pages.keep(it) },
    ) {
        val density = LocalDensity.current
        val contentWidthPx = with(density) { contentWidth.toPx().toInt() }.coerceAtLeast(1)
        val gapPx = with(density) { TileGap.roundToPx() }
        val dockTileModifier = if (isTv) {
            DockTile
        } else {
            val dockWidthPx = ((contentWidthPx - gapPx * (Home.DOCK_SIZE - 1)) / Home.DOCK_SIZE).coerceAtLeast(1)
            val dockWidth = with(density) { dockWidthPx.toDp() }
            Modifier.size(width = dockWidth, height = dockWidth * (63f / 115f))
        }
        val gridColumns = if (isTv) {
            COLUMNS
        } else {
            ((contentWidth + TileGap) / (PhoneMinGridTileWidth + TileGap)).toInt().coerceAtLeast(1)
        }
        val gridTileModifier = if (isTv) {
            GridTile
        } else {
            val tileWidthPx = ((contentWidthPx - gapPx * (gridColumns - 1)) / gridColumns).coerceAtLeast(1)
            val tileWidth = with(density) { tileWidthPx.toDp() }
            Modifier.size(width = tileWidth, height = tileWidth * (55f / 99f))
        }
        val spec = with(density) { remember { KeepClearOfEdges(44.dp.toPx()) } }
        val pageSpec = remember { ScreenfulsToTop(spec) }
        val screen = with(density) { screenHeight.toPx() }
        val topMargin = with(density) { Overscan.Vertical.toPx() }
        val aboveSection = with(density) { (Overscan.Vertical - SectionTop).toPx() }
        val lastSectionHeight = screenHeight - Overscan.Vertical * 2 + SectionTop
        val belowSelected = with(density) { 44.dp.toPx() }
        // Each line of tiles from top to bottom, for Up and Down to go to the one that's next, however short it is.
        val appLines = remember(gridApps, hiddenApps, showMoreApps, gridColumns) {
            buildList {
                addAll(gridApps.map { it.packageName })
                if (hiddenApps.isNotEmpty()) add(MORE_APPS_KEY)
                add(TELLYPAD_SETTINGS_KEY)
                add(TV_SETTINGS_KEY)
            }.chunked(gridColumns) + if (showMoreApps) hiddenApps.map { it.packageName }.chunked(gridColumns) else emptyList()
        }
        val homeLines = remember(sectionKeys, appLines, dockOpens) {
            TileLines(sectionKeys.flatMap { (section, keys) -> if (section == HomeSection.APPS) if (dockOpens) emptyList() else appLines else listOf(keys.first) })
        }
        /** The last tile of each row that has a page. */
        val beforePage = remember(sectionKeys, withPages) {
            withPages.mapNotNull { section -> sectionKeys.getValue(section).first.lastOrNull()?.let { it to section } }.toMap()
        }
        /** What's in [line] that's nearest to straight above or below [key]. */
        fun nearest(line: List<String>?, key: String): FocusRequester {
            fun middle(key: String) = placed[key]?.takeIf { it.isAttached }?.let { it.positionInRoot().x + it.size.width / 2 }
            val from = middle(key) ?: return FocusRequester.Default
            val to = line.orEmpty().filter { middle(it) != null }.minByOrNull { abs(middle(it)!! - from) }
            return if (to == null) FocusRequester.Default else requesterFor(to)
        }
        /** A tile in one of [tiles], which are Home's or a page's. Goes after what changes where it leads, as the first of those wins. */
        fun tile(key: String, tiles: TileLines = homeLines): Modifier {
            val lines = tiles.lines
            val line = tiles.lineOf[key]
            val isOnPage = tiles !== homeLines
            val isStart = line != null && key == lines[line].first()
            val isEnd = line != null && key == lines[line].last()
            val next = if (isOnPage) null else beforePage[key]
            val edge = when {
                next != null -> Modifier.pastEdge(Key.DirectionRight, key, atEdge) { openPage(next) }
                isOnPage && isStart -> Modifier.pastEdge(Key.DirectionLeft, key, atEdge, ::closePage)
                else -> Modifier
            }
            return Modifier
                .focusRequester(requesterFor(key))
                .onPlaced { placed[key] = it }
                .then(edge)
                .focusProperties {
                    // It waits beside Home until it's opened; Home's tiles wait behind it while a page is open.
                    if (isOnPage != (pages.inFront() != null)) canFocus = false
                    if (line == null) return@focusProperties
                    // Up from the first is to the top bar, but there isn't one on a page.
                    if (line > 0) up = nearest(lines[line - 1], key) else if (isOnPage) up = FocusRequester.Cancel
                    if (line < lines.lastIndex) down = nearest(lines[line + 1], key) else if (isOnPage) down = FocusRequester.Cancel
                    // Left and Right stay in it, rather than go to a line that reaches further.
                    if (isStart) left = FocusRequester.Cancel
                    if (isEnd) right = FocusRequester.Cancel
                }
        }
        val watchCard: @Composable (WatchItem, Modifier) -> Unit = { item, modifier ->
            WatchCard(
                item,
                appName = appNames[item.packageName].orEmpty(),
                modifier,
                regionName = regionBadges[item.packageName],
                regionDescription = regionDescriptions[item.packageName],
                isSaved = WatchLater.key(item) in laterKeys,
                onLongClick = { menuFor = item },
                onFocus = { onSelected(item.key) },
            ) { actions.resume(item) }
        }
        val youtubeApp = remember(appsByPackage) { appsByPackage.values.firstOrNull { tv.tellypad.core.YouTubeVideos.isYouTubePackage(it.packageName) } }
        val upNextCard: @Composable (HomeSection, String, UpNext, Modifier) -> Unit = { section, rowName, card, cardModifier ->
            val onFocus = { onSelected(card.key) }
            when (card) {
                UpNext.LiveTv -> {
                    LiveTvCard(
                        rowName,
                        cardModifier,
                        onFocus = onFocus,
                        onClick = actions::openLiveTv,
                    )
                }
                is UpNext.Pick -> {
                    PickCard(
                        rowName,
                        cardModifier,
                        onFocus = onFocus,
                    ) {
                        UpNext.kind(section)?.let(actions::pickForMe)
                    }
                }
                is UpNext.Game -> {
                    val game = card.game
                    GameCard(
                        game,
                        cardModifier,
                        regionBadgeStyle = regionBadgeStyle,
                        titleStyle = gameTitleStyle,
                        onLongClick = { menuFor = game },
                        onFocus = onFocus,
                    ) { actions.openGame(game) }
                }
                is UpNext.Channel -> {
                    val channel = card.channel
                    LiveChannelCard(
                        channel,
                        cardModifier,
                        onLongClick = { menuFor = channel },
                        onFocus = onFocus,
                    ) { actions.openLiveChannel(channel) }
                }
                is UpNext.Episode -> {
                    val update = card.update
                    val series = update.series
                    val liveRegion = series.profileId?.let { profilesById[it] }
                        ?: series.packageName?.let { regions[it]?.singleOrNull() }
                    val followBadge = if (series.regionName != null || series.regionIcon != null || series.regionCountry != null || series.profileId != null) {
                        tv.tellypad.core.formatRegionBadge(
                            liveRegion?.icon ?: series.regionIcon,
                            liveRegion?.country ?: series.regionCountry,
                            liveRegion?.name ?: series.regionName,
                            regionBadgeStyle,
                        )
                    } else {
                        null
                    }
                    FollowCard(
                        update,
                        cardModifier,
                        regionBadge = followBadge,
                        isSaved = WatchLater.key(update) in laterKeys,
                        onLongClick = { menuFor = update },
                        onFocus = onFocus,
                    ) { actions.openFollowed(update) }
                }
                is UpNext.Upload -> {
                    val update = card.update
                    YouTubeUploadCard(
                        update = update,
                        modifier = cardModifier,
                        youtubePackage = youtubeApp?.packageName,
                        regionBadge = youtubeApp?.let { regionBadges[it.packageName] },
                        isSaved = WatchLater.videoKey(update.video.id) in laterKeys,
                        isWatched = update.video.id in home?.watchedUploadIds.orEmpty(),
                        onLongClick = { menuFor = update },
                        onFocus = onFocus,
                    ) { actions.openYouTubeUpload(update) }
                }
                is UpNext.Later -> {
                    val item = card.item
                    LaterCard(
                        item,
                        laterLabels,
                        cardModifier,
                        isMarked = item.key !in home?.deferredLaterRemovalKeys.orEmpty(),
                        isWatched = item.key in home?.watchedLaterKeys.orEmpty(),
                        onLongClick = { menuFor = item },
                        onFocus = onFocus,
                    ) { actions.openLater(item) }
                }
                is UpNext.SeeAll -> {
                    SeeAllCard(
                        rowName,
                        cardModifier,
                        onFocus = onFocus,
                    ) { actions.openWatchLater(section) }
                }
                is UpNext.Recommendation -> {
                    val item = card.title
                    val itemRegions = regions[item.packageName].orEmpty()
                    val recBadge = if (item.regionName != null || item.regionIcon != null || item.regionCountry != null || item.profileId != null) {
                        val liveRegion = item.profileId?.let { profilesById[it] } ?: itemRegions.singleOrNull()
                        tv.tellypad.core.formatRegionBadge(
                            liveRegion?.icon ?: item.regionIcon,
                            liveRegion?.country ?: item.regionCountry,
                            liveRegion?.name ?: item.regionName,
                            regionBadgeStyle,
                        )
                    } else {
                        regionBadges[item.packageName]
                    }
                    val recRegionDesc = item.regionName ?: regionDescriptions[item.packageName]
                    RecommendationCard(
                        item,
                        cardModifier,
                        regionBadge = recBadge,
                        regionDescription = recRegionDesc,
                        isSaved = WatchLater.key(item) in laterKeys,
                        isWatched = item.key in watchedRecommendationKeys,
                        onLongClick = { menuFor = item },
                        onFocus = onFocus,
                    ) { actions.openRecommendation(item) }
                }
            }
        }
        val appGrid: @Composable (TileLines, (Int) -> Modifier) -> Unit = { lines, edge ->
            val mainTiles = buildList<@Composable () -> Unit> {
                gridApps.forEachIndexed { index, app ->
                    add {
                        key(app.packageName) {
                            AppTile(
                                app,
                                gridTileModifier.then(edge(index)).then(tile(app.packageName, lines)),
                                regionName = regionBadges[app.packageName],
                                regionDescription = regionDescriptions[app.packageName],
                                onLongClick = { menuFor = app },
                                onFocus = { onSelected(app.packageName) },
                            ) { actions.open(app) }
                        }
                    }
                }
                if (hiddenApps.isNotEmpty()) {
                    add {
                        SettingTile(
                            stringResource(if (showMoreApps) R.string.less else if (dockOpens) R.string.other_apps else R.string.more),
                            gridTileModifier.then(edge(gridApps.size)).then(tile(MORE_APPS_KEY, lines)),
                            onFocus = { onSelected(MORE_APPS_KEY) },
                            onClick = { showMoreApps = !showMoreApps },
                        )
                    }
                }
                val afterApps = gridApps.size + if (hiddenApps.isEmpty()) 0 else 1
                add {
                    SettingTile(stringResource(R.string.tellypad_settings), gridTileModifier.then(edge(afterApps)).then(tile(TELLYPAD_SETTINGS_KEY, lines)), onFocus = { selection.key = TELLYPAD_SETTINGS_KEY }, onClick = actions::openSettings)
                }
                add {
                    SettingTile(stringResource(R.string.tv_settings), gridTileModifier.then(edge(afterApps + 1)).then(tile(TV_SETTINGS_KEY, lines)), onFocus = { selection.key = TV_SETTINGS_KEY }, onClick = actions::openTvSettings)
                }
            }
            val isOnPage = lines !== homeLines
            TileGrid(isTv, gridColumns, horizontalMargin, if (isOnPage) mainTiles.inTurn(gridColumns, 0, pages) else mainTiles)
            if (showMoreApps && hiddenApps.isNotEmpty()) {
                SectionHeading(stringResource(R.string.other_apps))
                val moreTiles = hiddenApps.map<TvApp, @Composable () -> Unit> { app ->
                    {
                        key(app.packageName) {
                            AppTile(
                                app,
                                gridTileModifier.then(tile(app.packageName, lines)),
                                regionName = regionBadges[app.packageName],
                                regionDescription = regionDescriptions[app.packageName],
                                onLongClick = { menuFor = app },
                                onFocus = { onSelected(app.packageName) },
                            ) { actions.open(app) }
                        }
                    }
                }
                val linesBefore = (mainTiles.size + gridColumns - 1) / gridColumns
                TileGrid(isTv, gridColumns, horizontalMargin, if (isOnPage) moreTiles.inTurn(gridColumns, linesBefore, pages) else moreTiles)
            }
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides pageSpec) {
            // Home stays in place in its own layer underneath any open page, so returning to it is instant.
            InFront({ pages.inFront() == null }, Modifier.fillMaxSize().graphicsLayer {}) { Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .padding(vertical = Overscan.Vertical),
            ) {
                val voiceSearch = remember { FocusRequester() }
                fun firstAttachedHomeTile(): FocusRequester {
                    if (home == null) return FocusRequester.Default
                    val firstSection = visibleSections.firstOrNull { section ->
                        when (section) {
                            HomeSection.CONTINUE_WATCHING -> home.watching.isNotEmpty()
                            HomeSection.DOCK -> home.apps.dock.isNotEmpty()
                            HomeSection.APPS -> !dockOpens
                            else -> section in kindRows
                        }
                    }
                    val firstRowKeys = firstSection?.let { sectionKeys[it]?.first }
                    val visibleLazyKey = firstSection?.takeIf { it !in withPages }?.let { rowScrollStates[it] }
                        ?.layoutInfo?.visibleItemsInfo?.firstOrNull()?.key as? String
                    if (visibleLazyKey != null && firstRowKeys != null && visibleLazyKey in firstRowKeys && placed[visibleLazyKey]?.isAttached == true) {
                        return requesterFor(visibleLazyKey)
                    }
                    val firstLine = homeLines.lines.firstOrNull() ?: return FocusRequester.Default
                    val attachedKey = firstLine.firstOrNull { placed[it]?.isAttached == true }
                        ?: homeKeys.firstOrNull { placed[it]?.isAttached == true }
                    return if (attachedKey != null) requesterFor(attachedKey) else FocusRequester.Default
                }
                fun searchDownTarget(): FocusRequester = if (setupPrompt != null) setupButton else firstAttachedHomeTile()
                Row(
                    Modifier.fillMaxWidth().height(TopBarHeight).padding(horizontal = horizontalMargin),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TopBarIconButton(
                        R.drawable.ic_mic,
                        stringResource(R.string.voice_search),
                        Modifier.focusRequester(voiceSearch).focusProperties {
                            down = searchDownTarget()
                            if (showProfileSwitcher) left = topProfile
                        },
                        onClick = actions::openVoiceSearch,
                    )
                    TopBarButton(
                        R.drawable.ic_search,
                        stringResource(searchHint(home?.searchesTitles == true)),
                        Modifier.width(330.dp).focusProperties { down = searchDownTarget() },
                        TellypadColors.TextSecondary,
                        onClick = actions::openSearch,
                    )
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                    ) {
                        TopBarButton(
                            R.drawable.ic_headset,
                            audio?.name,
                            Modifier.weight(1f, fill = false).focusRequester(topAudio),
                            contentDescription = stringResource(R.string.headphones),
                            shortLabel = audio?.nameWithoutProfilePrefix(resolvedActiveProfile?.name),
                            suffix = audio?.batterySuffix(),
                            onFocus = { selection.key = TOP_AUDIO_KEY },
                            onClick = actions::openAudio,
                        )
                        if (activeRegion != null) {
                            val activeIcon = tv.tellypad.core.resolveRegionIcon(activeRegion.icon, activeRegion.country)
                            val activeBadge = tv.tellypad.core.formatRegionBadge(
                                activeRegion.icon,
                                activeRegion.country,
                                activeRegion.name,
                                regionBadgeStyle,
                            )
                            val showPin = regionBadgeStyle == tv.tellypad.core.RegionBadgeStyle.NAME || activeIcon == null
                            val compactRegion = regionBadgeStyle == tv.tellypad.core.RegionBadgeStyle.ICON && activeIcon != null
                            TopBarButton(
                                icon = if (showPin) R.drawable.ic_location else null,
                                label = activeBadge,
                                modifier = if (compactRegion) Modifier else Modifier.weight(1f, fill = false),
                                contentDescription = activeRegion.name,
                                compact = compactRegion,
                                onClick = actions::openTellyport,
                            )
                        } else if (tellyportInstalled) {
                            TopBarIconButton(
                                R.drawable.ic_tellyport,
                                stringResource(R.string.tellyport),
                                onClick = actions::openTellyport,
                            )
                        }
                    }
                    TopBarIconButton(
                        R.drawable.ic_settings,
                        stringResource(if (updateAvailable) R.string.settings_update_available else R.string.settings),
                        Modifier.focusRequester(topSettings),
                        dot = updateAvailable,
                        onFocus = { selection.key = TOP_SETTINGS_KEY },
                    ) { menuFor = SettingsMenu }
                    Text(time, fontSize = TextSize.Display, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 4.dp))
                    if (showProfileSwitcher) {
                        val activeProfile = resolvedActiveProfile
                        TopBarProfileButton(
                            profile = activeProfile,
                            contentDescription = stringResource(R.string.profile_button_description, activeProfile.name),
                            modifier = Modifier
                                .focusRequester(topProfile)
                                .focusProperties {
                                    down = searchDownTarget()
                                    right = voiceSearch
                                },
                            onFocus = { selection.key = TOP_PROFILE_KEY },
                        ) { menuFor = ProfileMenu }
                    }
                }
                if (setupPrompt != null) {
                    SetupBanner(setupPrompt, setupButton, ::firstAttachedHomeTile, actions)
                }
                if (home != null) {
                    fun isShown(section: HomeSection) =
                        when (section) {
                            HomeSection.CONTINUE_WATCHING -> home.watching.isNotEmpty()
                            HomeSection.DOCK -> home.apps.dock.isNotEmpty()
                            HomeSection.APPS -> !dockOpens
                            else -> section in kindRows
                        }
                    val firstVisibleSection = visibleSections.firstOrNull(::isShown)
                    val lastVisibleSection = visibleSections.lastOrNull(::isShown)
                    visibleSections.forEach { section -> key(section) {
                        fun upFromFirstRow(index: Int): Modifier = when {
                            section != firstVisibleSection -> Modifier
                            setupPrompt != null -> Modifier.focusProperties { up = setupButton }
                            index == 0 -> Modifier.focusProperties { up = voiceSearch }
                            else -> Modifier
                        }
                        /** Shows that there's more past the end. */
                        val chevron: (@Composable (String) -> Unit)? = if (section in withPages) {
                            { rowName ->
                                Chevron(
                                    R.drawable.ic_chevron_right,
                                    "${stringResource(R.string.more)}, $rowName",
                                    isNext = { atEdge.value != null && atEdge.value == sectionKeys[section]?.first?.lastOrNull() },
                                ) { openPage(section) }
                            }
                        } else {
                            null
                        }
                        val place = remember { floatArrayOf(0f) }
                        val sectionModifier = Modifier
                            .onPlaced { place[0] = it.positionInParent().y }
                            // What's above the row at the top would otherwise show through the gap.
                            .graphicsLayer { alpha = ((place[0] + size.height - scroll.value - aboveSection) / belowSelected).coerceIn(0f, 1f) }
                            .then(SectionToTop(section == firstVisibleSection, screen, aboveSection, topMargin, belowSelected))
                            // Tall enough that the last one can be at the top too.
                            .then(if (section == lastVisibleSection) Modifier.heightIn(min = lastSectionHeight) else Modifier)
                        val openThisPage: (() -> Unit)? = if (section in withPages) ({ if (pages.inFront() == null) openPage(section) }) else null
                        CompositionLocalProvider(LocalBringIntoViewSpec provides spec) { Column(sectionModifier) { when (section) {
                            HomeSection.CONTINUE_WATCHING -> if (home.watching.isNotEmpty()) {
                                val rowName = stringResource(R.string.continue_watching)
                                SectionHeading(rowName)
                                val cards = splitRow(home.watching).first
                                val rowScroll = rememberLazyListState()
                                SideEffect { if (chevron == null) rowScrollStates[section] = rowScroll else rowScrollStates.remove(section) }
                                CardRow(
                                    cards = cards,
                                    keyOf = WatchItem::key,
                                    margin = horizontalMargin,
                                    chevron = chevron?.let { { it(rowName) } },
                                    onOpenPage = openThisPage,
                                    listState = rowScroll,
                                    onItemDisposed = placed::remove,
                                    preloadAhead = if (openingRows) 0 else cardsInRow,
                                    artUrlOf = WatchItem::art,
                                ) { index, item ->
                                    watchCard(item, upFromFirstRow(index).then(tile(item.key)))
                                }
                            }
                            HomeSection.DOCK -> if (home.apps.dock.isNotEmpty()) {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { Row(
                                    Modifier
                                        .padding(top = 16.dp)
                                        .padding(horizontal = horizontalMargin - 12.dp)
                                        .fillMaxWidth()
                                        .background(TellypadColors.Surface.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(TileGap),
                                ) {
                                    home.apps.dock.forEachIndexed { index, app ->
                                        key(app.packageName) {
                                            AppTile(
                                                app,
                                                dockTileModifier.then(tile(app.packageName)).then(upFromFirstRow(index)),
                                                regionName = regionBadges[app.packageName],
                                                regionDescription = regionDescriptions[app.packageName],
                                                onLongClick = { menuFor = app },
                                                onFocus = { onSelected(app.packageName) },
                                            ) { actions.open(app) }
                                        }
                                    }
                                }
                                if (chevron != null) Box(Modifier.padding(top = 16.dp).width(horizontalMargin - 12.dp)) { chevron(stringResource(R.string.apps)) } }
                            }
                            HomeSection.APPS -> if (!dockOpens) {
                                SectionHeading(stringResource(R.string.apps))
                                appGrid(homeLines) { if (it < gridColumns) upFromFirstRow(it) else Modifier }
                            }
                            else -> kindRows[section]?.let { allCards ->
                                val rowName = stringResource(section.kindName)
                                SectionHeading(rowName)
                                val cards = splitRowFor(section, allCards, UpNext::key).first
                                val rowScroll = rememberLazyListState()
                                SideEffect { if (chevron == null) rowScrollStates[section] = rowScroll else rowScrollStates.remove(section) }
                                val hiddenInRow = remember(home.visitId, section, hideScrolledMode, openingRows) { mutableSetOf<String>() }
                                val nextRowIndex = remember(home.visitId, section, hideScrolledMode, openingRows, cards.size, homePresses, toTop) { intArrayOf(0) }
                                val previewRowHint = remember(home.visitId, section, hideScrolledMode, openingRows, cards.size, homePresses, toTop) { intArrayOf(0) }
                                var previewRowHidden by remember(home.visitId, section, hideScrolledMode, openingRows) { mutableStateOf(emptySet<String>()) }
                                val cardIndexByKey = remember(cards) { cards.withIndex().associate { it.value.key to it.index } }
                                var pendingHorizontalHide by remember(home.visitId, section, hideScrolledMode, openingRows) {
                                    mutableStateOf<PendingLazyScrollAnchor?>(null)
                                }
                                fun cardBounds(layoutInfo: LazyListLayoutInfo): (UpNext) -> Pair<Float, Float>? {
                                    val visible = layoutInfo.visibleItemsInfo
                                    if (visible.isEmpty()) return { null }
                                    val viewportStart = layoutInfo.viewportStartOffset
                                    val firstIndex = visible.first().index
                                    val visibleByKey = visible.associateBy { it.key }
                                    return { card ->
                                        val info = visibleByKey[card.key]
                                        if (info != null) {
                                            (info.offset - viewportStart).toFloat() to (info.offset + info.size - viewportStart).toFloat()
                                        } else {
                                            val cardIndex = cardIndexByKey[card.key]
                                            if (cardIndex != null && cardIndex < firstIndex) -2f to -1f else null
                                        }
                                    }
                                }
                                LaunchedEffect(cards, pendingHorizontalHide) {
                                    val pending = pendingHorizontalHide ?: return@LaunchedEffect
                                    if (cards.any { it.key in pending.hiddenKeys }) return@LaunchedEffect
                                    withFrameNanos {}
                                    val newIndex = cardIndexByKey[pending.anchorKey] ?: -1
                                    if (newIndex >= 0) {
                                        if (pending.anchorOffsetBefore <= 0) {
                                            rowScroll.scrollToItem(newIndex, -pending.anchorOffsetBefore)
                                        } else {
                                            rowScroll.scrollToItem(newIndex, 0)
                                            rowScroll.scrollBy(-pending.anchorOffsetBefore.toFloat())
                                        }
                                        withFrameNanos {}
                                    }
                                    val bounds = cardBounds(rowScroll.layoutInfo)
                                    val preview = tv.tellypad.core.VideoScrolling.partiallyScrolledOff(
                                        cards = cards,
                                        hintIndex = 0,
                                        keepKey = selection.key,
                                        laterKeys = laterKeys,
                                        boundsPx = bounds,
                                    )
                                    previewRowHint[0] = preview.nextHintIndex
                                    previewRowHidden = preview.keys
                                    nextRowIndex[0] = 0
                                    pendingHorizontalHide = null
                                }
                                LaunchedEffect(laterKeys) {
                                    nextRowIndex[0] = 0
                                    if (previewRowHidden.isNotEmpty()) {
                                        previewRowHidden = previewRowHidden.filterTo(HashSet()) { key ->
                                            val card = cards.firstOrNull { it.key == key }
                                            card != null && tv.tellypad.core.VideoScrolling.isHideable(card, laterKeys)
                                        }
                                    }
                                }
                                val onRowScrolled: ((LazyListLayoutInfo, Boolean) -> Unit)? = if (hideScrolledVideos && !openingRows) {
                                    { layoutInfo, isScrolling ->
                                        val pending = pendingHorizontalHide
                                        if (pending != null) {
                                            val currentAnchor = selection.key?.takeIf { k -> k !in pending.hiddenKeys && cardIndexByKey[k] != null }
                                                ?: layoutInfo.visibleItemsInfo.firstOrNull { it.key !in pending.hiddenKeys }?.key as? String
                                            val currentInfo = currentAnchor?.let { key -> layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } }
                                            if (currentAnchor != null && currentInfo != null &&
                                                (currentAnchor != pending.anchorKey || currentInfo.offset != pending.anchorOffsetBefore)
                                            ) {
                                                pendingHorizontalHide = pending.copy(anchorKey = currentAnchor, anchorOffsetBefore = currentInfo.offset)
                                            }
                                        }
                                        val isScrolled = rowScroll.firstVisibleItemIndex > 0 || rowScroll.firstVisibleItemScrollOffset > 0
                                        val bounds = cardBounds(layoutInfo)
                                        val nextPreview = if (isScrolled) {
                                            val preview = tv.tellypad.core.VideoScrolling.partiallyScrolledOff(
                                                cards = cards,
                                                hintIndex = previewRowHint[0],
                                                keepKey = if (hideScrolledRightAway) selection.key else null,
                                                laterKeys = laterKeys,
                                                boundsPx = bounds,
                                            )
                                            previewRowHint[0] = preview.nextHintIndex
                                            preview.keys
                                        } else {
                                            previewRowHint[0] = 0
                                            emptySet()
                                        }
                                        if (previewRowHidden != nextPreview) previewRowHidden = nextPreview
                                        if (isScrolled && (!hideScrolledRightAway || (!isScrolling && pendingHorizontalHide == null))) {
                                            val result = tv.tellypad.core.VideoScrolling.scrolledOffScreen(
                                                cards = cards,
                                                startIndex = nextRowIndex[0],
                                                alreadyHidden = if (hideScrolledRightAway) hiddenInRow else markedHidden.keys,
                                                keepKey = if (hideScrolledRightAway) selection.key else null,
                                                laterKeys = laterKeys,
                                            ) { card ->
                                                bounds(card)?.second
                                            }
                                            nextRowIndex[0] = result.nextIndex
                                            if (result.toHide.isNotEmpty()) {
                                                if (hideScrolledRightAway) {
                                                    val hideKeys = result.toHide.mapTo(HashSet()) { it.key }
                                                    hiddenInRow += hideKeys
                                                    val focusAnchor = selection.key?.takeIf { k ->
                                                        (cardIndexByKey[k] ?: -1) >= result.nextIndex
                                                    } ?: cards.getOrNull(result.nextIndex)?.key
                                                    val anchorInfo = focusAnchor?.let { key -> layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } }
                                                    if (focusAnchor != null && anchorInfo != null) {
                                                        pendingHorizontalHide = PendingLazyScrollAnchor(
                                                            hiddenKeys = hideKeys,
                                                            anchorKey = focusAnchor,
                                                            anchorOffsetBefore = anchorInfo.offset,
                                                        )
                                                    }
                                                } else {
                                                    result.toHide.forEach { markedHidden[it.key] = true }
                                                }
                                                val videoIds = result.toHide.mapNotNull { (it as? UpNext.Upload)?.update?.video?.id }
                                                val recs = result.toHide.mapNotNull { (it as? UpNext.Recommendation)?.title }
                                                actions.hideVideos(videoIds, recs, deferInView = !hideScrolledRightAway)
                                            }
                                        }
                                    }
                                } else {
                                    null
                                }
                                CardRow(
                                    cards = cards,
                                    keyOf = UpNext::key,
                                    margin = horizontalMargin,
                                    chevron = chevron?.let { { it(rowName) } },
                                    onOpenPage = openThisPage,
                                    onScrollChanged = onRowScrolled,
                                    isMarkedHidden = if (hideScrolledVideos && !openingRows) ({ !isWatchedCard(it) && (it.key in markedHidden || it.key in previewRowHidden) }) else null,
                                    listState = rowScroll,
                                    onItemDisposed = placed::remove,
                                    preloadAhead = if (openingRows) 0 else cardsInRow,
                                    artUrlOf = ::upNextArtUrl,
                                ) { index, card ->
                                    upNextCard(section, rowName, card, upFromFirstRow(index.coerceAtMost(1)).then(tile(card.key)))
                                }
                            }
                        } } }
                    } }
                }
            } }
        }
        // What changes as a page opens is read only in here, as drawing Home again takes long enough to see.
        CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
            val shown = pages.drawn
            if (home != null && shown != null && shown in withPages) key(shown) {
                val rowName = when (shown) {
                    HomeSection.CONTINUE_WATCHING -> stringResource(R.string.continue_watching)
                    HomeSection.DOCK -> stringResource(R.string.apps)
                    else -> stringResource(shown.kindName)
                }
                var pageAnchorKey by remember(home.visitId, shown, pages.opened, hideScrolledMode) {
                    mutableStateOf<String?>(null)
                }
                val lines = remember(sectionKeys, appLines, perLine, pageAnchorKey) {
                    TileLines(
                        if (shown == HomeSection.DOCK) {
                            appLines
                        } else {
                            tv.tellypad.core.VideoScrolling.gridRows(
                                cards = sectionKeys.getValue(shown).second,
                                perLine = perLine,
                                anchorKey = pageAnchorKey,
                            ) { it }
                        },
                    )
                }
                val pageCards = if (shown == HomeSection.DOCK || shown == HomeSection.CONTINUE_WATCHING) {
                    emptyList()
                } else {
                    splitRowFor(shown, kindRows[shown].orEmpty(), UpNext::key).second
                }
                val pageScroll = rememberScrollState()
                val hiddenOnPage = remember(home.visitId, shown, pages.opened, hideScrolledMode) { mutableSetOf<String>() }
                val nextPageIndex = remember(home.visitId, shown, pages.opened, hideScrolledMode, pageCards.size) { intArrayOf(0) }
                val previewPageHint = remember(home.visitId, shown, pages.opened, hideScrolledMode, pageCards.size) { intArrayOf(0) }
                var previewPageHidden by remember(home.visitId, shown, pages.opened, hideScrolledMode) { mutableStateOf(emptySet<String>()) }
                val pageCardCoords = remember(shown) { mutableMapOf<String, LayoutCoordinates>() }
                var pageViewport by remember(shown) { mutableStateOf<LayoutCoordinates?>(null) }
                var pendingVerticalHide by remember(home.visitId, shown, pages.opened, hideScrolledMode) {
                    mutableStateOf<PendingScrollAnchor?>(null)
                }
                LaunchedEffect(pages.inFront()) {
                    if (pages.inFront() != shown) {
                        pendingVerticalHide = null
                        pageAnchorKey = null
                        previewPageHint[0] = 0
                        previewPageHidden = emptySet()
                    }
                }
                LaunchedEffect(pageCards, pendingVerticalHide) {
                    val pending = pendingVerticalHide ?: return@LaunchedEffect
                    if (pageCards.any { it.key in pending.hiddenKeys }) return@LaunchedEffect
                    withFrameNanos {}
                    val viewport = pageViewport?.takeIf { it.isAttached }
                    val anchorCoords = pageCardCoords[pending.anchorKey]?.takeIf { it.isAttached }
                    if (viewport != null && anchorCoords != null) {
                        val anchorContentYAfter = viewport.localBoundingBoxOf(anchorCoords, clipBounds = false).top + pageScroll.value
                        val target = tv.tellypad.core.VideoScrolling.scrollTargetPx(
                            scrollBefore = pending.scrollBefore,
                            scrollNow = pageScroll.value,
                            maxScrollNow = pageScroll.maxValue,
                            anchorPosBefore = pending.anchorContentPosBefore,
                            anchorPosAfter = anchorContentYAfter,
                        )
                        if (target != pageScroll.value) {
                            pageScroll.scrollTo(target)
                            withFrameNanos {}
                        }
                    }
                    if (viewport != null) {
                        val preview = tv.tellypad.core.VideoScrolling.partiallyScrolledOff(
                            cards = pageCards,
                            hintIndex = 0,
                            keepKey = selection.key,
                            laterKeys = laterKeys,
                        ) { card ->
                            val coords = pageCardCoords[card.key]?.takeIf { it.isAttached } ?: return@partiallyScrolledOff null
                            val box = viewport.localBoundingBoxOf(coords, clipBounds = false)
                            box.top to box.bottom
                        }
                        previewPageHint[0] = preview.nextHintIndex
                        previewPageHidden = preview.keys
                    } else {
                        previewPageHint[0] = 0
                        previewPageHidden = emptySet()
                    }
                    nextPageIndex[0] = 0
                    pendingVerticalHide = null
                }
                LaunchedEffect(laterKeys) {
                    nextPageIndex[0] = 0
                    if (previewPageHidden.isNotEmpty()) {
                        previewPageHidden = previewPageHidden.filterTo(HashSet()) { key ->
                            val card = pageCards.firstOrNull { it.key == key }
                            card != null && tv.tellypad.core.VideoScrolling.isHideable(card, laterKeys)
                        }
                    }
                }
                val onPageScrolled: ((LayoutCoordinates, Int, Boolean) -> Unit)? = if (hideScrolledVideos && pageCards.isNotEmpty()) {
                    { viewport, scrollY, isScrolling ->
                        pageViewport = viewport
                        if (pages.inFront() == shown) {
                            val nextPreview = if (scrollY > 0) {
                                val preview = tv.tellypad.core.VideoScrolling.partiallyScrolledOff(
                                    cards = pageCards,
                                    hintIndex = previewPageHint[0],
                                    keepKey = if (hideScrolledRightAway) selection.key else null,
                                    laterKeys = laterKeys,
                                ) { card ->
                                    val coords = pageCardCoords[card.key]?.takeIf { it.isAttached } ?: return@partiallyScrolledOff null
                                    val box = viewport.localBoundingBoxOf(coords, clipBounds = false)
                                    box.top to box.bottom
                                }
                                previewPageHint[0] = preview.nextHintIndex
                                preview.keys
                            } else {
                                previewPageHint[0] = 0
                                emptySet()
                            }
                            if (previewPageHidden != nextPreview) previewPageHidden = nextPreview
                            if (scrollY > 0 && (!hideScrolledRightAway || (!isScrolling && pendingVerticalHide == null))) {
                                val result = tv.tellypad.core.VideoScrolling.scrolledOffScreen(
                                    cards = pageCards,
                                    startIndex = nextPageIndex[0],
                                    alreadyHidden = if (hideScrolledRightAway) hiddenOnPage else markedHidden.keys,
                                    keepKey = if (hideScrolledRightAway) selection.key else null,
                                    laterKeys = laterKeys,
                                ) { card ->
                                    val coords = pageCardCoords[card.key]?.takeIf { it.isAttached } ?: return@scrolledOffScreen null
                                    viewport.localBoundingBoxOf(coords, clipBounds = false).bottom
                                }
                                nextPageIndex[0] = result.nextIndex
                                if (result.toHide.isNotEmpty()) {
                                    if (hideScrolledRightAway) {
                                        val hideKeys = result.toHide.mapTo(HashSet()) { it.key }
                                        hiddenOnPage += hideKeys
                                        // Anchor at the start of the row containing result.nextIndex so a
                                        // partially visible row never splits mid-row into column 0.
                                        val nextAnchor = tv.tellypad.core.VideoScrolling.gridRowStartKey(
                                            cards = pageCards,
                                            index = result.nextIndex,
                                            perLine = perLine,
                                            anchorKey = pageAnchorKey,
                                            keyOf = UpNext::key,
                                        )
                                        val focusAnchor = selection.key?.takeIf { k ->
                                            pageCards.indexOfFirst { it.key == k } >= result.nextIndex
                                        } ?: nextAnchor
                                        val anchorCoords = focusAnchor?.let { pageCardCoords[it]?.takeIf { c -> c.isAttached } }
                                        if (nextAnchor != null) pageAnchorKey = nextAnchor
                                        if (focusAnchor != null && anchorCoords != null) {
                                            val anchorContentYBefore = viewport.localBoundingBoxOf(anchorCoords, clipBounds = false).top + scrollY
                                            pendingVerticalHide = PendingScrollAnchor(
                                                hiddenKeys = hideKeys,
                                                anchorKey = focusAnchor,
                                                anchorContentPosBefore = anchorContentYBefore,
                                                scrollBefore = scrollY,
                                            )
                                        }
                                    } else {
                                        result.toHide.forEach { markedHidden[it.key] = true }
                                    }
                                    val videoIds = result.toHide.mapNotNull { (it as? UpNext.Upload)?.update?.video?.id }
                                    val recs = result.toHide.mapNotNull { (it as? UpNext.Recommendation)?.title }
                                    actions.hideVideos(videoIds, recs, deferInView = !hideScrolledRightAway)
                                }
                            }
                        }
                    }
                } else {
                    null
                }
                InFront({ pages.inFront() == shown }, Modifier.fillMaxSize().graphicsLayer { translationX = (1 - slide.value) * size.width }) {
                    RowPage(
                        rowName,
                        isTv,
                        isAway = { slide.value == 0f && pages.inFront() == null },
                        backIsNext = { atEdge.value != null },
                        onBack = ::closePage,
                        onScrollChanged = onPageScrolled,
                        scroll = pageScroll,
                    ) {
                        when (shown) {
                            HomeSection.DOCK -> appGrid(lines) { Modifier }
                            HomeSection.CONTINUE_WATCHING -> CardGrid(splitRow(home.watching).second, WatchItem::key, horizontalMargin, perLine, pages) {
                                watchCard(it, tile(it.key, lines))
                            }
                            else -> CardGrid(
                                cards = pageCards,
                                keyOf = UpNext::key,
                                margin = horizontalMargin,
                                perLine = perLine,
                                pages = pages,
                                anchorKey = pageAnchorKey,
                                onCardPlaced = if (hideScrolledVideos) ({ k, c -> pageCardCoords[k] = c }) else null,
                                isMarkedHidden = if (hideScrolledVideos) ({ !isWatchedCard(it) && (it.key in markedHidden || it.key in previewPageHidden) }) else null,
                            ) {
                                upNextCard(shown, rowName, it, tile(it.key, lines))
                            }
                        }
                    }
                }
                val view = LocalView.current
                LaunchedEffect(lines) {
                    if (pages.isReady) return@LaunchedEffect
                    while (pages.linesDrawn < lines.lines.size) {
                        withFrameNanos {}
                        // Nothing is waiting for it until it's opened, so Home's scrolling comes first.
                        snapshotFlow { pages.isOpening || !scroll.isScrollInProgress }.first { it }
                        // What's selected shows as soon as it's there, and moves once there's everywhere to go.
                        if (pages.isOpening && atEdge.value in homeKeys) selectFirstOn(shown)
                        pages.linesDrawn++
                    }
                    // The last line has been placed by the one after next.
                    repeat(2) { withFrameNanos {} }
                    val wasOpening = pages.isOpening
                    pages.linesDrawn = RowPages.ALL
                    if (wasOpening) {
                        selectFirstOn(shown)
                        pages.takeKept().forEach { view.dispatchKeyEvent(it) }
                    }
                }
            }
        }
        if (!showProfileCycleOverlay) {
        when (val about = menuFor) {
            ProfileMenu -> if (showProfileSwitcher) {
                val activeProfile = resolvedActiveProfile
                ProfileDropdownMenu(
                    profiles = userProfiles,
                    activeProfileId = activeProfile.id,
                    onSelect = { profile ->
                        menuFor = null
                        if (profile.id != activeProfile.id) {
                            actions.switchUserProfile(profile.id)
                        }
                    },
                    onManage = {
                        menuFor = null
                        actions.openProfiles()
                    },
                    onDismiss = { menuFor = null },
                )
            }
            SettingsMenu -> {
                // As it was when the menu opened: a choice added later would move the others.
                val offersUpdate = remember { updateAvailable }
                val shortcuts = remember { tvSettings }
                SectionedSideMenu(
                    stringResource(R.string.settings),
                    listOf(
                        MenuSection(
                            stringResource(R.string.settings_section_tellypad),
                            listOfNotNull(
                                MenuItem(stringResource(R.string.tellypad_settings), icon = R.drawable.ic_tune) {
                                    menuFor = null
                                    actions.openSettings()
                                },
                                if (offersUpdate) MenuItem(
                                    stringResource(R.string.update_available),
                                    icon = R.drawable.ic_update,
                                    accent = true,
                                ) {
                                    menuFor = null
                                    actions.openUpdate()
                                } else null,
                            ),
                        ),
                        MenuSection(
                            stringResource(R.string.settings_section_tv),
                            shortcuts.map { shortcut ->
                                MenuItem(stringResource(shortcut.label), icon = shortcut.icon()) {
                                    menuFor = null
                                    actions.openTvSetting(shortcut.setting)
                                }
                            } + MenuItem(stringResource(R.string.all_tv_settings), icon = R.drawable.ic_settings) {
                                menuFor = null
                                actions.openTvSettings()
                            },
                        ),
                    ),
                    onDismiss = { menuFor = null },
                )
            }
            is TvApp -> if (home != null) AppMenu(
                about,
                home.apps,
                regions[about.packageName].orEmpty(),
                profiles,
                tellyportInstalled,
                sharedCatalogPackages,
                actions,
                onPickRegion = { menuFor = RegionPicker(about) },
                close = { menuFor = null },
            )
            is RegionPicker -> RegionPickerMenu(
                about.app,
                regions[about.app.packageName].orEmpty(),
                profiles,
                actions,
                onBack = { menuFor = about.app },
                close = { menuFor = null },
            )
            is ProfilePicker -> if (otherUserProfiles.isNotEmpty()) {
                MoveToProfileMenu(
                    profiles = otherUserProfiles,
                    onPick = { target ->
                        menuFor = null
                        about.onPick(target)
                    },
                    onBack = { menuFor = about.parent },
                )
            } else {
                menuFor = about.parent
            }
            is WatchItem -> SideMenu(
                about.title,
                buildList {
                    val watchLaterItem = WatchLater.from(about)
                    if (watchLaterItem.key in laterKeys) {
                        add(
                            MenuItem(stringResource(R.string.remove_from_watch_later)) {
                                menuFor = null
                                unsaveWatchLater(watchLaterItem)
                            },
                        )
                    } else {
                        add(
                            MenuItem(stringResource(R.string.watch_later)) {
                                menuFor = null
                                saveWatchLater(watchLaterItem)
                            },
                        )
                    }
                    val itemRegions = regions[about.packageName].orEmpty()
                    if (itemRegions.size > 1) {
                        itemRegions.forEach { region ->
                            val label = region.menuLabel() ?: region.name
                            add(
                                MenuItem(stringResource(R.string.open_in_region_name, label)) {
                                    menuFor = null
                                    actions.resumeInRegion(about, region.profileId)
                                },
                            )
                        }
                    }
                    about.channel?.trim()?.ifEmpty { null }?.let { channelName ->
                        add(
                            MenuItem(stringResource(R.string.open_app_name, channelName)) {
                                menuFor = null
                                actions.openChannel(about)
                            },
                        )
                    }
                    appsByPackage[about.packageName]?.let { targetApp ->
                        add(
                            MenuItem(stringResource(R.string.open_app_name, targetApp.label)) {
                                menuFor = null
                                actions.open(targetApp)
                            },
                        )
                    }
                    if (canFollowFromHome && !tv.tellypad.core.YouTubeVideos.isYouTubePackage(about.packageName)) {
                        add(
                            MenuItem(stringResource(R.string.follow_series)) {
                                menuFor = null
                                actions.followWatching(about)
                            },
                        )
                    }
                    if (canFollowYouTubeChannel && tv.tellypad.core.YouTubeVideos.isYouTubePackage(about.packageName)) {
                        add(
                            MenuItem(stringResource(R.string.follow_channel)) {
                                menuFor = null
                                actions.followYouTubeChannel(about)
                            },
                        )
                    }
                    if (otherUserProfiles.isNotEmpty()) {
                        add(
                            MenuItem(stringResource(R.string.move_to_profile), submenu = true) {
                                menuFor = ProfilePicker(about) { target ->
                                    actions.moveWatchingToProfile(about, target)
                                }
                            },
                        )
                    }
                    add(
                        MenuItem(stringResource(R.string.remove)) {
                            menuFor = null
                            actions.hide(about)
                        },
                    )
                },
                onDismiss = { menuFor = null },
            )
            is FollowedUpdate -> SideMenu(
                about.series.name,
                buildList {
                    val watchLaterItem = WatchLater.from(about)
                    if (watchLaterItem.key in laterKeys) {
                        add(
                            MenuItem(stringResource(R.string.remove_from_watch_later)) {
                                menuFor = null
                                unsaveWatchLater(watchLaterItem)
                            },
                        )
                    } else {
                        add(
                            MenuItem(stringResource(R.string.watch_later)) {
                                menuFor = null
                                saveWatchLater(watchLaterItem)
                            },
                        )
                    }
                    about.series.packageName?.let(appsByPackage::get)?.let { targetApp ->
                        add(
                            MenuItem(stringResource(R.string.open_app_name, targetApp.label)) {
                                menuFor = null
                                actions.open(targetApp)
                            },
                        )
                    }
                    if (otherUserProfiles.isNotEmpty()) {
                        add(
                            MenuItem(stringResource(R.string.move_to_profile), submenu = true) {
                                menuFor = ProfilePicker(about) { target ->
                                    actions.moveFollowedSeriesToProfile(about.series, target)
                                }
                            },
                        )
                    }
                    add(
                        MenuItem(stringResource(R.string.unfollow)) {
                            menuFor = null
                            actions.unfollow(about.series)
                        },
                    )
                },
                onDismiss = { menuFor = null },
            )
            is tv.tellypad.core.FollowedYouTubeUpdate -> {
                val youtubeApp = appsByPackage.values.firstOrNull { tv.tellypad.core.YouTubeVideos.isYouTubePackage(it.packageName) }
                val uploadKey = UpNext.Upload(about).key
                val isMarkedHidden = uploadKey in markedHidden && about.video.id !in watchedUploadIds
                SideMenu(
                    about.video.title,
                    buildList {
                        val watchLaterItem = WatchLater.from(about.toYouTubeVideo())
                        if (watchLaterItem.key in laterKeys) {
                            add(
                                MenuItem(stringResource(R.string.remove_from_watch_later)) {
                                    menuFor = null
                                    unsaveWatchLater(watchLaterItem)
                                },
                            )
                        } else {
                            add(
                                MenuItem(stringResource(R.string.watch_later)) {
                                    menuFor = null
                                    if (isMarkedHidden) {
                                        markedHidden.remove(uploadKey)
                                        actions.unhideYouTubeVideo(about.video.id)
                                    }
                                    saveWatchLater(watchLaterItem)
                                },
                            )
                        }
                        about.channel.name.trim().ifEmpty { null }?.let { channelName ->
                            add(
                                MenuItem(stringResource(R.string.open_app_name, channelName)) {
                                    menuFor = null
                                    actions.openYouTubeChannel(about.channel)
                                },
                            )
                        }
                        youtubeApp?.let { targetApp ->
                            add(
                                MenuItem(stringResource(R.string.open_app_name, targetApp.label)) {
                                    menuFor = null
                                    actions.open(targetApp)
                                },
                            )
                        }
                        if (otherUserProfiles.isNotEmpty()) {
                            add(
                                MenuItem(stringResource(R.string.move_to_profile), submenu = true) {
                                    menuFor = ProfilePicker(about) { target ->
                                        actions.moveFollowedYouTubeChannelToProfile(about.channel, target)
                                    }
                                },
                            )
                        }
                        add(
                            MenuItem(stringResource(R.string.unfollow_name, about.channel.name)) {
                                menuFor = null
                                actions.unfollowYouTubeChannel(about.channel)
                            },
                        )
                        if (isMarkedHidden) {
                            add(
                                MenuItem(stringResource(R.string.unhide)) {
                                    menuFor = null
                                    markedHidden.remove(uploadKey)
                                    actions.unhideYouTubeVideo(about.video.id)
                                },
                            )
                        } else {
                            add(
                                MenuItem(stringResource(R.string.hide)) {
                                    menuFor = null
                                    actions.hideYouTubeVideo(about.video.id)
                                },
                            )
                        }
                    },
                    onDismiss = { menuFor = null },
                )
            }
            is FollowedGame -> SideMenu(
                about.event.title(gameTitleStyle).name,
                buildList {
                    if (otherUserProfiles.isNotEmpty()) {
                        add(
                            MenuItem(stringResource(R.string.move_to_profile), submenu = true) {
                                menuFor = ProfilePicker(about) { target ->
                                    actions.moveFollowedSportToProfile(about.followed, target)
                                }
                            },
                        )
                    }
                    add(
                        MenuItem(stringResource(R.string.unfollow_name, about.followed.label)) {
                            menuFor = null
                            actions.unfollowSport(about.followed)
                        },
                    )
                },
                onDismiss = { menuFor = null },
            )
            is tv.tellypad.core.LiveChannel -> SideMenu(
                about.nowPlaying ?: about.name,
                listOf(
                    MenuItem(stringResource(R.string.watch), subtitle = about.label) {
                        menuFor = null
                        actions.openLiveChannel(about)
                    },
                    MenuItem(stringResource(R.string.live_tv)) {
                        menuFor = null
                        actions.openLiveTv()
                    },
                ),
                onDismiss = { menuFor = null },
            )
            is RecommendedTitle -> {
                val itemRegions = regions[about.packageName].orEmpty()
                val recKey = UpNext.Recommendation(about).key
                val isMarkedHidden = recKey in markedHidden && about.key !in watchedRecommendationKeys
                SideMenu(
                    about.title,
                    buildList {
                        val watchLaterItem = WatchLater.from(about)
                        if (watchLaterItem.key in laterKeys) {
                            add(
                                MenuItem(stringResource(R.string.remove_from_watch_later)) {
                                    menuFor = null
                                    unsaveWatchLater(watchLaterItem)
                                },
                            )
                        } else {
                            add(
                                MenuItem(stringResource(R.string.watch_later)) {
                                    menuFor = null
                                    if (isMarkedHidden) {
                                        markedHidden.remove(recKey)
                                        actions.unhideRecommendation(about)
                                    }
                                    saveWatchLater(watchLaterItem)
                                },
                            )
                        }
                        if (itemRegions.size > 1) {
                            itemRegions.forEach { region ->
                                val label = region.menuLabel() ?: region.name
                                add(
                                    MenuItem(stringResource(R.string.open_in_region_name, label)) {
                                        menuFor = null
                                        actions.openRecommendationInRegion(about, region.profileId)
                                    },
                                )
                            }
                        }
                        appsByPackage[about.packageName]?.let { targetApp ->
                            add(
                                MenuItem(stringResource(R.string.open_app_name, targetApp.label)) {
                                    menuFor = null
                                    actions.open(targetApp)
                                },
                            )
                        }
                        if (about.tmdbId?.let { tv.tellypad.core.Following.canFollow(it) } == true) {
                            add(
                                MenuItem(stringResource(R.string.follow_series)) {
                                    menuFor = null
                                    actions.followRecommendation(about)
                                },
                            )
                        }
                        if (otherUserProfiles.isNotEmpty()) {
                            add(
                                MenuItem(stringResource(R.string.move_to_profile), submenu = true) {
                                    menuFor = ProfilePicker(about) { target ->
                                        actions.moveRecommendationToProfile(about, target)
                                    }
                                },
                            )
                        }
                        if (isMarkedHidden) {
                            add(
                                MenuItem(stringResource(R.string.unhide)) {
                                    menuFor = null
                                    markedHidden.remove(recKey)
                                    actions.unhideRecommendation(about)
                                },
                            )
                        } else {
                            add(
                                MenuItem(stringResource(R.string.hide)) {
                                    menuFor = null
                                    actions.hideRecommendation(about)
                                },
                            )
                        }
                    },
                    onDismiss = { menuFor = null },
                )
            }
            is LaterItem -> LaterMenu(
                about,
                regions = about.packageName?.let(regions::get).orEmpty(),
                app = about.packageName?.let(appsByPackage::get),
                otherUserProfiles = otherUserProfiles,
                actions = actions,
                isSaved = about.key !in home?.deferredLaterRemovalKeys.orEmpty(),
                onWatchLater = { saveWatchLater(about) },
                onRemoveFromWatchLater = { unsaveWatchLater(about) },
                close = { menuFor = null },
            )
            null -> if (audioOverlay.visible) {
                AudioMenu(audioOverlay, actions)
            }
        }
        }
        if (showProfileCycleOverlay) {
            ProfileCycleOverlay(
                profiles = userProfiles,
                targetProfileId = cyclingProfileId,
                onCommit = onCommitProfileCycle,
                onDismiss = onCancelProfileCycle,
            )
        }
    }
    }
}

@Composable
private fun AudioMenu(
    state: AudioOverlayState,
    actions: HomeActions,
) {
    // Hold row order steady while the overlay is open so connecting or disconnecting updates in place,
    // including devices discovered after the initial cached snapshot.
    val pinnedAddresses = remember { mutableListOf<String>() }
    val orderedDevices = remember(state.devices) {
        BluetoothAudio.preserveOrder(pinnedAddresses, state.devices).also { ordered ->
            val seen = pinnedAddresses.toHashSet()
            ordered.forEach { if (seen.add(it.address)) pinnedAddresses += it.address }
        }
    }
    val deviceSection = when {
        state.needsPermission -> MenuSection(
            heading = stringResource(R.string.paired_devices),
            items = listOf(
                MenuItem(
                    label = stringResource(R.string.allow_nearby_devices),
                    icon = R.drawable.ic_headset,
                    accent = true,
                    subtitle = stringResource(R.string.allow_nearby_devices_about),
                    onClick = actions::requestBluetoothPermission,
                ),
            ),
        )
        orderedDevices.isNotEmpty() -> MenuSection(
            heading = stringResource(R.string.paired_devices),
            items = orderedDevices.map { device ->
                MenuItem(
                    label = device.name,
                    icon = R.drawable.ic_headset,
                    accent = device.state == PairedBluetoothAudio.ConnectionState.CONNECTED,
                    subtitle = bluetoothDeviceSubtitle(device),
                    onClick = { actions.toggleBluetoothDevice(device) },
                )
            },
        )
        state.loading -> MenuSection(
            heading = stringResource(R.string.paired_devices),
            items = emptyList(),
            emptyNote = stringResource(R.string.checking_paired_devices),
        )
        else -> MenuSection(
            heading = stringResource(R.string.paired_devices),
            items = emptyList(),
            emptyNote = stringResource(R.string.no_paired_audio_devices),
        )
    }
    val moreSection = MenuSection(
        heading = null,
        items = listOf(
            MenuItem(stringResource(R.string.pair_new_device), icon = R.drawable.ic_headset) {
                actions.closeAudio()
                actions.openTvSetting(TvSetting.PAIR)
            },
            MenuItem(stringResource(R.string.tv_settings), icon = R.drawable.ic_settings) {
                actions.closeAudio()
                actions.openTvSettings()
            },
        ),
    )
    SectionedSideMenu(
        title = stringResource(R.string.bluetooth_audio),
        sections = listOf(deviceSection, moreSection),
        onDismiss = actions::closeAudio,
    )
}

@Composable
private fun bluetoothDeviceSubtitle(device: PairedBluetoothAudio): String = when (device.state) {
    PairedBluetoothAudio.ConnectionState.CONNECTED -> {
        val battery = device.validBatteryPercent
        if (battery != null) {
            stringResource(R.string.audio_connected_battery, battery)
        } else {
            stringResource(R.string.audio_connected)
        }
    }
    PairedBluetoothAudio.ConnectionState.CONNECTING -> stringResource(R.string.audio_connecting)
    PairedBluetoothAudio.ConnectionState.DISCONNECTING -> stringResource(R.string.audio_disconnecting)
    PairedBluetoothAudio.ConnectionState.DISCONNECTED -> stringResource(R.string.audio_not_connected)
}


/** Tiles in lines from top to bottom, and which of the [lines] each is in. */
private class TileLines(all: List<List<String>>) {
    val lines = all.filter { it.isNotEmpty() }
    val lineOf = lines.flatMapIndexed { index, line -> line.map { it to index } }.toMap()
}

private class Selection(var key: String? = null, var place: Int = 0)
private data class PendingScrollAnchor(
    val hiddenKeys: Set<String>,
    val anchorKey: String,
    val anchorContentPosBefore: Float,
    val scrollBefore: Int,
)
private data class PendingLazyScrollAnchor(
    val hiddenKeys: Set<String>,
    val anchorKey: String,
    val anchorOffsetBefore: Int,
)

private fun upNextArtUrl(card: UpNext): String? = when (card) {
    is UpNext.Episode -> card.update.series.art
    is UpNext.Upload -> card.update.video.thumbnail
    is UpNext.Recommendation -> card.title.art
    is UpNext.Later -> card.item.art
    is UpNext.Channel, is UpNext.Game, UpNext.LiveTv, is UpNext.Pick, is UpNext.SeeAll -> null
}
private data object SettingsMenu
private data object ProfileMenu

/** What the row for [HomeSection] is called, for one of [tv.tellypad.core.HomeLayout.KINDS]. */
internal val HomeSection.kindName: Int
    @StringRes get() = if (this == HomeSection.SPORTS) R.string.sports else UpNext.kind(this).row

private data class RegionPicker(val app: TvApp)
private data class ProfilePicker(val parent: Any, val onPick: (tv.tellypad.core.UserProfile) -> Unit)
private const val TOP_AUDIO_KEY = "top:audio"
private const val TOP_SETTINGS_KEY = "top:settings"
private const val TOP_PROFILE_KEY = "top:profile"
private const val MORE_APPS_KEY = "apps:more"
private const val TELLYPAD_SETTINGS_KEY = "tellypad:settings"
private const val TV_SETTINGS_KEY = "tellypad:tv-settings"

/** Alt+Tab-style centered overlay showing which household profile the cycle button will switch to after the dwell timer. */
@Composable
private fun ProfileCycleOverlay(
    profiles: List<tv.tellypad.core.UserProfile>,
    targetProfileId: String,
    onCommit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val bringIntoViewRequesters = remember(profiles) {
        profiles.associate { it.id to BringIntoViewRequester() }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(targetProfileId, bringIntoViewRequesters) {
        bringIntoViewRequesters[targetProfileId]?.bringIntoView()
    }
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(TellypadColors.Background.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .focusRequester(focus)
                .focusProperties { onExit = { cancelFocusChange() } }
                .onKeyEvent { event ->
                    when {
                        event.key in OkKeys -> {
                            if (event.type == KeyEventType.KeyUp) onCommit()
                            true
                        }
                        event.key == Key.Back || event.key == Key.Escape -> {
                            if (event.type == KeyEventType.KeyUp) onDismiss()
                            true
                        }
                        event.key == Key.DirectionUp ||
                            event.key == Key.DirectionDown ||
                            event.key == Key.DirectionLeft ||
                            event.key == Key.DirectionRight -> true
                        else -> false
                    }
                }
                .focusable()
                .background(TellypadColors.Panel, RoundedCornerShape(20.dp))
                .border(1.dp, TellypadColors.Surface, RoundedCornerShape(20.dp))
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.switch_profile),
                fontSize = TextSize.Title,
                fontWeight = FontWeight.Medium,
                color = TellypadColors.TextSecondary,
                modifier = Modifier.semantics { heading() },
            )
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                profiles.forEach { profile ->
                    val isTarget = profile.id == targetProfileId
                    val itemRequester = bringIntoViewRequesters[profile.id]
                    Column(
                        Modifier
                            .then(if (itemRequester != null) Modifier.bringIntoViewRequester(itemRequester) else Modifier)
                            .width(104.dp)
                            .graphicsLayer { alpha = if (isTarget) 1f else 0.5f }
                            .then(
                                if (isTarget) {
                                    Modifier
                                        .background(TellypadColors.Surface, RoundedCornerShape(14.dp))
                                        .border(2.dp, TellypadColors.Accent, RoundedCornerShape(14.dp))
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ProfileAvatar(
                            initial = profile.initial,
                            colorSlot = profile.colorSlot,
                            size = 48.dp,
                            fontSize = TextSize.Display,
                        )
                        Text(
                            profile.name,
                            fontSize = TextSize.Heading,
                            fontWeight = if (isTarget) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Compact top-right dropdown menu for switching household profiles without leaving Home. */
@Composable
private fun ProfileDropdownMenu(
    profiles: List<tv.tellypad.core.UserProfile>,
    activeProfileId: String,
    onSelect: (tv.tellypad.core.UserProfile) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(TellypadColors.Background.copy(alpha = 0.55f)),
        contentAlignment = Alignment.TopEnd,
    ) {
        Column(
            Modifier
                .padding(top = Overscan.Vertical + TopBarHeight + 8.dp, end = Overscan.Horizontal)
                .width(260.dp)
                .background(TellypadColors.Panel, RoundedCornerShape(16.dp))
                .border(1.dp, TellypadColors.Surface, RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.switch_profile),
                fontSize = TextSize.Title,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(bottom = 4.dp).semantics { heading() },
            )
            profiles.forEachIndexed { index, profile ->
                val isActive = profile.id == activeProfileId
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                        .selectable(TileCorner) { onSelect(profile) }
                        .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ProfileAvatar(
                        initial = profile.initial,
                        colorSlot = profile.colorSlot,
                        size = 28.dp,
                        fontSize = TextSize.Secondary,
                    )
                    Text(
                        profile.name,
                        fontSize = TextSize.Heading,
                        fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (isActive) {
                        Icon(
                            painterResource(R.drawable.ic_check),
                            contentDescription = stringResource(R.string.profile_active),
                            modifier = Modifier.size(16.dp),
                            tint = TellypadColors.Accent,
                        )
                    }
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .height(1.dp)
                    .background(TellypadColors.Surface),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(TileCorner, onClick = onManage)
                    .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_tune),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = TellypadColors.TextSecondary,
                )
                Text(
                    stringResource(R.string.manage_profiles),
                    fontSize = TextSize.Heading,
                    color = TellypadColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@androidx.annotation.DrawableRes
private fun QuickTvSetting.icon(): Int = when (this) {
    QuickTvSetting.NETWORK -> R.drawable.ic_wifi
    QuickTvSetting.DISPLAY_AND_SOUND, QuickTvSetting.DISPLAY -> R.drawable.ic_display
    QuickTvSetting.SOUND -> R.drawable.ic_volume
    QuickTvSetting.APPS -> R.drawable.ic_apps
}

internal fun List<Tellyport.Region>?.badgeLabel(style: tv.tellypad.core.RegionBadgeStyle): String? =
    this?.let { list ->
        tv.tellypad.core.formatRegionBadges(
            list.map { tv.tellypad.core.AppRegion(it.country, it.name, it.profileId, it.icon) },
            style,
        )
    }

internal fun List<Tellyport.Region>?.nameLabel(): String? =
    this?.map { it.name }?.distinct()?.joinToString(" · ")?.ifBlank { null }

internal fun Tellyport.Region.menuLabel(): String? =
    tv.tellypad.core.formatRegionMenuLabel(icon, country, name)

@Composable
private fun AppMenu(
    app: TvApp,
    home: HomeApps,
    appRegions: List<Tellyport.Region>,
    profiles: List<Tellyport.Region>,
    tellyportInstalled: Boolean,
    sharedCatalogPackages: Set<String>,
    actions: HomeActions,
    onPickRegion: () -> Unit,
    close: () -> Unit,
) {
    val place = home.dock.indexOf(app)
    val isHidden = app in home.hidden
    val isOwn = app.packageName == Home.LIVE_TV
    fun item(label: String, action: () -> Unit) = MenuItem(label) {
        close()
        action()
    }
    SideMenu(
        app.label,
        buildList {
            if (appRegions.size > 1) {
                appRegions.forEach { region ->
                    val label = region.menuLabel() ?: region.name
                    add(item(stringResource(R.string.open_in_region_name, label)) { actions.openInRegion(app, region.profileId) })
                }
            }
            if (!isOwn && isHidden) {
                add(item(stringResource(R.string.show_on_home)) { actions.setAppVisible(app, true) })
            }
            if (place < 0) {
                add(item(stringResource(R.string.add_to_dock)) { actions.addToDock(app) })
            } else {
                if (place > 0) add(item(stringResource(R.string.move_left)) { actions.moveInDock(app, -1) })
                if (place < home.dock.lastIndex) add(item(stringResource(R.string.move_right)) { actions.moveInDock(app, 1) })
                add(item(stringResource(R.string.remove_from_dock)) { actions.removeFromDock(app) })
            }
            val takesProfile = !isOwn && app.packageName !in Tellyport.PACKAGES
            if (takesProfile && profiles.isNotEmpty() && appRegions.size <= 1) {
                val current = appRegions.firstOrNull()?.menuLabel()
                val label = if (current == null) {
                    stringResource(R.string.set_region)
                } else {
                    "${stringResource(R.string.set_region)} ($current)"
                }
                add(MenuItem(label, onPickRegion))
            } else if (takesProfile && tellyportInstalled) {
                // Tellyport hasn't said what profiles it has, or the app has several to choose between.
                add(item(stringResource(R.string.tellyport_settings)) { actions.openTellyportSettings(app) })
            }
            if (!isOwn) {
                if (tv.tellypad.core.ServiceCatalog.canBrowse(app.packageName, sharedCatalogPackages)) {
                    add(item(stringResource(R.string.browse_catalog)) { actions.openCatalog(app) })
                }
                if (!isHidden) {
                    add(item(stringResource(R.string.hide_from_home)) { actions.setAppVisible(app, false) })
                }
                add(item(stringResource(R.string.app_info)) { actions.openAppInfo(app) })
                add(item(stringResource(R.string.play_store)) { actions.openPlayStore(app) })
            }
        },
        onDismiss = close,
    )
}

@Composable
private fun RegionPickerMenu(
    app: TvApp,
    appRegions: List<Tellyport.Region>,
    profiles: List<Tellyport.Region>,
    actions: HomeActions,
    onBack: () -> Unit,
    close: () -> Unit,
) {
    val activeIds = appRegions.mapNotNull { it.profileId }.toSet()
    SideMenu(
        stringResource(R.string.set_region),
        buildList {
            profiles.forEach { profile ->
                val selected = profile.profileId != null && profile.profileId in activeIds
                val display = profile.menuLabel() ?: profile.name
                val label = if (selected) "$display ✓" else display
                add(
                    MenuItem(label) {
                        close()
                        actions.setRegion(app, profile.profileId)
                    },
                )
            }
            val noneLabel = if (activeIds.isEmpty()) "${stringResource(R.string.none)} ✓" else stringResource(R.string.none)
            add(
                MenuItem(noneLabel) {
                    close()
                    actions.setRegion(app, null)
                },
            )
            add(
                MenuItem(stringResource(R.string.tellyport_settings)) {
                    close()
                    actions.openTellyportSettings(app)
                },
            )
        },
        onDismiss = onBack,
    )
}

@Composable
private fun SetupBanner(
    prompt: tv.tellypad.core.SetupPrompt,
    primaryRequester: FocusRequester,
    downTarget: () -> FocusRequester,
    actions: HomeActions,
) {
    val rebind = prompt == tv.tellypad.core.SetupPrompt.REBIND_BUTTONS
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Overscan.Horizontal)
            .padding(top = 12.dp)
            .background(TellypadColors.Surface, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(if (rebind) R.string.rebind_buttons_banner else R.string.setup_banner),
            fontSize = TextSize.Body,
            color = TellypadColors.Text,
            modifier = Modifier.weight(1f),
        )
        BannerButton(
            stringResource(if (rebind) R.string.fix else R.string.setup_action),
            Modifier.focusRequester(primaryRequester).focusProperties { down = downTarget() },
        ) {
            if (rebind) actions.openAccessibility() else actions.openSetup()
        }
        if (!rebind) {
            BannerButton(
                stringResource(R.string.dismiss),
                Modifier.focusProperties { down = downTarget() },
                onClick = actions::dismissSetup,
            )
        }
    }
}

@Composable
private fun BannerButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        label,
        fontSize = TextSize.Heading,
        fontWeight = FontWeight.Medium,
        color = TellypadColors.Text,
        modifier = modifier
            .selectable(TileCorner, onClick = onClick)
            .background(TellypadColors.SettingTile, RoundedCornerShape(TileCorner))
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun TileGrid(
    isTv: Boolean,
    columns: Int,
    horizontalMargin: androidx.compose.ui.unit.Dp,
    tiles: List<@Composable () -> Unit>,
) {
    if (isTv) {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = horizontalMargin),
            horizontalArrangement = Arrangement.spacedBy(TileGap),
            verticalArrangement = Arrangement.spacedBy(TileGap),
            maxItemsInEachRow = columns,
        ) {
            tiles.forEach { it() }
        }
    } else {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = horizontalMargin),
            verticalArrangement = Arrangement.spacedBy(TileGap),
        ) {
            tiles.chunked(columns).forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(TileGap),
                ) {
                    row.forEach { it() }
                }
            }
        }
    }
}

@Composable
fun SectionHeading(text: String) {
    Text(
        text,
        fontSize = TextSize.Heading,
        fontWeight = FontWeight.Medium,
        color = TellypadColors.TextSecondary,
        modifier = Modifier
            .padding(start = Overscan.Horizontal, top = SectionTop, bottom = 8.dp)
            .semantics { heading() },
    )
}
