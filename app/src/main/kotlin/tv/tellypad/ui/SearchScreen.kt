package tv.tellypad.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import tv.tellypad.FoundTitle
import tv.tellypad.LibraryProblem
import tv.tellypad.R
import tv.tellypad.SearchResults
import tv.tellypad.TitleProblem
import tv.tellypad.apps.SearchTarget
import tv.tellypad.core.Title
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem
import tv.tellypad.core.WatchOption
import tv.tellypad.resultKey

interface SearchActions {
    fun type(text: String)
    fun delete()

    /** Replaces the whole search with [text]. */
    fun edit(text: String) {}
    fun listen()

    /** The user went back to typing instead. */
    fun stopListening()
    fun open(app: TvApp)
    fun open(setting: TvSetting)
    fun open(channel: tv.tellypad.core.LiveChannel) {}
    fun open(video: tv.tellypad.core.YouTubeVideo) {}
    fun resume(item: WatchItem)
    fun watch(title: Title, option: WatchOption)
    fun toggleFollow(found: FoundTitle) {}
    fun watchLater(item: tv.tellypad.core.LaterItem) {}
    fun removeFromWatchLater(key: String) {}

    /** Which of [options] open at [title] itself. The rest can only search for it. */
    suspend fun opensDirectly(title: Title, options: List<WatchOption>): Set<WatchOption> = options.filterTo(HashSet()) { it.directLink != null }

    /** Merges any additional watch options (for example from Streaming Availability) into [existing]. */
    suspend fun extraWatchOptions(title: Title, existing: List<WatchOption>): List<WatchOption> = existing

    /** Searches for [title] in an app, or for what was typed. */
    fun searchIn(target: SearchTarget, title: Title? = null)
    fun close()
}

/** Where the user is up to in saying something. */
enum class Listening {
    /** Typing, or looking at results. */
    NO,
    YES,

    /** Something was heard: go to the best result once [SearchResults] has caught up with it. */
    HEARD,

    /** Nothing was understood: back to typing. */
    NOTHING_HEARD,
}

internal val ResultWidth = 134.dp
private val ResultTile = Modifier.size(width = ResultWidth, height = 60.dp)
private val ResultGap = 12.dp

/** How long something said waits for films and shows, in case one is just what was asked for. */
private const val LANDING_WAIT_MILLIS = 2_000L

