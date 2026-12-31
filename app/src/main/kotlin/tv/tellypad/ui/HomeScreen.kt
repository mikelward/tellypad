package tv.tellypad.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
    fun unfollowSport(sport: FollowedSport) {}
    fun openRecommendation(item: RecommendedTitle) {}
    fun openRecommendationInRegion(item: RecommendedTitle, profileId: String?) = openRecommendation(item)
    fun followRecommendation(item: RecommendedTitle) {}
    fun hideRecommendation(item: RecommendedTitle) {}
    fun watchLater(item: LaterItem) {}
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
    recommendations: List<RecommendedTitle> = emptyList(),
    regionBadgeStyle: tv.tellypad.core.RegionBadgeStyle = tv.tellypad.core.RegionBadgeStyle.ICON,
    gameTitleStyle: GameTitleStyle = GameTitleStyle.AUTO,
    tvSettings: List<QuickTvSetting> = emptyList(),
    tellyportInstalled: Boolean = false,
    showAppLabels: Boolean = false,
    /** Rows move to the top of the screen when they're selected, and end in More, which opens the rest of them. */
    openingRows: Boolean = false,
    canFollowFromHome: Boolean = false,
    canFollowYouTubeChannel: Boolean = false,
    audioOverlay: AudioOverlayState = AudioOverlayState(),
    userProfiles: List<tv.tellypad.core.UserProfile> = emptyList(),
    activeUserProfile: tv.tellypad.core.UserProfile? = null,
) {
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
    // Settled once a visit's games are in, as the dice would move the rest if it came and went with them.
    val picksGames = remember(home?.visitId, followingGames.isEmpty()) { UpNext.gamesToPick(followingGames).size > 1 }
    val kindRows = remember(home, followingGames, recommendations, picksGames, openingRows) {
        home?.let {
            UpNext.rows(
                searchesTitles = it.searchesTitles,
                picksGames = picksGames,
                games = followingGames,
                episodes = it.following,
                uploads = it.youtubeUpdates,
                later = it.later,
                recommendations = recommendations,
                watchingIds = it.watchingIds,
                maxLater = if (openingRows) OpeningRows.MAX_LATER else WatchLater.MAX_UP_NEXT,
            )
        }.orEmpty()
    }
    // The rest of the apps are what the dock's More opens. Without a dock, they're a section as usual.
    val dockOpens = openingRows && showDock && HomeSection.APPS in visibleSections && home?.apps?.dock?.isNotEmpty() == true
    /** The keys of what's in each section, and of what its More opens. */
    val sectionKeys = remember(home, kindRows, visibleSections, gridApps, hiddenApps, showMoreApps, openingRows, dockOpens) {
        val apps = buildList {
            addAll(gridApps.map { it.packageName })
            if (hiddenApps.isNotEmpty()) {
                add(MORE_APPS_KEY)
                if (showMoreApps) addAll(hiddenApps.map { it.packageName })
            }
        }
        fun row(keys: List<String>) = if (openingRows) OpeningRows.split(keys) else keys to emptyList()
        visibleSections.associateWith { section ->
            when (section) {
                HomeSection.CONTINUE_WATCHING -> row(home?.watching.orEmpty().map { it.key })
                HomeSection.DOCK -> home?.apps?.dock.orEmpty().map { it.packageName } to if (dockOpens) apps else emptyList()
                HomeSection.APPS -> (if (dockOpens) emptyList() else apps) to emptyList()
                else -> row(kindRows[section].orEmpty().map { it.key })
            }
        }
    }
    /** The rows showing what their More opens: the one that's in use, and any above it until they're off the screen. */
    var openRows by remember { mutableStateOf(emptySet<HomeSection>()) }
    fun hasMore(section: HomeSection) = (section == HomeSection.DOCK && dockOpens) || sectionKeys[section]?.second?.isNotEmpty() == true
    fun isOpen(section: HomeSection) = section in openRows && hasMore(section)
    val all = remember(sectionKeys, openRows) {
        sectionKeys.flatMap { (section, keys) ->
            val (row, rest) = keys
            row + listOfNotNull(OpeningRows.moreKey(section).takeIf { hasMore(section) }) + if (isOpen(section)) rest else emptyList()
        }
    }
    val allIndex = remember(all) { all.withIndex().associate { it.value to it.index } }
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
    val scope = rememberCoroutineScope()
    val placed = remember { mutableMapOf<String, LayoutCoordinates>() }
    val restHeights = remember { mutableMapOf<HomeSection, Int>() }
    /** Closes every row but [keep], now that something in [section] is selected, or in the top bar if that's null. */
    fun closeRows(section: HomeSection?, keep: HomeSection? = null) {
        selection.closing?.cancel()
        val closing = openRows - setOfNotNull(keep)
        if (closing.isEmpty()) return
        val place = visibleSections.indexOf(section)
        val above = closing.filterTo(HashSet()) { visibleSections.indexOf(it) < place }
        // Nothing that's selected is below these, so nothing moves.
        openRows = openRows - (closing - above)
        if (above.isEmpty()) return
        selection.closing = scope.launch {
            // Those above go once they've scrolled off, with the page moved by as much, so it holds still.
            repeat(2) { withFrameNanos {} }
            snapshotFlow { scroll.isScrollInProgress }.first { !it }
            withFrameNanos {
                scroll.dispatchRawDelta(-above.sumOf { restHeights[it] ?: 0 }.toFloat())
                openRows = openRows - above
            }
        }
    }
    fun openRow(section: HomeSection) {
        openRows = openRows + section
        closeRows(section, keep = section)
    }
    fun onSelected(key: String) {
        selection.key = key
        selection.place = allIndex[key] ?: -1
        val section = sectionKeys.entries.firstOrNull { (section, keys) -> key == OpeningRows.moreKey(section) || key in keys.first || key in keys.second }?.key
        val isRow = section == null || key in sectionKeys.getValue(section).first
        selection.section = section
        if (!openingRows) return
        selection.openRow = section.takeUnless { isRow }
        if (section == null || isRow) closeRows(section) else openRow(section)
    }
    /** Selects the first of what More opens. */
    fun enterRow(section: HomeSection) {
        openRow(section)
        scope.launch {
            repeat(2) { withFrameNanos {} }
            sectionKeys[section]?.second?.firstOrNull()?.let(::select) ?: settings.requestFocus()
        }
    }
    LaunchedEffect(home, menuFor, audioOverlay.visible, hasFocus, showMoreApps, showProfileSwitcher) {
        if (home == null || menuFor != null || audioOverlay.visible || hasFocus) return@LaunchedEffect
        val key = selection.key.takeIf { it == TOP_SETTINGS_KEY || it == TOP_AUDIO_KEY || (it == TOP_PROFILE_KEY && showProfileSwitcher) || it in allIndex }
            ?: all.getOrNull(selection.place.coerceAtMost(all.lastIndex))
        select(key)
    }

    LaunchedEffect(openingRows) {
        if (openingRows) return@LaunchedEffect
        selection.closing?.cancel()
        selection.openRow = null
        openRows = emptySet()
    }

    BackHandler {
        val open = selection.openRow?.takeIf(::isOpen)
        // Selecting something in the row itself closes it.
        if (open != null) select(sectionKeys[open]?.first?.lastOrNull()) else toTop++
    }
    LaunchedEffect(homePresses, toTop) {
        if (home == null || homePresses + toTop == 0) return@LaunchedEffect
        menuFor = null
        if (audioOverlay.visible) actions.closeAudio()
        showMoreApps = false
        select(all.firstOrNull())
        scroll.animateScrollTo(0)
    }

    BoxWithConstraints(Modifier.fillMaxSize().onFocusChanged { hasFocus = it.hasFocus }) {
        val isTv = LocalContext.current.isTv
        val density = LocalDensity.current
        val horizontalMargin = Overscan.Horizontal
        val contentWidth = (maxWidth - horizontalMargin * 2).coerceAtLeast(1.dp)
        val contentWidthPx = with(density) { contentWidth.toPx().toInt() }.coerceAtLeast(1)
        val gapPx = with(density) { TileGap.roundToPx() }
        val dockTiles = if (dockOpens) home?.apps?.dock.orEmpty().size + 1 else Home.DOCK_SIZE
        val dockTileModifier = if (isTv) {
            // A full dock and its More are as wide as the grid.
            if (dockTiles <= Home.DOCK_SIZE) DockTile else GridTile
        } else {
            val places = maxOf(dockTiles, Home.DOCK_SIZE)
            val dockWidthPx = ((contentWidthPx - gapPx * (places - 1)) / places).coerceAtLeast(1)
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
        // As far as the margins, so that a row that's scrolled to More lines up with what's under it.
        val rowSpec = with(density) { remember(openingRows, horizontalMargin) { if (openingRows) KeepClearOfEdges(horizontalMargin.toPx()) else spec } }
        val pageSpec = remember(openingRows) { if (openingRows) ScreenfulsToTop(spec) else spec }
        val screen = with(density) { maxHeight.toPx() }
        val aboveSection = with(density) { (Overscan.Vertical - SectionTop).toPx() }
        val lastSectionHeight = maxHeight - Overscan.Vertical * 2 + SectionTop
        val belowSelected = with(density) { 44.dp.toPx() }
        val perLine = ((contentWidth + CardGap) / (CardWidth + CardGap)).toInt().coerceAtLeast(1)
        // Each line of tiles from top to bottom, for Up and Down to go to the one that's next, however short it is.
        val lines = remember(sectionKeys, openRows, gridApps, hiddenApps, showMoreApps, gridColumns, perLine) {
            val appLines = buildList {
                addAll(gridApps.map { it.packageName })
                if (hiddenApps.isNotEmpty()) add(MORE_APPS_KEY)
                add(TELLYPAD_SETTINGS_KEY)
                add(TV_SETTINGS_KEY)
            }.chunked(gridColumns) + if (showMoreApps) hiddenApps.map { it.packageName }.chunked(gridColumns) else emptyList()
            sectionKeys.flatMap { (section, keys) ->
                val (row, rest) = keys
                when {
                    section == HomeSection.APPS -> if (dockOpens) emptyList() else appLines
                    !isOpen(section) -> listOf(row)
                    section == HomeSection.DOCK -> listOf(row) + appLines
                    else -> listOf(row) + rest.chunked(perLine)
                }
            }.filter { it.isNotEmpty() }
        }
        val lineOf = remember(lines) { lines.flatMapIndexed { index, line -> line.map { it to index } }.toMap() }
        /** The last tile of each row that has More after it. */
        val beforeMore = remember(sectionKeys, dockOpens) { sectionKeys.filterKeys(::hasMore).values.mapNotNullTo(HashSet()) { it.first.lastOrNull() } }
        /** What's in [line] that's nearest to straight above or below [key]. */
        fun nearest(line: List<String>?, key: String): FocusRequester {
            fun middle(key: String) = placed[key]?.takeIf { it.isAttached }?.let { it.positionInRoot().x + it.size.width / 2 }
            val from = middle(key) ?: return FocusRequester.Default
            val to = line.orEmpty().filter { middle(it) != null }.minByOrNull { abs(middle(it)!! - from) }
            return if (to == null) FocusRequester.Default else requesterFor(to)
        }
        /** Goes after what changes where it leads, as the first of those wins. */
        fun tile(key: String): Modifier = Modifier
            .focusRequester(requesterFor(key))
            .onPlaced { placed[key] = it }
            .focusProperties {
                val line = lineOf[key] ?: return@focusProperties
                // Up from the first is to the top bar.
                if (line > 0) up = nearest(lines[line - 1], key)
                if (line < lines.lastIndex) down = nearest(lines[line + 1], key)
                // Left and Right stay in it, rather than go to a line that reaches further.
                if (key == lines[line].first()) left = FocusRequester.Cancel
                if (key == lines[line].last() && key !in beforeMore) right = FocusRequester.Cancel
            }
        CompositionLocalProvider(LocalBringIntoViewSpec provides pageSpec) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(vertical = Overscan.Vertical),
            ) {
                val voiceSearch = remember { FocusRequester() }
                Row(
                    Modifier.fillMaxWidth().height(TopBarHeight).padding(horizontal = horizontalMargin).onFocusChanged {
                        if (it.hasFocus) {
                            selection.section = null
                            selection.openRow = null
                            closeRows(null)
                        }
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val firstTile = if (home == null) FocusRequester.Default else requesterFor(all.firstOrNull())
                    val searchDown = if (setupPrompt != null) setupButton else firstTile
                    TopBarIconButton(
                        R.drawable.ic_mic,
                        stringResource(R.string.voice_search),
                        Modifier.focusRequester(voiceSearch).focusProperties {
                            down = searchDown
                            if (showProfileSwitcher) left = topProfile
                        },
                        onClick = actions::openVoiceSearch,
                    )
                    TopBarButton(
                        R.drawable.ic_search,
                        stringResource(searchHint(home?.searchesTitles == true)),
                        Modifier.width(330.dp).focusProperties { down = searchDown },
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
                            audio?.label(),
                            Modifier.weight(1f, fill = false).focusRequester(topAudio),
                            contentDescription = stringResource(R.string.headphones),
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
                            TopBarButton(
                                icon = if (showPin) R.drawable.ic_location else null,
                                label = activeBadge,
                                modifier = Modifier.weight(1f, fill = false),
                                contentDescription = activeRegion.name,
                                compact = regionBadgeStyle == tv.tellypad.core.RegionBadgeStyle.ICON && activeIcon != null,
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
                                    down = searchDown
                                    right = voiceSearch
                                },
                            onFocus = { selection.key = TOP_PROFILE_KEY },
                        ) { menuFor = ProfileMenu }
                    }
                }
                if (setupPrompt != null) {
                    val firstTile = if (home == null) FocusRequester.Default else requesterFor(all.firstOrNull())
                    SetupBanner(setupPrompt, setupButton, firstTile, actions)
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
                    val appGrid: @Composable ((Int) -> Modifier) -> Unit = { edge ->
                        val mainTiles = buildList<@Composable () -> Unit> {
                            gridApps.forEachIndexed { index, app ->
                                add {
                                    key(app.packageName) {
                                        AppTile(
                                            app,
                                            gridTileModifier.then(edge(index)).then(tile(app.packageName)),
                                            regionName = regionBadges[app.packageName],
                                            regionDescription = regionDescriptions[app.packageName],
                                            showLabel = showAppLabels,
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
                                        gridTileModifier.then(edge(gridApps.size)).then(tile(MORE_APPS_KEY)),
                                        onFocus = { onSelected(MORE_APPS_KEY) },
                                        onClick = { showMoreApps = !showMoreApps },
                                    )
                                }
                            }
                            val afterApps = gridApps.size + if (hiddenApps.isEmpty()) 0 else 1
                            add {
                                SettingTile(stringResource(R.string.tellypad_settings), gridTileModifier.then(edge(afterApps)).then(tile(TELLYPAD_SETTINGS_KEY)), onClick = actions::openSettings)
                            }
                            add {
                                SettingTile(stringResource(R.string.tv_settings), gridTileModifier.then(edge(afterApps + 1)).then(tile(TV_SETTINGS_KEY)), onClick = actions::openTvSettings)
                            }
                        }
                        TileGrid(isTv, gridColumns, horizontalMargin, mainTiles)
                        if (showMoreApps && hiddenApps.isNotEmpty()) {
                            SectionHeading(stringResource(R.string.other_apps))
                            val moreTiles = hiddenApps.map<TvApp, @Composable () -> Unit> { app ->
                                {
                                    key(app.packageName) {
                                        AppTile(
                                            app,
                                            gridTileModifier.then(tile(app.packageName)),
                                            regionName = regionBadges[app.packageName],
                                            regionDescription = regionDescriptions[app.packageName],
                                            showLabel = showAppLabels,
                                            onLongClick = { menuFor = app },
                                            onFocus = { onSelected(app.packageName) },
                                        ) { actions.open(app) }
                                    }
                                }
                            }
                            TileGrid(isTv, gridColumns, horizontalMargin, moreTiles)
                        }
                    }
                    visibleSections.forEach { section -> key(section) {
                        fun upFromFirstRow(index: Int): Modifier = when {
                            section != firstVisibleSection -> Modifier
                            setupPrompt != null -> Modifier.focusProperties { up = setupButton }
                            index == 0 -> Modifier.focusProperties { up = voiceSearch }
                            else -> Modifier
                        }
                        val isOpen = isOpen(section)
                        /** Left from the start of a line that More opened goes back to the row, which closes it. */
                        fun backToRow(index: Int, columns: Int): Modifier {
                            val last = sectionKeys[section]?.first?.lastOrNull()
                            return if (last == null || index % columns != 0) Modifier else Modifier.focusProperties { left = requester(last) }
                        }
                        val more: (@Composable (String) -> Unit)? = if (hasMore(section)) {
                            { rowName ->
                                val key = OpeningRows.moreKey(section)
                                val modifier = Modifier
                                    .focusRequester(requester(key))
                                    // Only from beside it: Up or Down into the row stops at the card before, so it doesn't open by accident.
                                    .focusProperties {
                                        canFocus = selection.section == section
                                        val above = lineOf[sectionKeys[section]?.first?.lastOrNull()]?.let { lines.getOrNull(it - 1) }
                                        if (above != null) up = nearest(above, key)
                                    }
                                    .onPlaced { placed[key] = it }
                                    .then(upFromFirstRow(sectionKeys[section]?.first.orEmpty().size))
                                    .then(
                                        if (isOpen) {
                                            val first = requesterFor(sectionKeys[section]?.second?.firstOrNull())
                                            Modifier.focusProperties { down = first; right = first }
                                        } else {
                                            Modifier
                                        },
                                    )
                                if (section == HomeSection.DOCK) {
                                    SettingTile(stringResource(R.string.more), dockTileModifier.then(modifier), onFocus = { onSelected(key) }) { enterRow(section) }
                                } else {
                                    MoreCard(rowName, modifier, onFocus = { onSelected(key) }) { enterRow(section) }
                                }
                            }
                        } else {
                            null
                        }
                        val place = remember { floatArrayOf(0f) }
                        val sectionModifier = if (openingRows) {
                            Modifier
                                .onPlaced { place[0] = it.positionInParent().y }
                                // What's above the row at the top would otherwise show through the gap.
                                .graphicsLayer { alpha = ((place[0] + size.height - scroll.value - aboveSection) / belowSelected).coerceIn(0f, 1f) }
                                .then(SectionToTop(section == firstVisibleSection, screen, aboveSection, belowSelected))
                                // Tall enough that the last one can be at the top too.
                                .then(if (section == lastVisibleSection) Modifier.heightIn(min = lastSectionHeight) else Modifier)
                        } else {
                            Modifier
                        }
                        CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) { Column(sectionModifier) { when (section) {
                            HomeSection.CONTINUE_WATCHING -> if (home.watching.isNotEmpty()) {
                                val rowName = stringResource(R.string.continue_watching)
                                SectionHeading(rowName)
                                val (cards, rest) = if (openingRows) OpeningRows.split(home.watching) else home.watching to emptyList()
                                CardRow(
                                    cards,
                                    if (isOpen) rest else emptyList(),
                                    WatchItem::key,
                                    horizontalMargin,
                                    perLine,
                                    more?.let { { it(rowName) } },
                                    onRestHeight = { restHeights[section] = it },
                                ) { index, item ->
                                    WatchCard(
                                        item,
                                        appName = appNames[item.packageName].orEmpty(),
                                        (if (index < cards.size) upFromFirstRow(index) else backToRow(index - cards.size, perLine)).then(tile(item.key)),
                                        regionName = regionBadges[item.packageName],
                                        regionDescription = regionDescriptions[item.packageName],
                                        onLongClick = { menuFor = item },
                                        onFocus = { onSelected(item.key) },
                                    ) { actions.resume(item) }
                                }
                            }
                            HomeSection.DOCK -> if (home.apps.dock.isNotEmpty()) {
                                Row(
                                    Modifier
                                        .padding(top = 16.dp)
                                        .padding(horizontal = horizontalMargin - 12.dp)
                                        .then(if (dockOpens) Modifier else Modifier.fillMaxWidth())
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
                                                showLabel = showAppLabels,
                                                onLongClick = { menuFor = app },
                                                onFocus = { onSelected(app.packageName) },
                                            ) { actions.open(app) }
                                        }
                                    }
                                    more?.invoke("")
                                }
                                if (isOpen) {
                                    Column(Modifier.onSizeChanged { restHeights[section] = it.height }) {
                                        SectionHeading(stringResource(R.string.apps))
                                        appGrid { backToRow(it, gridColumns) }
                                    }
                                }
                            }
                            HomeSection.APPS -> if (!dockOpens) {
                                SectionHeading(stringResource(R.string.apps))
                                appGrid { if (it < gridColumns) upFromFirstRow(it) else Modifier }
                            }
                            else -> kindRows[section]?.let { allCards ->
                                val rowName = stringResource(section.kindName)
                                SectionHeading(rowName)
                                val (cards, rest) = if (openingRows) OpeningRows.split(allCards) else allCards to emptyList()
                                val youtubeApp = appsByPackage.values.firstOrNull { tv.tellypad.core.YouTubeVideos.isYouTubePackage(it.packageName) }
                                CardRow(
                                    cards,
                                    if (isOpen) rest else emptyList(),
                                    UpNext::key,
                                    horizontalMargin,
                                    perLine,
                                    more?.let { { it(rowName) } },
                                    onRestHeight = { restHeights[section] = it },
                                ) { index, card ->
                                    val cardModifier = (if (index < cards.size) upFromFirstRow(index.coerceAtMost(1)) else backToRow(index - cards.size, perLine))
                                        .then(tile(card.key))
                                    val onFocus = { onSelected(card.key) }
                                    when (card) {
                                        is UpNext.Pick -> {
                                            PickCard(
                                                rowName,
                                                cardModifier,
                                                onFocus = onFocus,
                                            ) {
                                                val kind = UpNext.kind(section)
                                                if (kind != null) actions.pickForMe(kind) else menuFor = GamePick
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
                                                onLongClick = { menuFor = update },
                                                onFocus = onFocus,
                                            ) { actions.openFollowed(update) }
                                        }
                                        is UpNext.Upload -> {
                                            val update = card.update
                                            YouTubeUploadCard(
                                                update = update,
                                                nowMillis = home.snapshotAtMillis,
                                                modifier = cardModifier,
                                                youtubePackage = youtubeApp?.packageName,
                                                regionBadge = youtubeApp?.let { regionBadges[it.packageName] },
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
                                                isMarked = true,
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
                                                onLongClick = { menuFor = item },
                                                onFocus = onFocus,
                                            ) { actions.openRecommendation(item) }
                                        }
                                    }
                                }
                            }
                        } } }
                    } }
                }
            }
        }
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
            GamePick -> GamePickMenu(
                followingGames,
                gameTitleStyle,
                onWatch = {
                    menuFor = null
                    actions.openGame(it)
                },
                onDismiss = { menuFor = null },
            )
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
            is WatchItem -> SideMenu(
                about.title,
                buildList {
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
                    otherUserProfiles.forEach { target ->
                        add(
                            MenuItem(stringResource(R.string.move_to_profile, target.name)) {
                                menuFor = null
                                actions.moveWatchingToProfile(about, target)
                            },
                        )
                    }
                    add(
                        MenuItem(stringResource(R.string.watch_later)) {
                            menuFor = null
                            actions.watchLater(WatchLater.from(about))
                        },
                    )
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
                    about.series.packageName?.let(appsByPackage::get)?.let { targetApp ->
                        add(
                            MenuItem(stringResource(R.string.open_app_name, targetApp.label)) {
                                menuFor = null
                                actions.open(targetApp)
                            },
                        )
                    }
                    add(
                        MenuItem(stringResource(R.string.watch_later)) {
                            menuFor = null
                            actions.watchLater(WatchLater.from(about))
                        },
                    )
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
                SideMenu(
                    about.video.title,
                    buildList {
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
                        add(
                            MenuItem(stringResource(R.string.watch_later)) {
                                menuFor = null
                                actions.watchLater(WatchLater.from(about.toYouTubeVideo()))
                            },
                        )
                        add(
                            MenuItem(stringResource(R.string.unfollow_name, about.channel.name)) {
                                menuFor = null
                                actions.unfollowYouTubeChannel(about.channel)
                            },
                        )
                        add(
                            MenuItem(stringResource(R.string.hide)) {
                                menuFor = null
                                actions.hideYouTubeVideo(about.video.id)
                            },
                        )
                    },
                    onDismiss = { menuFor = null },
                )
            }
            is FollowedGame -> SideMenu(
                about.event.title(gameTitleStyle).name,
                listOf(
                    MenuItem(stringResource(R.string.unfollow_name, about.followed.label)) {
                        menuFor = null
                        actions.unfollowSport(about.followed)
                    },
                ),
                onDismiss = { menuFor = null },
            )
            is RecommendedTitle -> {
                val itemRegions = regions[about.packageName].orEmpty()
                SideMenu(
                    about.title,
                    buildList {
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
                        add(
                            MenuItem(stringResource(R.string.watch_later)) {
                                menuFor = null
                                actions.watchLater(WatchLater.from(about))
                            },
                        )
                        add(
                            MenuItem(stringResource(R.string.hide)) {
                                menuFor = null
                                actions.hideRecommendation(about)
                            },
                        )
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
                close = { menuFor = null },
            )
            null -> if (audioOverlay.visible) {
                AudioMenu(audioOverlay, actions)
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

private class Selection(var key: String? = null, var place: Int = 0) {
    /** The section with what's selected in it, or null for the top bar. */
    var section: HomeSection? = null

    /** The row whose More is selected, or something it opened. */
    var openRow: HomeSection? = null

    /** Closes the rows above once they're off the screen. */
    var closing: kotlinx.coroutines.Job? = null
}
private data object SettingsMenu
private data object GamePick
private data object ProfileMenu

/** What the row for [HomeSection] is called, for one of [tv.tellypad.core.HomeLayout.KINDS]. */
internal val HomeSection.kindName: Int
    @StringRes get() = if (this == HomeSection.SPORTS) R.string.sports else UpNext.kind(this).row

/** One of the games on now, picked for the user, with another a press away. */
@Composable
private fun GamePickMenu(games: List<FollowedGame>, titleStyle: GameTitleStyle, onWatch: (FollowedGame) -> Unit, onDismiss: () -> Unit) {
    val choices = UpNext.gamesToPick(games)
    var picked by remember { mutableStateOf(choices.randomOrNull()) }
    fun roll() {
        picked = choices.filter { it.key != picked?.key }.randomOrNull() ?: picked
    }
    val game = picked
    SideMenu(
        game?.event?.title(titleStyle)?.name ?: stringResource(R.string.no_games_on),
        if (game == null) {
            // They've finished since Home came up.
            listOf(MenuItem(stringResource(R.string.try_again), ::roll))
        } else {
            listOf(
                MenuItem(stringResource(R.string.watch), subtitle = game.liveChannel?.name ?: game.watchOption?.serviceName) { onWatch(game) },
                MenuItem(stringResource(R.string.roll_again), ::roll),
            )
        },
        onDismiss = onDismiss,
    )
}

private data class RegionPicker(val app: TvApp)
private const val TOP_AUDIO_KEY = "top:audio"
private const val TOP_SETTINGS_KEY = "top:settings"
private const val TOP_PROFILE_KEY = "top:profile"
private const val MORE_APPS_KEY = "apps:more"
private const val TELLYPAD_SETTINGS_KEY = "tellypad:settings"
private const val TV_SETTINGS_KEY = "tellypad:tv-settings"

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
    downTarget: FocusRequester,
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
            Modifier.focusRequester(primaryRequester).focusProperties { down = downTarget },
        ) {
            if (rebind) actions.openAccessibility() else actions.openSetup()
        }
        if (!rebind) {
            BannerButton(
                stringResource(R.string.dismiss),
                Modifier.focusProperties { down = downTarget },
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
