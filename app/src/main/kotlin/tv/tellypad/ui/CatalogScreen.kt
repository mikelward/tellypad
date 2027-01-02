package tv.tellypad.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.tellypad.CatalogUiState
import tv.tellypad.FoundTitle
import tv.tellypad.R
import tv.tellypad.TitleProblem
import tv.tellypad.core.AppRegion
import tv.tellypad.core.CatalogEntry
import tv.tellypad.core.CatalogGenre
import tv.tellypad.core.CatalogSort

/** What the user can do on the service catalog screen. */
interface CatalogActions {
    fun watch(entry: CatalogEntry)
    fun searchInApp(entry: CatalogEntry)
    fun toggleFollow(entry: CatalogEntry) {}
    fun watchLater(item: tv.tellypad.core.LaterItem) {}
    fun removeFromWatchLater(key: String) {}
    fun openApp(profileId: String?)
    fun setSort(sort: CatalogSort)
    fun setGenre(genre: CatalogGenre?) {}
    fun selectRegion(region: AppRegion)
    fun retry()
    fun openSettings()
    fun close()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CatalogScreen(
    state: CatalogUiState,
    actions: CatalogActions,
    followedIds: Set<String> = emptySet(),
    laterKeys: Set<String> = emptySet(),
    regionBadgeStyle: tv.tellypad.core.RegionBadgeStyle = tv.tellypad.core.RegionBadgeStyle.ICON,
) {
    val scroll = rememberScrollState()
    val cardRequesters = remember { mutableMapOf<String, FocusRequester>() }
    fun cardRequester(key: String) = cardRequesters.getOrPut(key) { FocusRequester() }
    val popularChip = remember { FocusRequester() }
    val emptyAction = remember { FocusRequester() }
    var menuFor by remember { mutableStateOf<CatalogEntry?>(null) }
    var regionMenuOpen by remember { mutableStateOf(false) }
    var genreMenuOpen by remember { mutableStateOf(false) }
    var hasFocus by remember { mutableStateOf(false) }
    var selectedCardKey by remember { mutableStateOf<String?>(null) }
    var waitingOnLoadingFocus by remember { mutableStateOf(false) }

    val viewKey = listOf(state.selectedRegion, state.sort, state.genre, state.packageName)
    var showsFirst by remember(viewKey) { mutableStateOf(false) }
    var namedRowsAfterGeneric by remember(viewKey) { mutableStateOf(false) }
    if (state.sections.shows.isNotEmpty() && state.sections.films.isEmpty()) {
        showsFirst = true
    }
    if (state.sections.namedRows.isEmpty() && (state.sections.films.isNotEmpty() || state.sections.shows.isNotEmpty())) {
        namedRowsAfterGeneric = true
    }

    val allKeys = remember(state.sections) {
        (state.sections.namedRows.flatMap { it.entries } + state.sections.films + state.sections.shows)
            .mapTo(HashSet()) { it.stableKey }
    }
    val firstNamedKey = state.sections.namedRows.firstOrNull()?.entries?.firstOrNull()?.stableKey
    val firstGenericKey = if (showsFirst) {
        state.sections.shows.firstOrNull()?.stableKey ?: state.sections.films.firstOrNull()?.stableKey
    } else {
        state.sections.films.firstOrNull()?.stableKey ?: state.sections.shows.firstOrNull()?.stableKey
    }
    val firstEntryKey = if (namedRowsAfterGeneric) {
        firstGenericKey ?: firstNamedKey
    } else {
        firstNamedKey ?: firstGenericKey
    }
    LaunchedEffect(firstEntryKey, state.loading, state.needsKey, state.problem, menuFor, regionMenuOpen, genreMenuOpen, hasFocus) {
        if (menuFor != null || regionMenuOpen || genreMenuOpen) return@LaunchedEffect
        if (hasFocus && !waitingOnLoadingFocus) return@LaunchedEffect
        val targetCard = selectedCardKey?.takeIf { it in allKeys } ?: firstEntryKey
        when {
            targetCard != null -> {
                waitingOnLoadingFocus = false
                cardRequester(targetCard).requestFocus()
            }
            !state.loading -> {
                waitingOnLoadingFocus = false
                emptyAction.requestFocus()
            }
            !hasFocus -> {
                waitingOnLoadingFocus = true
                popularChip.requestFocus()
            }
        }
    }

    BackHandler {
        when {
            menuFor != null -> menuFor = null
            regionMenuOpen -> regionMenuOpen = false
            genreMenuOpen -> genreMenuOpen = false
            else -> actions.close()
        }
    }

    Box(Modifier.fillMaxSize().onFocusChanged { hasFocus = it.hasFocus }) {
        val spec = with(LocalDensity.current) { remember { KeepClearOfEdges(44.dp.toPx()) } }
        CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(vertical = Overscan.Vertical),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(TopBarHeight)
                        .padding(horizontal = Overscan.Horizontal),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val singleRegion = state.selectedRegion?.takeIf { state.regions.size == 1 }
                    val singleRegionBadge = singleRegion?.let { region ->
                        tv.tellypad.core.formatRegionBadge(region.icon, region.country, region.name, regionBadgeStyle)
                    }
                    val singleRegionSpoken = singleRegion?.name?.ifBlank { singleRegion.country }
                    val headingText = singleRegionBadge?.let { "${state.appLabel} · $it" } ?: state.appLabel
                    val headingDescription = singleRegionSpoken?.let { "${state.appLabel} · $it" }
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            headingText,
                            fontSize = TextSize.Display,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).semantics {
                                heading()
                                if (headingDescription != null && headingDescription != headingText) {
                                    contentDescription = headingDescription
                                }
                            },
                        )
                        if (state.regions.size > 1) {
                            val selected = state.selectedRegion
                            val regionLabel = selected?.let {
                                tv.tellypad.core.formatRegionBadge(it.icon, it.country, it.name, regionBadgeStyle)
                            }.orEmpty()
                            val regionDescription = selected?.name?.ifBlank { selected.country }
                            CatalogChip(
                                label = regionLabel,
                                active = false,
                                modifier = Modifier.widthIn(max = 150.dp).semantics {
                                    if (!regionDescription.isNullOrBlank()) contentDescription = regionDescription
                                },
                                onFocus = { waitingOnLoadingFocus = false },
                                onClick = { regionMenuOpen = true },
                            )
                        }
                    }
                    CatalogChip(
                        label = stringResource(R.string.catalog_popular),
                        active = state.sort == CatalogSort.POPULAR,
                        modifier = Modifier.focusRequester(popularChip),
                        onClick = {
                            waitingOnLoadingFocus = false
                            actions.setSort(CatalogSort.POPULAR)
                        },
                    )
                    CatalogChip(
                        label = stringResource(R.string.catalog_new),
                        active = state.sort == CatalogSort.NEW,
                        onFocus = { waitingOnLoadingFocus = false },
                        onClick = { actions.setSort(CatalogSort.NEW) },
                    )
                    if (state.supportsTmdbFilters) {
                        CatalogChip(
                            label = stringResource(R.string.catalog_top_rated),
                            active = state.sort == CatalogSort.TOP_RATED,
                            onFocus = { waitingOnLoadingFocus = false },
                            onClick = { actions.setSort(CatalogSort.TOP_RATED) },
                        )
                        CatalogChip(
                            label = state.genre?.let { genreLabel(it) } ?: stringResource(R.string.catalog_genre),
                            active = state.genre != null,
                            modifier = Modifier.widthIn(max = 160.dp),
                            onFocus = { waitingOnLoadingFocus = false },
                            onClick = { genreMenuOpen = true },
                        )
                    }
                    CatalogChip(
                        label = stringResource(R.string.open_app_name, state.appLabel),
                        active = false,
                        modifier = Modifier.widthIn(max = 170.dp),
                        onFocus = { waitingOnLoadingFocus = false },
                        onClick = { actions.openApp(state.selectedRegion?.profileId) },
                    )
                }

                @Composable
                fun renderNamedRows() {
                    state.sections.namedRows.forEachIndexed { rowIndex, row ->
                        CatalogRowHeading(
                            title = row.name,
                            credit = if (rowIndex == 0) stringResource(R.string.catalog_from_app, state.appLabel) else null,
                        )
                        CatalogRow(
                            entries = row.entries,
                            requesterFor = ::cardRequester,
                            onFocus = {
                                waitingOnLoadingFocus = false
                                selectedCardKey = it.stableKey
                            },
                            onSelect = actions::watch,
                            onLongClick = {
                                selectedCardKey = it.stableKey
                                menuFor = it
                            },
                        )
                    }
                }

                if (!namedRowsAfterGeneric) renderNamedRows()

                val rows = buildList {
                    if (showsFirst) {
                        if (state.sections.shows.isNotEmpty()) add(R.string.shows to state.sections.shows)
                        if (state.sections.films.isNotEmpty()) add(R.string.movies to state.sections.films)
                    } else {
                        if (state.sections.films.isNotEmpty()) add(R.string.movies to state.sections.films)
                        if (state.sections.shows.isNotEmpty()) add(R.string.shows to state.sections.shows)
                    }
                }
                rows.forEachIndexed { rowIndex, (headingRes, entries) ->
                    CatalogRowHeading(
                        title = stringResource(headingRes),
                        credit = if (state.fromTmdb && rowIndex == 0) stringResource(R.string.titles_credit) else null,
                    )
                    CatalogRow(
                        entries = entries,
                        requesterFor = ::cardRequester,
                        onFocus = {
                            waitingOnLoadingFocus = false
                            selectedCardKey = it.stableKey
                        },
                        onSelect = actions::watch,
                        onLongClick = {
                            selectedCardKey = it.stableKey
                            menuFor = it
                        },
                    )
                }

                if (namedRowsAfterGeneric) renderNamedRows()

                if (state.sections.isEmpty || state.loading || state.problem != null || state.needsKey) {
                    CatalogStatus(state, emptyAction, actions)
                }
            }
        }

        menuFor?.let { entry ->
            SideMenu(
                entry.title.name,
                buildList {
                    add(watchLaterChoice(tv.tellypad.core.WatchLater.from(entry.title, entry.option), laterKeys, actions::watchLater, actions::removeFromWatchLater) { menuFor = null })
                    add(
                        MenuItem(stringResource(R.string.open_app_name, state.appLabel)) {
                            menuFor = null
                            actions.watch(entry)
                        },
                    )
                    add(
                        MenuItem(stringResource(R.string.search_in_app, state.appLabel)) {
                            menuFor = null
                            actions.searchInApp(entry)
                        },
                    )
                    if (tv.tellypad.core.Following.canFollow(entry.title.id)) {
                        val label = stringResource(if (entry.title.id in followedIds) R.string.unfollow else R.string.follow)
                        add(
                            MenuItem(label) {
                                menuFor = null
                                actions.toggleFollow(entry)
                            },
                        )
                    }
                },
                onDismiss = { menuFor = null },
            )
        }

        if (regionMenuOpen && state.regions.size > 1) {
            SideMenu(
                stringResource(R.string.catalog_region),
                state.regions.map { region ->
                    val name = tv.tellypad.core.formatRegionMenuLabel(region.icon, region.country, region.name)
                        ?: region.name.ifBlank { region.country }
                    val label = if (region == state.selectedRegion) "$name ✓" else name
                    MenuItem(label) {
                        regionMenuOpen = false
                        actions.selectRegion(region)
                    }
                },
                onDismiss = { regionMenuOpen = false },
            )
        }

        if (genreMenuOpen && state.supportsTmdbFilters) {
            SideMenu(
                stringResource(R.string.catalog_genre),
                buildList {
                    val allLabel = stringResource(R.string.catalog_all_genres)
                    add(
                        MenuItem(if (state.genre == null) "$allLabel ✓" else allLabel) {
                            genreMenuOpen = false
                            actions.setGenre(null)
                        },
                    )
                    CatalogGenre.entries.forEach { genre ->
                        val name = genreLabel(genre)
                        add(
                            MenuItem(if (genre == state.genre) "$name ✓" else name) {
                                genreMenuOpen = false
                                actions.setGenre(genre)
                            },
                        )
                    }
                },
                onDismiss = { genreMenuOpen = false },
            )
        }
    }
}