/**
 * One page for typing and speaking. On a TV, Tellypad's own keyboard is there until the selection
 * moves up into the results, and comes back with Back. It can swap to the TV's keyboard. A phone
 * always uses its own.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    query: String,
    results: SearchResults,
    listening: Listening,
    searchesTitles: Boolean,
    settingNames: Map<TvSetting, String>,
    appNames: Map<String, String>,
    actions: SearchActions,
    regionNames: Map<String, String> = emptyMap(),
    ratingsSource: tv.tellypad.data.RatingsSource? = null,
    followedIds: Set<String> = emptySet(),
    regionBadges: Map<String, String> = regionNames,
    regionMenuLabels: Map<String, String> = regionNames,
    regionBadgeStyle: tv.tellypad.core.RegionBadgeStyle = tv.tellypad.core.RegionBadgeStyle.ICON,
    showAppLabels: Boolean = false,
    laterKeys: Set<String> = emptySet(),
) {
    var typing by remember { mutableStateOf(listening == Listening.NO) }
    val onPhone = !LocalContext.current.isTv
    var tvKeyboard by remember { mutableStateOf(false) }
    val systemKeyboard = onPhone || tvKeyboard
    var hasFocus by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val bestResult = remember { FocusRequester() }
    val selectedKey = remember { FocusRequester() }
    val textField = remember { FocusRequester() }
    val typingFocus = if (systemKeyboard) textField else selectedKey
    val hasResults = !results.isEmpty || (results.searchIn.isNotEmpty() && !results.searching)
    // With nothing found, what's left is to look elsewhere.
    // It waits for films and shows, which would push it down.
    val showSearchIn = results.searchIn.isNotEmpty() && !results.searching && (!typing || results.isEmpty)
    var choosing by remember { mutableStateOf<FoundTitle?>(null) }
    // What the last menu was about, which is selected again once it closes.
    var heldKey by remember { mutableStateOf<Any?>(null) }
    val held = remember { FocusRequester() }
    var choosingVideo by remember { mutableStateOf<tv.tellypad.core.YouTubeVideo?>(null) }
    var focusedTitleId by remember { mutableStateOf<String?>(null) }
    val focusedImdbId = focusedTitleId?.let { id -> results.titles.find { it.title.id == id }?.title?.details?.imdbId }
    val cachedFocusedRatings = focusedImdbId?.let { id -> ratingsSource?.cached(id)?.let(tv.tellypad.core.OmdbResult::Found) }
    val focusedRatingsState by androidx.compose.runtime.produceState<Pair<String?, tv.tellypad.core.OmdbResult?>>(
        initialValue = focusedImdbId to cachedFocusedRatings,
        key1 = focusedImdbId,
        key2 = ratingsSource,
    ) {
        value = focusedImdbId to cachedFocusedRatings
        if (cachedFocusedRatings == null && focusedImdbId != null && ratingsSource != null) {
            value = focusedImdbId to ratingsSource.ratings(focusedImdbId)
        }
    }
    val focusedRatingsResult = if (focusedRatingsState.first == focusedImdbId) focusedRatingsState.second else cachedFocusedRatings

    // Once per thing said: results can change again after the selection has moved on.
    var landed by remember(listening) { mutableStateOf(false) }
    var waited by remember(listening, query) { mutableStateOf(false) }

    LaunchedEffect(listening, query) {
        if (listening == Listening.HEARD) {
            delay(LANDING_WAIT_MILLIS)
            waited = true
        }
    }

    LaunchedEffect(listening, results, waited) {
        when (listening) {
            Listening.NO -> Unit
            Listening.YES -> {
                typing = false
                field.requestFocus()
            }
            Listening.HEARD -> if (!landed && results.query == query && (results.exact != null || !results.searching || (waited && !results.isEmpty))) {
                landed = true
                if (hasResults) bestResult.requestFocus() else typing = true
            }
            Listening.NOTHING_HEARD -> typing = true
        }
    }
    LaunchedEffect(typing, systemKeyboard) { if (typing) typingFocus.requestFocus() }
    // A result that was selected can go when the TV's apps change.
    LaunchedEffect(hasFocus, results, choosing, choosingVideo) {
        if (!hasFocus && choosing == null && choosingVideo == null && (listening == Listening.NO || landed)) {
            val stillThere = heldKey != null && (results.titles.any { resultKey(it) == heldKey } || (results.youtubeVideos + results.moreYouTubeVideos).any { resultKey(it) == heldKey })
            (if (typing) typingFocus else if (stillThere) held else if (hasResults) bestResult else field).requestFocus()
            heldKey = null
        }
    }
    // The phone hides its keyboard itself, such as for Back, and shows it when the search is tapped.
    val keyboardShown = WindowInsets.isImeVisible
    var wasShown by remember { mutableStateOf(false) }
    LaunchedEffect(keyboardShown) {
        if (onPhone && keyboardShown != wasShown) typing = keyboardShown
        wasShown = keyboardShown
    }
    BackHandler {
        if (typing && tvKeyboard) {
            tvKeyboard = false
        } else if (typing || (onPhone && listening != Listening.YES)) {
            // On a phone, Back has already hidden the keyboard, so bringing it back would never end.
            actions.close()
        } else {
            if (listening == Listening.YES) actions.stopListening()
            // Back to typing, so results still on their way don't take the selection.
            landed = true
            typing = true
        }
    }

    val scroll = rememberScrollState()
    // Swiping the results puts the keyboard away, as moving up into them with a remote does.
    val swiping by scroll.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(swiping) {
        if (swiping) {
            typing = false
            landed = true
            // Takes the phone's keyboard away, without scrolling to a result while it's being swiped.
            field.requestFocus()
        }
    }

    val spec = with(LocalDensity.current) { remember { KeepClearOfEdges(48.dp.toPx()) } }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
        Column(Modifier.fillMaxSize().imePadding().onFocusChanged { hasFocus = it.hasFocus }) {
            val place = Modifier.padding(start = Overscan.Horizontal, end = Overscan.Horizontal, top = Overscan.Vertical)
            val hint = stringResource(hint(listening, searchesTitles))
            if (onPhone || (typing && tvKeyboard)) {
                EditableSearchField(
                    query,
                    hint,
                    listening == Listening.YES,
                    place,
                    Modifier.focusRequester(field),
                    Modifier.focusRequester(textField).onFocusChanged {
                        if (it.isFocused) {
                            typing = true
                            landed = true
                        }
                    },
                    onListen = actions::listen,
                    onEdit = actions::edit,
                    onDone = { if (hasResults) bestResult.requestFocus() else field.requestFocus() },
                )
            } else {
                SearchField(query, hint, listening == Listening.YES, place.focusRequester(field), actions::listen)
            }
            Column(
                Modifier
                    .weight(1f)
                    .onFocusChanged {
                        if (it.hasFocus) {
                            typing = false
                            // The user got here first, so the selection is theirs.
                            landed = true
                        }
                    }
                    .focusGroup()
                    .verticalScroll(scroll)
                    .padding(bottom = Overscan.Vertical),
            ) {
                // Where Up from the keyboard goes, and what's selected once something is said.
                val best = (if (listening == Listening.HEARD) results.best else results.exact) ?: results.first
                fun Modifier.ifBest(result: Any): Modifier = resultKey(result).let { key ->
                    then(if (key == best) Modifier.focusRequester(bestResult) else Modifier)
                        .then(if (key == heldKey) Modifier.focusRequester(held) else Modifier)
                }

                if (results.apps.isNotEmpty() || results.settings.isNotEmpty()) {
                    ResultRow(Modifier.padding(top = 16.dp)) {
                        results.apps.forEach { app ->
                            key(app.packageName) {
                                AppTile(
                                    app,
                                    ResultTile.ifBest(app),
                                    regionName = regionBadges[app.packageName],
                                    regionDescription = regionNames[app.packageName],
                                    showLabel = showAppLabels,
                                ) { actions.open(app) }
                            }
                        }
                        results.settings.forEach { setting ->
                            key(setting) { SettingTile(settingNames[setting].orEmpty(), ResultTile.ifBest(setting), stringResource(R.string.setting)) { actions.open(setting) } }
                        }
                    }
                }
                if (results.watching.isNotEmpty() || results.titles.isNotEmpty() || results.problem != null || results.libraryProblem != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            SectionHeading(stringResource(R.string.movies_and_shows))
                            val ratingText = when (val res = focusedRatingsResult) {
                                is tv.tellypad.core.OmdbResult.Found -> res.ratings.format().takeIf { it.isNotEmpty() }
                                tv.tellypad.core.OmdbResult.KeyRefused -> stringResource(R.string.omdb_key_refused)
                                tv.tellypad.core.OmdbResult.LimitReached -> stringResource(R.string.omdb_limit_reached)
                                else -> null
                            }
                            if (ratingText != null) {
                                Text(
                                    ratingText,
                                    fontSize = TextSize.Secondary,
                                    color = TellypadColors.TextSecondary,
                                    modifier = Modifier.padding(bottom = 10.dp),
                                )
                            }
                        }
                        // TMDB and JustWatch ask to be named wherever their data shows.
                        if (results.hasTmdbTitles) {
                            Text(
                                stringResource(R.string.titles_credit),
                                fontSize = TextSize.Badge,
                                color = TellypadColors.TextSecondary,
                                modifier = Modifier.align(Alignment.Bottom).padding(end = Overscan.Horizontal, bottom = 10.dp),
                            )
                        }
                    }
                    results.problem?.let {
                        Text(
                            stringResource(if (it == TitleProblem.KEY_REFUSED) R.string.key_refused else R.string.titles_unreachable),
                            fontSize = TextSize.Body,
                            color = TellypadColors.TextSecondary,
                            modifier = Modifier.padding(start = Overscan.Horizontal, bottom = 8.dp),
                        )
                    }
                    results.libraryProblem?.let {
                        Text(
                            stringResource(if (it == LibraryProblem.TOKEN_REFUSED) R.string.library_token_refused else R.string.library_unreachable),
                            fontSize = TextSize.Body,
                            color = TellypadColors.TextSecondary,
                            modifier = Modifier.padding(start = Overscan.Horizontal, bottom = 8.dp),
                        )
                    }
                    ResultRow {
                        results.watching.forEach { item ->
                            key(item.key) {
                                WatchCard(
                                    item,
                                    appNames[item.packageName].orEmpty(),
                                    Modifier.ifBest(item),
                                    regionName = regionBadges[item.packageName],
                                    regionDescription = regionNames[item.packageName],
                                    width = ResultWidth,
                                    showDetails = true,
                                ) { actions.resume(item) }
                            }
                        }
                        results.titles.forEach { found ->
                            key(found.title.id) {
                                val firstOption = found.options.firstOrNull()
                                val regionBadge = firstOption?.let { opt ->
                                    if (opt.regionName != null || opt.regionIcon != null || opt.profileId != null) {
                                        tv.tellypad.core.formatRegionBadge(opt.regionIcon, opt.country, opt.regionName, regionBadgeStyle)
                                    } else {
                                        regionBadges[opt.packageName]
                                    }
                                }
                                val regionDesc = firstOption?.let { it.regionName ?: regionNames[it.packageName] }
                                val ratings = if (found.title.id == focusedTitleId) {
                                    (focusedRatingsResult as? tv.tellypad.core.OmdbResult.Found)?.ratings
                                } else {
                                    null
                                }
                                TitleCard(
                                    found,
                                    Modifier.ifBest(found),
                                    regionName = regionBadge,
                                    regionDescription = regionDesc,
                                    externalRatings = ratings,
                                    onFocus = { focused ->
                                        if (focused) focusedTitleId = found.title.id
                                        else if (focusedTitleId == found.title.id) focusedTitleId = null
                                    },
                                    onLongClick = {
                                        heldKey = resultKey(found)
                                        choosing = found
                                    },
                                ) {
                                    if (found.options.isEmpty() || found.asksWhere) {
                                        heldKey = resultKey(found)
                                        choosing = found
                                    } else {
                                        actions.watch(found.title, found.options.first())
                                    }
                                }
                            }
                        }
                    }
                    // The keyboard needs the room while typing.
                    if (!typing && results.titles.any { it.title.overview != null || it.title.details?.runtimeMinutes != null }) {
                        AboutTitle(
                            results.titles.find { it.title.id == focusedTitleId }?.title,
                            Modifier.padding(start = Overscan.Horizontal, end = Overscan.Horizontal, top = 12.dp),
                        )
                    }
                }
                if (results.liveChannels.isNotEmpty()) {
                    SectionHeading(stringResource(R.string.live_tv))
                    ResultRow {
                        results.liveChannels.forEach { channel ->
                            key(channel.id) {
                                val subtitle = channel.nowPlaying ?: channel.packageName?.let { appNames[it] } ?: stringResource(R.string.live_tv)
                                SettingTile(channel.label, ResultTile.ifBest(channel), subtitle) { actions.open(channel) }
                            }
                        }
                    }
                }
                if (results.youtubeVideos.isNotEmpty() || results.youtubeProblem != null) {
                    var showMoreYouTube by remember(results.query) { mutableStateOf(false) }
                    val firstMoreYouTube = remember { FocusRequester() }
                    LaunchedEffect(showMoreYouTube) {
                        if (showMoreYouTube && results.moreYouTubeVideos.isNotEmpty()) {
                            firstMoreYouTube.requestFocus()
                        }
                    }
                    SectionHeading(stringResource(R.string.youtube_videos))
                    results.youtubeProblem?.let { problem ->
                        val message = when (problem) {
                            tv.tellypad.YouTubeProblem.KEY_REFUSED -> R.string.youtube_key_refused
                            tv.tellypad.YouTubeProblem.QUOTA_EXCEEDED -> R.string.youtube_quota_exceeded
                            tv.tellypad.YouTubeProblem.UNREACHABLE -> R.string.youtube_unreachable
                        }
                        Text(
                            stringResource(message),
                            fontSize = TextSize.Body,
                            color = TellypadColors.TextSecondary,
                            modifier = Modifier.padding(start = Overscan.Horizontal, bottom = 8.dp),
                        )
                    }
                    if (results.youtubeVideos.isNotEmpty()) {
                        val firstMoreId = results.moreYouTubeVideos.firstOrNull()?.id
                        val shownYouTube = if (showMoreYouTube) results.youtubeVideos + results.moreYouTubeVideos else results.youtubeVideos
                        ResultRow {
                            shownYouTube.forEach { video ->
                                key(video.id) {
                                    val videoModifier = Modifier.ifBest(video).let {
                                        if (showMoreYouTube && video.id == firstMoreId) it.focusRequester(firstMoreYouTube) else it
                                    }
                                    YouTubeVideoCard(video, videoModifier, onLongClick = {
                                        heldKey = resultKey(video)
                                        choosingVideo = video
                                    }) { actions.open(video) }
                                }
                            }
                            if (!showMoreYouTube && results.moreYouTubeVideos.isNotEmpty()) {
                                Pill(stringResource(R.string.more)) { showMoreYouTube = true }
                            }
                        }
                    }
                }
                if (showSearchIn) {
                    SectionHeading(stringResource(R.string.search_in))
                    ResultRow {
                        results.searchIn.forEach { target ->
                            key(target.packageName) { Pill(target.label, if (results.isEmpty && target == results.searchIn.first()) Modifier.focusRequester(bestResult) else Modifier) { actions.searchIn(target) } }
                        }
                    }
                }
            }
            if (typing && !systemKeyboard) {
                Keyboard(selectedKey, if (hasResults) bestResult else field, actions::type, actions::delete, onClear = { actions.edit("") }, onTvKeyboard = { tvKeyboard = true })
            }
        }
    }
    choosingVideo?.let { video ->
        val close = { choosingVideo = null }
        SideMenu(video.title, listOf(watchLaterChoice(tv.tellypad.core.WatchLater.from(video), laterKeys, actions::watchLater, actions::removeFromWatchLater, close)), onDismiss = close)
    }
    choosing?.let { chosen ->
        // Where to watch it may only have been found since the menu opened.
        val found = results.titles.find { it.title.id == chosen.title.id } ?: chosen
        // Null until it's known, so the choices are put in place once and then hold still.
        var resolved by remember(chosen.title.id) { mutableStateOf<Pair<List<WatchOption>, Set<WatchOption>>?>(null) }
        LaunchedEffect(chosen.title.id, found.options, found.locating) {
            if (!found.locating) {
                val merged = actions.extraWatchOptions(found.title, found.options)
                val direct = if (merged.size > 1) actions.opensDirectly(found.title, merged) else emptySet()
                resolved = merged to direct
            }
        }
        val shownFound = resolved?.let { (options, _) -> found.copy(options = options) } ?: found
        SectionedSideMenu(shownFound.title.name, choices(shownFound, resolved?.second, results.searchIn, regionMenuLabels, followedIds, laterKeys, actions) { choosing = null }) { choosing = null }
    }
}

/** Where to watch it, or, with nowhere known, where else to look. */
@Composable
private fun choices(
    found: FoundTitle,
    direct: Set<WatchOption>?,
    searchIn: List<SearchTarget>,
    regionMenuLabels: Map<String, String>,
    followedIds: Set<String>,
    laterKeys: Set<String>,
    actions: SearchActions,
    close: () -> Unit,
): List<MenuSection> {
    // On its own, so that what's selected is still the first choice once there are some.
    if (found.locating || direct == null) {
        return listOf(MenuSection(null, listOf(MenuItem(stringResource(R.string.finding_where), onClick = {}))))
    }
    val watchChoices = if (found.options.isEmpty()) {
        searchIn.map { target ->
            MenuItem(stringResource(R.string.search_in_app, target.label)) {
                close()
                actions.searchIn(target, found.title)
            }
        }.ifEmpty { listOf(MenuItem(stringResource(R.string.not_on_your_services), close)) }.let { listOf(MenuSection(null, it)) }
    } else {
        val groups = tv.tellypad.core.Titles.byLink(found.options, direct)
        val headings = listOf(stringResource(R.string.opens_directly), stringResource(R.string.opens_search))
        groups.mapIndexed { index, options ->
            MenuSection(
                headings[index].takeIf { groups.size > 1 },
                options.map { option ->
                    val base = if (option.included) option.serviceName else stringResource(R.string.rent_or_buy, option.serviceName)
                    val optionRegion = if (option.regionName != null || option.regionIcon != null || option.profileId != null) {
                        tv.tellypad.core.formatRegionMenuLabel(option.regionIcon, option.country, option.regionName)
                    } else {
                        regionMenuLabels[option.packageName]
                    }
                    val label = listOfNotNull(base, optionRegion?.ifBlank { null }).joinToString(" · ")
                    MenuItem(label) {
                        close()
                        actions.watch(found.title, option)
                    }
                },
            )
        }
    }
    val later = watchLaterChoice(tv.tellypad.core.WatchLater.from(found.title, found.options.firstOrNull()), laterKeys, actions::watchLater, actions::removeFromWatchLater, close)
    if (!tv.tellypad.core.Following.canFollow(found.title.id)) return watchChoices + MenuSection(null, listOf(later))
    val followLabel = stringResource(if (found.title.id in followedIds) R.string.unfollow else R.string.follow)
    val follow = MenuItem(followLabel) {
        close()
        actions.toggleFollow(found)
    }
    return watchChoices + MenuSection(null, listOf(follow, later))
}

/** Saves [item] for later, or takes it out again. */
@Composable
internal fun watchLaterChoice(
    item: tv.tellypad.core.LaterItem,
    laterKeys: Set<String>,
    save: (tv.tellypad.core.LaterItem) -> Unit,
    remove: (String) -> Unit,
    close: () -> Unit,
): MenuItem {
    val saved = item.key in laterKeys
    return MenuItem(stringResource(if (saved) R.string.remove_from_watch_later else R.string.watch_later)) {
        close()
        if (saved) remove(item.key) else save(item)
    }
}

@Composable
private fun ResultRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Overscan.Horizontal),
        horizontalArrangement = Arrangement.spacedBy(ResultGap),
        content = content,
    )
}

/** What's being searched for. OK on it listens. */
@Composable
private fun SearchField(query: String, hint: String, listening: Boolean, modifier: Modifier, onListen: () -> Unit) {
    val speak = stringResource(R.string.search_by_voice)
    Row(
        modifier
            .fillMaxWidth()
            .height(TopBarHeight)
            .selectable(TopBarHeight / 2, onClick = onListen)
            .semantics { contentDescription = speak }
            .background(TellypadColors.Surface, RoundedCornerShape(TopBarHeight / 2))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MicIcon(listening, Modifier.padding(end = 10.dp))
        if (query.isEmpty()) {
            Text(hint, fontSize = TextSize.Title, color = TellypadColors.TextSecondary)
        } else {
            Text(query, fontSize = TextSize.Display, maxLines = 1, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f, fill = false))
            Box(Modifier.width(2.dp).height(24.dp).background(TellypadColors.Accent))
        }
    }
}