@Composable
private fun genreLabel(genre: CatalogGenre): String = stringResource(
    when (genre) {
        CatalogGenre.ACTION -> R.string.genre_action
        CatalogGenre.ANIMATION -> R.string.genre_animation
        CatalogGenre.COMEDY -> R.string.genre_comedy
        CatalogGenre.CRIME -> R.string.genre_crime
        CatalogGenre.DOCUMENTARY -> R.string.genre_documentary
        CatalogGenre.DRAMA -> R.string.genre_drama
        CatalogGenre.FAMILY -> R.string.genre_family
        CatalogGenre.HORROR -> R.string.genre_horror
        CatalogGenre.SCI_FI_FANTASY -> R.string.genre_sci_fi_fantasy
        CatalogGenre.THRILLER -> R.string.genre_thriller
    },
)

@Composable
private fun CatalogRowHeading(title: String, credit: String?) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = Overscan.Horizontal, end = Overscan.Horizontal, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            fontSize = TextSize.Heading,
            fontWeight = FontWeight.Medium,
            color = TellypadColors.TextSecondary,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (credit != null) {
            Text(credit, fontSize = TextSize.Badge, color = TellypadColors.TextSecondary)
        }
    }
}

@Composable
private fun CatalogRow(
    entries: List<CatalogEntry>,
    requesterFor: (String) -> FocusRequester,
    onFocus: (CatalogEntry) -> Unit,
    onSelect: (CatalogEntry) -> Unit,
    onLongClick: (CatalogEntry) -> Unit,
) {
    Row(
        Modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Overscan.Horizontal),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        entries.forEach { entry ->
            key(entry.stableKey) {
                val found = remember(entry) { FoundTitle(entry.title, null, emptyList()) }
                TitleCard(
                    found = found,
                    modifier = Modifier.focusRequester(requesterFor(entry.stableKey)),
                    onFocus = { focused -> if (focused) onFocus(entry) },
                    onLongClick = { onLongClick(entry) },
                    onClick = { onSelect(entry) },
                )
            }
        }
    }
}