@Composable
private fun MicIcon(listening: Boolean, modifier: Modifier = Modifier) = Icon(
    painterResource(R.drawable.ic_mic),
    contentDescription = null,
    modifier.size(18.dp),
    tint = if (listening) TellypadColors.Accent else TellypadColors.Text,
)

/**
 * What's being searched for, for typing with the phone's or TV's own keyboard. The mic is a button
 * of its own. [micModifier] and [textModifier] go on the parts that can be selected.
 */
@Composable
private fun EditableSearchField(
    query: String,
    hint: String,
    listening: Boolean,
    modifier: Modifier,
    micModifier: Modifier,
    textModifier: Modifier,
    onListen: () -> Unit,
    onEdit: (String) -> Unit,
    onDone: () -> Unit,
) {
    val speak = stringResource(R.string.search_by_voice)
    val text = rememberTextFieldState(query)
    // The search both have seen. While it's being typed in, the field is ahead of [query], which
    // must not overwrite it.
    var shared by remember { mutableStateOf(query) }
    var focused by remember { mutableStateOf(false) }
    val edit by rememberUpdatedState(onEdit)
    LaunchedEffect(query, focused) {
        if (!focused && query != shared) {
            shared = query
            text.setTextAndPlaceCursorAtEnd(query)
        }
    }
    LaunchedEffect(text) {
        snapshotFlow { text.text.toString() }.collect {
            if (it != shared) {
                shared = it
                edit(it)
            }
        }
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(TopBarHeight)
            .background(TellypadColors.Surface, RoundedCornerShape(TopBarHeight / 2)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            micModifier
                .size(TopBarHeight)
                .selectable(TopBarHeight / 2, onClick = onListen)
                .semantics { contentDescription = speak },
            contentAlignment = Alignment.Center,
        ) { MicIcon(listening) }
        BasicTextField(
            text,
            textModifier
                .weight(1f)
                .onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = hint }
                .padding(end = 16.dp),
            textStyle = TextStyle(color = TellypadColors.Text, fontSize = TextSize.Display),
            cursorBrush = SolidColor(TellypadColors.Accent),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onDone() },
            decorator = { inner ->
                Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                    if (text.text.isEmpty()) Text(hint, fontSize = TextSize.Title, color = TellypadColors.TextSecondary)
                    inner()
                }
            },
        )
    }
}

@StringRes
private fun hint(listening: Listening, searchesTitles: Boolean) = when (listening) {
    Listening.YES -> R.string.listening
    Listening.NOTHING_HEARD -> R.string.nothing_heard
    else -> searchHint(searchesTitles)
}

@StringRes
internal fun searchHint(searchesTitles: Boolean) = if (searchesTitles) R.string.search_hint_titles else R.string.search_hint

@Composable
fun Pill(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(38.dp)
            .selectable(19.dp, onClick = onClick)
            .background(TellypadColors.Surface, RoundedCornerShape(19.dp))
            .padding(horizontal = 17.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = TextSize.Heading, maxLines = 1) }
}

@Composable
private fun YouTubeVideoCard(
    video: tv.tellypad.core.YouTubeVideo,
    modifier: Modifier = Modifier,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
) {
    val art = tv.tellypad.data.LocalArt.current
    val thumbnail by androidx.compose.runtime.produceState(video.thumbnail?.let(art::cached), video.thumbnail) {
        value = video.thumbnail?.let { art.load(it) }
    }
    val locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
    val dateLabel = tv.tellypad.core.ReleaseDates.format(video.publishedAt, today = LocalToday.current()) { formatRecentDate(it, locale) }
    val channel = video.channel.ifEmpty { null }
    val description = listOfNotNull(video.title, channel, dateLabel).joinToString(", ")
    Column(Modifier.width(ResultWidth)) {
        Box(
            modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .selectable(TileCorner, onLongClick, onClick = onClick)
                .semantics { contentDescription = description }
                .clip(RoundedCornerShape(TileCorner))
                .background(TellypadColors.Surface),
        ) {
            if (thumbnail != null) {
                Image(
                    thumbnail!!,
                    contentDescription = null,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        Text(
            video.title,
            fontSize = TextSize.Body,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (channel != null || dateLabel != null) {
            TitleSubtitle(channel, dateLabel)
        }
    }
}