@Composable
private fun CatalogStatus(
    state: CatalogUiState,
    actionRequester: FocusRequester,
    actions: CatalogActions,
) {
    Column(
        Modifier.padding(horizontal = Overscan.Horizontal, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            state.loading -> Text(
                stringResource(R.string.catalog_loading),
                fontSize = TextSize.Body,
                color = TellypadColors.TextSecondary,
            )
            state.problem == TitleProblem.KEY_REFUSED -> {
                Text(
                    stringResource(if (state.problemFromStreaming) R.string.streaming_availability_key_refused else R.string.key_refused),
                    fontSize = TextSize.Body,
                    color = TellypadColors.TextSecondary,
                )
                CatalogChip(
                    label = stringResource(R.string.tellypad_settings),
                    active = false,
                    modifier = Modifier.focusRequester(actionRequester),
                    onClick = actions::openSettings,
                )
            }
            state.problem == TitleProblem.UNREACHABLE -> {
                Text(
                    stringResource(if (state.problemFromStreaming) R.string.streaming_availability_unreachable else R.string.titles_unreachable),
                    fontSize = TextSize.Body,
                    color = TellypadColors.TextSecondary,
                )
                CatalogChip(
                    label = stringResource(R.string.try_again),
                    active = false,
                    modifier = Modifier.focusRequester(actionRequester),
                    onClick = actions::retry,
                )
            }
            state.needsKey -> {
                Text(stringResource(R.string.catalog_needs_key), fontSize = TextSize.Body, color = TellypadColors.TextSecondary)
                CatalogChip(
                    label = stringResource(R.string.tellypad_settings),
                    active = false,
                    modifier = Modifier.focusRequester(actionRequester),
                    onClick = actions::openSettings,
                )
            }
            else -> {
                Text(stringResource(R.string.catalog_empty), fontSize = TextSize.Body, color = TellypadColors.TextSecondary)
                CatalogChip(
                    label = stringResource(R.string.open_app_name, state.appLabel),
                    active = false,
                    modifier = Modifier.focusRequester(actionRequester),
                    onClick = { actions.openApp(state.selectedRegion?.profileId) },
                )
            }
        }
    }
}

@Composable
private fun CatalogChip(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit = {},
    onClick: () -> Unit,
) {
    val background = if (active) TellypadColors.SettingTile else TellypadColors.Surface
    val color = if (active) TellypadColors.Accent else TellypadColors.Text
    Text(
        label,
        fontSize = TextSize.Body,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .onFocusChanged { if (it.isFocused) onFocus() }
            .selectable(TileCorner, onClick = onClick)
            .background(background, RoundedCornerShape(TileCorner))
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}
