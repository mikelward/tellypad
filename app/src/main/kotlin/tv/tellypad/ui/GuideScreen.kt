package tv.tellypad.ui

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.tellypad.R
import tv.tellypad.core.ChannelArrangement
import tv.tellypad.core.Guide
import tv.tellypad.core.GuideCell
import tv.tellypad.core.GuideChannel
import tv.tellypad.core.GuideFilter
import tv.tellypad.core.GuideProgram
import tv.tellypad.core.GuideWindow
import tv.tellypad.core.LiveChannel
import tv.tellypad.core.OrderedChannels
import tv.tellypad.core.ProgramKind
import tv.tellypad.core.Reminders
import tv.tellypad.core.TellypadLog
import tv.tellypad.data.LocalArt

/** Whether guide loading placeholders animate their shimmer; off in tests so snapshots stay deterministic. */
internal val LocalShimmerEnabled = compositionLocalOf { true }

interface GuideActions {

    /** Opens [channel]. [title] is what's selected on it, now or later, if that's known. */
    fun watch(channel: LiveChannel, title: String?)
    fun setFavorite(channel: GuideChannel, favorite: Boolean)

    /** Puts [channel] just before [beside], or [after] it. False if that couldn't be saved. */
    suspend fun move(channel: GuideChannel, beside: GuideChannel, after: Boolean): Boolean
    fun hide(channel: GuideChannel)
    fun showHidden()
    fun filter(filter: GuideFilter)

    /** Follows the series that [program] is an episode of. */
    fun follow(program: GuideProgram)
    fun remind(channel: GuideChannel, program: GuideProgram)
    fun cancelReminder(channel: GuideChannel, program: GuideProgram)
}

private val ChannelWidth = 140.dp
private val HalfHourWidth = 220.dp
private val RowHeight = 46.dp
private val Gap = 4.dp

/** A channel on its way to row [to], or [placed] there and waiting to be saved. */
private data class Moving(val id: Long, val to: Int, val placed: Boolean = false)

/** How much time the screen has room for, and a little more that runs off the edge. */
private const val TIME_DRAWN = 4 * Guide.HALF_HOUR

private fun widthOf(millis: Long): Dp = HalfHourWidth * (millis.toFloat() / Guide.HALF_HOUR)

/**
 * The guide: channels down, time across, and about what's selected at the top. It begins at
 * the half hour that [cameUpAt] is in, and starts from there again when that changes. [channels] are
 * in the order to show, by the user's [arrangement].
 */
@Composable
fun GuideScreen(
    channels: OrderedChannels,
    cameUpAt: Long,
    now: Long,
    formatTime: (Long) -> String,
    actions: GuideActions,
    /** What's under a channel's name besides its number: its region, or the app it's from. */
    sources: Map<String, String> = emptyMap(),
    /** The app on this TV whose picture stands in for a missing logo, by the app a channel is from. */
    channelApps: Map<String, String> = emptyMap(),
    arrangement: ChannelArrangement,
    hasHidden: Boolean = false,
    /** True while listings are still being read, so rows with null programs say so. */
    loading: Boolean = true,
    /** What [channels] were chosen by. */
    filter: GuideFilter = GuideFilter.ALL,
    /** Whether a series can be looked up to follow it. */
    canFollow: Boolean = false,
    /** When what the user is to be reminded of starts, by channel. */
    reminders: Map<String, Set<Long>> = emptyMap(),
    /** Whether something else is over the guide, and has what's selected until it goes. */
    isCovered: Boolean = false,
) {
    if (channels.size == 0) return
    // Over once the new order is saved and comes back in [channels].
    var moving by remember(cameUpAt, arrangement) { mutableStateOf<Moving?>(null) }
    val from = moving?.let { channels.rowOf(it.id) } ?: -1
    val saving = rememberCoroutineScope()
    val moved = moving?.takeIf { from >= 0 && it.to <= channels.lastIndex }
    // The channel went away while it was being moved.
    if (moving != null && moved == null) LaunchedEffect(channels) { moving = null }
    // Another filter starts again from its first channel.
    key(filter) {
        GuideRows(
            channels = remember(channels, from, moved?.to) { if (moved == null) channels else channels.moving(from, moved.to) },
            cameUpAt, now, formatTime, actions, sources, channelApps, arrangement, hasHidden, loading, filter, canFollow, reminders, isCovered,
            moving = moved?.takeUnless { it.placed },
        ) { move ->
            val origin = moved
            when {
                move == null || !move.placed || origin == null -> moving = move
                move.to == from -> moving = null
                else -> {
                    moving = move
                    // Where it goes is known by what's there now.
                    saving.launch {
                        val saved = actions.move(channels[from], beside = channels[move.to], after = move.to > from)
                        if (!saved && moving === move) moving = null
                    }
                }
            }
        }
    }
    BackHandler(enabled = moved?.placed == false) { moving = null }
}

@Composable
private fun GuideRows(
    channels: OrderedChannels,
    cameUpAt: Long,
    now: Long,
    formatTime: (Long) -> String,
    actions: GuideActions,
    sources: Map<String, String>,
    channelApps: Map<String, String>,
    arrangement: ChannelArrangement,
    hasHidden: Boolean,
    loading: Boolean,
    filter: GuideFilter,
    canFollow: Boolean,
    reminders: Map<String, Set<Long>>,
    isCovered: Boolean,
    /** What's being moved, if anything is. The arrows and OK are then about that. */
    moving: Moving?,
    onMoving: (Moving?) -> Unit,
) {
    val start = Guide.startAt(cameUpAt)
    var selectedId by remember { mutableStateOf(channels[0].channel.id) }
    var lastRow by remember { mutableStateOf(0) }
    var firstRow by remember { mutableStateOf(0) }
    var firstTime by remember(cameUpAt) { mutableStateOf(start) }
    var menuFor by remember { mutableStateOf<GuideChannel?>(null) }
    val target = remember { FocusRequester() }
    var choosingFilter by remember { mutableStateOf(false) }
    val filterButton = remember { FocusRequester() }
    /** Whether the arrows are on the filter rather than the guide. */
    var onFilter by remember { mutableStateOf(false) }

    // A channel that's hidden or gone leaves its place selected.
    val row = lastRow.takeIf { channels.getOrNull(it)?.channel?.id == selectedId }
        ?: channels.rowOf(selectedId) ?: lastRow.coerceAtMost(channels.lastIndex)
    val selected = channels[row]
    val end = start + Guide.LENGTH
    val cells = remember(selected, start) { Guide.cells(selected.programs, start, end) }
    // Coming back, however soon, starts again from what's on now.
    var selectedAt by remember(cameUpAt) { mutableStateOf(Guide.landing(cells, filter.kind, cameUpAt, now)) }
    // The channel that takes a gone one's place is at its own film or game.
    val at = if (selected.channel.id == selectedId) selectedAt else Guide.landing(cells, filter.kind, selectedAt, now)
    val cellIndex = Guide.indexAt(cells, at)
    val cell = cells[cellIndex]
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val isTv = LocalContext.current.isTv
        val visibleRows = if (isTv) {
            Guide.ROWS
        } else {
            val rowsAreaHeight = (maxHeight - Overscan.Vertical - 85.dp - 42.dp).coerceAtLeast(RowHeight)
            ((rowsAreaHeight + Gap) / (RowHeight + Gap)).toInt().coerceIn(1, Guide.ROWS)
        }
        val shown = Guide.show(GuideWindow(firstRow, firstTime), row, at, start, visibleRows = visibleRows)
        val listState = rememberLazyListState()
        val timeScroll = remember(cameUpAt) { ScrollState(0) }
        val density = LocalDensity.current
        var keyMoveCount by remember { mutableIntStateOf(0) }
        val gridFocus = remember { FocusRequester() }
        var gridFocusedSelf by remember { mutableStateOf(false) }
        val gridHold = remember { KeyHold() }

        fun select(newRow: Int, newAt: Long) {
            selectedId = channels[newRow].channel.id
            lastRow = newRow
            selectedAt = newAt
        }

        /** To [next], taking along a channel that's being moved. Favorites stay together, so it stops where they end. */
        fun go(next: Int) {
            val beside = channels.getOrNull(next) ?: return
            if (moving == null) return select(next, Guide.landing(Guide.cells(beside.programs, start, end), filter.kind, at, now))
            if (arrangement.isFavorite(beside) != arrangement.isFavorite(selected)) return
            lastRow = next
            onMoving(moving.copy(to = next))
        }

        /** A screenful up or down, if that's anywhere. */
        fun page(by: Int) {
            if (moving != null) return
            val next = (row + by * visibleRows).coerceIn(0, channels.lastIndex)
            if (next == row) return
            firstRow = (shown.firstRow + by * visibleRows).coerceIn(0, (channels.size - visibleRows).coerceAtLeast(0))
            go(next)
        }

        if (isTv) {
            LaunchedEffect(channels, row, cell.startMillis, menuFor, choosingFilter, isCovered, shown) {
                selectedId = selected.channel.id
                selectedAt = at
                lastRow = row
                firstRow = shown.firstRow
                firstTime = shown.startMillis
                if (menuFor == null && !choosingFilter && !isCovered) (if (onFilter) filterButton else target).requestFocus()
            }
        } else {
            LaunchedEffect(channels, row, cell.startMillis, shown) {
                selectedId = selected.channel.id
                selectedAt = at
                lastRow = row
                firstRow = shown.firstRow
                firstTime = shown.startMillis
            }
            // Focus the grid container on entry (and when menus close before any arrow key) so hardware keyboards/D-pads work on phones without showing a TV focus ring or fighting touch scroll.
            LaunchedEffect(menuFor, choosingFilter, isCovered) {
                if (keyMoveCount == 0 && menuFor == null && !choosingFilter && !isCovered) {
                    try {
                        gridFocus.requestFocus()
                    } catch (e: IllegalStateException) {
                        // Container may not be attached yet during initial layout; touch still works.
                        TellypadLog.failure(e, "guide: phone grid focus not attached")
                    }
                }
            }
            // Once keyboard/D-pad navigation is active on a phone, keep focus aligned across moves and incoming listing updates.
            LaunchedEffect(keyMoveCount, channels, row, cell.startMillis, menuFor, choosingFilter, isCovered) {
                if (keyMoveCount == 0 || menuFor != null || choosingFilter || isCovered) return@LaunchedEffect
                if (onFilter) {
                    filterButton.requestFocus()
                } else {
                    val inView = listState.layoutInfo.visibleItemsInfo.any { it.index == row }
                    if (!inView) {
                        listState.scrollToItem(shown.firstRow)
                        withFrameNanos { }
                    }
                    val targetX = with(density) { widthOf(shown.startMillis - start).roundToPx() }
                    val cellStartX = with(density) { widthOf(cell.startMillis - start).roundToPx() }
                    val cellEndX = with(density) { widthOf(cell.endMillis - start).roundToPx() }
                    val viewportWidth = timeScroll.viewportSize
                    if (viewportWidth > 0 && (cellStartX < timeScroll.value || cellEndX > timeScroll.value + viewportWidth)) {
                        timeScroll.scrollTo(targetX.coerceIn(0, timeScroll.maxValue))
                    } else if (viewportWidth == 0 && targetX != timeScroll.value) {
                        timeScroll.scrollTo(targetX.coerceIn(0, timeScroll.maxValue))
                    }
                    try {
                        target.requestFocus()
                    } catch (e: IllegalStateException) {
                        // Target row was scrolled away or replaced before focus landed; leave selection intact.
                        TellypadLog.failure(e, "guide: phone focus target not attached after scroll")
                    }
                }
            }
        }

        val lastVisible = minOf(shown.firstRow + visibleRows, channels.lastIndex)
        val hasLoadingRow = loading && if (isTv) {
            (shown.firstRow..lastVisible).any { channels[it].programs == null }
        } else {
            val firstPhoneRow = listState.firstVisibleItemIndex.coerceAtMost(channels.lastIndex)
            val lastPhoneRow = minOf(firstPhoneRow + visibleRows, channels.lastIndex)
            (firstPhoneRow..lastPhoneRow).any { channels[it].programs == null }
        }
        val shimmerPhase = rememberShimmerPhase(active = hasLoadingRow)

        val gridKeyHandler = Modifier
            .fillMaxSize()
            .onFocusChanged {
                if (it.hasFocus) onFilter = false
                gridFocusedSelf = it.isFocused
                if (!it.isFocused) gridHold.pressed = false
            }
            .then(if (isTv) Modifier else Modifier.focusRequester(gridFocus).focusable())
            .onPreviewKeyEvent { event ->
                val move = event.key
                if (!isTv && gridFocusedSelf && move in OkKeys) {
                    when (event.type) {
                        KeyEventType.KeyDown -> {
                            if (event.repeatCount == 0) {
                                gridHold.pressed = true
                            } else if (gridHold.pressed && moving == null) {
                                gridHold.pressed = false
                                menuFor = selected
                            }
                        }
                        KeyEventType.KeyUp -> if (gridHold.pressed) {
                            gridHold.pressed = false
                            if (!event.nativeKeyEvent.isCanceled) {
                                if (moving != null) onMoving(moving.copy(placed = true)) else actions.watch(selected.channel, cell.program?.title)
                            }
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                if (move in Pages) {
                    if (event.type == KeyEventType.KeyDown) {
                        page(if (move == Key.ChannelUp || move == Key.PageUp) -1 else 1)
                        if (!isTv) keyMoveCount++
                    }
                    return@onPreviewKeyEvent true
                }
                if (move !in Arrows) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    when (move) {
                        Key.DirectionUp -> if (row == 0 && moving == null) filterButton.requestFocus() else go(row - 1)
                        Key.DirectionDown -> go(row + 1)
                        Key.DirectionLeft -> if (moving == null) cells.getOrNull(cellIndex - 1)?.let { select(row, Guide.timeIn(it, now)) }
                        else -> if (moving == null) cells.getOrNull(cellIndex + 1)?.let { select(row, Guide.timeIn(it, now)) }
                    }
                    if (!isTv) keyMoveCount++
                }
                // Always handled: a press at the edge mustn't take the selection out of the guide.
                true
            }

        val filterModifier = Modifier
            .focusRequester(filterButton)
            .onFocusChanged { if (it.isFocused) onFilter = true }
            .onPreviewKeyEvent { event ->
                if (event.key !in Arrows) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && (event.key == Key.DirectionDown || event.key == Key.DirectionRight)) {
                    onFilter = false
                    if (isTv) target.requestFocus() else keyMoveCount++
                }
                true
            }

        Column(Modifier.fillMaxSize().padding(top = Overscan.Vertical)) {
            if (moving != null) AboutMoving(selected, now, formatTime) else About(selected, cell, now, formatTime, loading)
            if (isTv) {
                Box {
                    Times(shown.startMillis, formatTime)
                    if (moving == null) FilterButton(filter, filterModifier) { choosingFilter = true }
                }
                Box(gridKeyHandler) {
                    NowLine(now, shown.startMillis, visibleRows)
                    Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
                        // One more than fits, so that it's clear there's more below.
                        for (index in shown.firstRow..lastVisible) {
                            val channel = channels[index]
                            key(channel.channel.id) {
                                GuideRow(
                                    channel = channel,
                                    source = sources[channel.channel.packageName],
                                    app = channelApps[channel.channel.packageName],
                                    cells = if (index == row) cells else remember(channel, start) { Guide.cells(channel.programs, start, end) },
                                    from = shown.startMillis,
                                    now = now,
                                    formatTime = formatTime,
                                    selected = cell.takeIf { index == row },
                                    target = target,
                                    cameUpAt = cameUpAt,
                                    isFavorite = arrangement.isFavorite(channel),
                                    isMoving = moving != null && index == row,
                                    loading = loading,
                                    kind = filter.kind,
                                    reminders = reminders,
                                    rowIndex = index,
                                    shimmerPhase = shimmerPhase,
                                    onHold = hold@{
                                        if (moving != null) return@hold
                                        // What's already selected stays put, wherever in it the guide is.
                                        if (index != row || it != cell) select(index, Guide.timeIn(it, now))
                                        menuFor = channel
                                    },
                                ) { if (moving != null) onMoving(moving.copy(placed = true)) else actions.watch(channel.channel, it.program?.title) }
                            }
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize()) {
                    PhoneNowLine(now = now, start = start, timeScroll = timeScroll)
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().height(42.dp)) {
                            Box(Modifier.width(Overscan.Horizontal + ChannelWidth + 8.dp).fillMaxHeight()) {
                                if (moving == null) FilterButton(filter, filterModifier) { choosingFilter = true }
                            }
                            PhoneTimes(
                                start = start,
                                formatTime = formatTime,
                                timeScroll = timeScroll,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                        Box(gridKeyHandler) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(Gap),
                                contentPadding = PaddingValues(bottom = Overscan.Vertical),
                            ) {
                                items(channels.size, key = { channels[it].channel.id }) { index ->
                                    val channel = channels[index]
                                    GuideRow(
                                        channel = channel,
                                        source = sources[channel.channel.packageName],
                                        app = channelApps[channel.channel.packageName],
                                        cells = if (index == row) cells else remember(channel, start) { Guide.cells(channel.programs, start, end) },
                                        from = start,
                                        now = now,
                                        formatTime = formatTime,
                                        selected = cell.takeIf { index == row },
                                        target = target,
                                        cameUpAt = cameUpAt,
                                        isFavorite = arrangement.isFavorite(channel),
                                        isMoving = moving != null && index == row,
                                        loading = loading,
                                        kind = filter.kind,
                                        reminders = reminders,
                                        rowIndex = index,
                                        shimmerPhase = shimmerPhase,
                                        timeScroll = timeScroll,
                                        onHold = hold@{
                                            if (moving != null) return@hold
                                            if (index != row || it != cell) select(index, Guide.timeIn(it, now))
                                            menuFor = channel
                                        },
                                        onWatch = { clickedCell ->
                                            if (moving != null) {
                                                if (arrangement.isFavorite(channel) == arrangement.isFavorite(selected)) {
                                                    onMoving(moving.copy(to = index, placed = true))
                                                }
                                            } else {
                                                actions.watch(channel.channel, clickedCell.program?.title)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        menuFor?.let { about ->
            fun item(label: String, action: () -> Unit) = MenuItem(label) {
                menuFor = null
                action()
            }
            SideMenu(
                about.channel.name,
                buildList {
                    add(item(stringResource(R.string.watch)) { actions.watch(about.channel, cell.program?.title) })
                    cell.program?.let { program ->
                        if (program.startMillis in reminders[about.key].orEmpty()) {
                            add(item(stringResource(R.string.cancel_reminder)) { actions.cancelReminder(about, program) })
                        } else if (Reminders.canRemind(program, now)) {
                            add(item(stringResource(R.string.remind_me)) { actions.remind(about, program) })
                        }
                    }
                    cell.program?.takeIf { canFollow && it.kind == null }?.let { program ->
                        add(item(stringResource(R.string.follow_series)) { actions.follow(program) })
                    }
                    val favorite = arrangement.isFavorite(about)
                    add(
                        item(stringResource(if (favorite) R.string.remove_from_favorites else R.string.add_to_favorites)) {
                            actions.setFavorite(about, !favorite)
                        },
                    )
                    // Films and sport are in the order they start.
                    if (filter.kind == null) add(item(stringResource(R.string.move)) { onMoving(Moving(about.channel.id, row)) })
                    add(item(stringResource(R.string.hide_channel)) { actions.hide(about) })
                    if (hasHidden) add(item(stringResource(R.string.show_hidden_channels), actions::showHidden))
                    add(item(stringResource(R.string.filter_channels)) { choosingFilter = true })
                },
                onDismiss = { menuFor = null },
            )
        }
        if (choosingFilter) {
            SideMenu(
                stringResource(R.string.filter_channels),
                GuideFilter.entries.map {
                    MenuItem(stringResource(it.label), accent = it == filter) {
                        choosingFilter = false
                        onFilter = false
                        if (it != filter) actions.filter(it)
                    }
                },
                onDismiss = { choosingFilter = false },
            )
        }
    }
}

private val Arrows = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)
private val Pages = setOf(Key.ChannelUp, Key.ChannelDown, Key.PageUp, Key.PageDown)

private val GuideFilter.label: Int
    get() = when (this) {
        GuideFilter.ALL -> R.string.all_channels
        GuideFilter.FAVORITES -> R.string.favorites
        GuideFilter.FILMS -> R.string.movies
        GuideFilter.SPORT -> R.string.sport
    }

/** What the reminders' banner needs, before Android's own screen for it. */
@Composable
fun ReminderAccessMenu(onAllow: () -> Unit, onDecline: () -> Unit, onDismiss: () -> Unit) = SideMenu(
    stringResource(R.string.reminders_over_apps),
    listOf(
        MenuItem(stringResource(R.string.allow), subtitle = stringResource(R.string.reminders_over_apps_about), onClick = onAllow),
        MenuItem(stringResource(R.string.buttons_decline), onDecline),
    ),
    onDismiss,
)

/** Over the channels' names, beside the times. */
@Composable
private fun FilterButton(filter: GuideFilter, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Row(
        // Level with the times, and its text with the channels' names.
        Modifier
            .padding(start = Overscan.Horizontal - 8.dp, top = 12.dp)
            .then(modifier)
            .height(24.dp)
            .selectable(6.dp, onClick = onClick)
            .background(TellypadColors.Surface, shape)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_filter_list), contentDescription = null, Modifier.size(16.dp), tint = if (filter == GuideFilter.ALL) TellypadColors.TextSecondary else TellypadColors.Accent)
        Text(
            stringResource(filter.label),
            fontSize = TextSize.Secondary,
            color = if (filter == GuideFilter.ALL) TellypadColors.TextSecondary else TellypadColors.Accent,
            maxLines = 1,
        )
    }
}

/** What to press while [channel] is being moved. */
@Composable
private fun AboutMoving(channel: GuideChannel, now: Long, formatTime: (Long) -> String) {
    Row(Modifier.fillMaxWidth().height(85.dp).padding(horizontal = Overscan.Horizontal)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                channel.channel.name,
                fontSize = TextSize.Display,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(stringResource(R.string.moving_channel), fontSize = TextSize.Body, color = TellypadColors.TextSecondary)
        }
        Text(formatTime(now), fontSize = TextSize.Display, maxLines = 1, softWrap = false)
    }
}

/** What's selected. Always the same height, so moving about the guide doesn't move it. */
@Composable
private fun About(channel: GuideChannel, cell: GuideCell, now: Long, formatTime: (Long) -> String, loading: Boolean) {
    val program = cell.program
    Row(
        Modifier.fillMaxWidth().height(85.dp).padding(horizontal = Overscan.Horizontal),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val pictures = LocalArt.current
        val address = program?.art
        val art by produceState(address?.let(pictures::cached), address) { value = address?.let { pictures.load(it) } }
        art?.let {
            Image(it, contentDescription = null, Modifier.size(151.dp, 85.dp).clip(RoundedCornerShape(TileCorner)), contentScale = ContentScale.Crop)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                program?.title ?: channel.channel.name,
                fontSize = TextSize.Display,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val details = when {
                program != null -> listOfNotNull(
                    channel.channel.name,
                    "${formatTime(program.startMillis)}–${formatTime(program.endMillis)}",
                    if (program.isOn(now)) timeLeft(program.minutesLeft(now)) else null,
                ).joinToString(" · ")
                channel.programs == null && loading -> stringResource(R.string.loading)
                else -> stringResource(R.string.no_listings)
            }
            Text(details, fontSize = TextSize.Body, color = TellypadColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            program?.description?.let {
                Text(it, fontSize = TextSize.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(formatTime(now), fontSize = TextSize.Display, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun Times(from: Long, formatTime: (Long) -> String) {
    Box(Modifier.padding(start = Overscan.Horizontal + ChannelWidth + 8.dp, top = 16.dp).fillMaxWidth().height(26.dp).clipToBounds()) {
        for (time in from until from + TIME_DRAWN step Guide.HALF_HOUR) {
            Text(
                formatTime(time),
                fontSize = TextSize.Secondary,
                color = TellypadColors.TextSecondary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.offset(x = widthOf(time - from)),
            )
        }
    }
}

/** Horizontally scrollable full-guide time header synced with every channel row on phones. */
@Composable
private fun PhoneTimes(start: Long, formatTime: (Long) -> String, timeScroll: ScrollState, modifier: Modifier = Modifier) {
    Box(modifier.horizontalScroll(timeScroll)) {
        Box(Modifier.padding(top = 16.dp).width(widthOf(Guide.LENGTH) + Overscan.Horizontal).height(26.dp)) {
            for (time in start until start + Guide.LENGTH step Guide.HALF_HOUR) {
                Text(
                    formatTime(time),
                    fontSize = TextSize.Secondary,
                    color = TellypadColors.TextSecondary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.offset(x = widthOf(time - start)),
                )
            }
        }
    }
}

/** Behind the programs, so that it never crosses out a title. */
@Composable
private fun NowLine(now: Long, from: Long, visibleRows: Int = Guide.ROWS) {
    if (now < from) return
    Box(Modifier.offset(x = Overscan.Horizontal + ChannelWidth + 8.dp + widthOf(now - from) - 4.dp, y = (-8).dp)) {
        Box(Modifier.size(8.dp).background(TellypadColors.Accent, CircleShape))
        Box(Modifier.offset(x = 3.dp).width(2.dp).height((RowHeight + Gap) * (visibleRows + 1)).background(TellypadColors.Accent))
    }
}

/** Scroll-synced current-time line clipped to the timeline column on phones. */
@Composable
private fun PhoneNowLine(now: Long, start: Long, timeScroll: ScrollState) {
    if (now < start) return
    Box(
        Modifier
            .fillMaxSize()
            .padding(start = Overscan.Horizontal + ChannelWidth + 8.dp)
            .clipToBounds(),
    ) {
        Box(
            Modifier.offset {
                IntOffset(
                    x = (widthOf(now - start) - 4.dp).roundToPx() - timeScroll.value,
                    y = 34.dp.roundToPx(),
                )
            },
        ) {
            Box(Modifier.size(8.dp).background(TellypadColors.Accent, CircleShape))
            Box(Modifier.offset(x = 3.dp).width(2.dp).fillMaxHeight().background(TellypadColors.Accent))
        }
    }
}

@Composable
private fun GuideRow(
    channel: GuideChannel,
    source: String?,
    app: String?,
    cells: List<GuideCell>,
    from: Long,
    now: Long,
    formatTime: (Long) -> String,
    selected: GuideCell?,
    target: FocusRequester,
    cameUpAt: Long,
    isFavorite: Boolean,
    isMoving: Boolean,
    loading: Boolean,
    /** The only programs wanted, if it's by kind. The rest are faint. */
    kind: ProgramKind?,
    reminders: Map<String, Set<Long>>,
    rowIndex: Int,
    shimmerPhase: Float,
    timeScroll: ScrollState? = null,
    onHold: (GuideCell) -> Unit,
    onWatch: (GuideCell) -> Unit,
) {
    // Over its neighbors, which would cut into the ring around what's selected.
    Row(Modifier.zIndex(if (selected != null) 1f else 0f).height(RowHeight), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.padding(start = Overscan.Horizontal).width(ChannelWidth),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    channel.channel.name,
                    fontSize = TextSize.Heading,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isMoving) TellypadColors.Accent else TellypadColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val details = listOfNotNull(channel.channel.number, source.takeIf { it != channel.channel.name }).joinToString(" · ")
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (isFavorite) {
                        Icon(painterResource(R.drawable.ic_star), stringResource(R.string.favorite), Modifier.size(12.dp), tint = TellypadColors.LiveTv)
                    }
                    if (details.isNotEmpty()) {
                        Text(details, fontSize = TextSize.Secondary, color = TellypadColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (isMoving) {
                Icon(painterResource(R.drawable.ic_swap_vert), contentDescription = null, Modifier.size(24.dp), tint = TellypadColors.Accent)
            } else {
                Logo(channel.channel.id, app, cameUpAt)
            }
        }
        val timelineModifier = Modifier.padding(start = 8.dp).weight(1f).then(
            if (timeScroll != null) Modifier.horizontalScroll(timeScroll) else Modifier,
        )
        Box(timelineModifier) {
            val contentModifier = if (timeScroll != null) {
                Modifier.width(widthOf(Guide.LENGTH) + Overscan.Horizontal).height(RowHeight)
            } else {
                Modifier
            }
            Box(contentModifier) {
                val isRowLoading = channel.programs == null && loading
                val remindedAt = reminders[channel.key].orEmpty()
                val windowEnd = from + if (timeScroll != null) Guide.LENGTH else TIME_DRAWN
                for (cell in cells) {
                    if (cell.endMillis <= from || cell.startMillis >= windowEnd) continue
                    key(cell.startMillis) {
                        val left = maxOf(cell.startMillis, from)
                        val right = minOf(cell.endMillis, windowEnd)
                        val cellLeft = widthOf(left - from)
                        val cellWidth = (widthOf(right - left) - Gap).coerceAtLeast(2.dp)
                        // Kept as it was, so a long press isn't lost when the time changes.
                        val hold by rememberUpdatedState(onHold)
                        Cell(
                            cell,
                            label = when {
                                cell.program != null -> cell.program?.title.orEmpty()
                                isRowLoading -> stringResource(R.string.loading)
                                else -> stringResource(R.string.no_listings)
                            },
                            isLoading = cell.program == null && isRowLoading,
                            isFaint = kind != null && cell.program?.kind != kind,
                            hasReminder = cell.program?.startMillis in remindedAt,
                            rowIndex = rowIndex,
                            shimmerPhase = shimmerPhase,
                            channelName = channel.channel.name,
                            now = now,
                            formatTime = formatTime,
                            timeScroll = timeScroll,
                            cellLeft = cellLeft,
                            cellWidth = cellWidth,
                            modifier = Modifier
                                .offset(x = cellLeft)
                                .width(cellWidth)
                                .then(if (cell == selected) Modifier.zIndex(1f).focusRequester(target) else Modifier),
                            onHold = { hold(cell) },
                            onWatch = { onWatch(cell) },
                        )
                    }
                }
            }
        }
    }
}

/** After the name, which is then in the same place whether or not there's a logo. Without one it's [app]'s picture. A logo that was missing is looked for again on coming back. */
@Composable
private fun Logo(channelId: Long, app: String?, cameUpAt: Long) {
    val pictures = LocalArt.current
    val appPictures = LocalAppArt.current
    val logo by produceState(pictures.cachedLogo(channelId), channelId, app, cameUpAt) {
        value = pictures.loadLogo(channelId) ?: app?.let { appPictures.load(it)?.image }
    }
    logo?.let { Image(it, contentDescription = null, Modifier.size(40.dp, 32.dp), contentScale = ContentScale.Fit) }
}

@Composable
private fun Cell(
    cell: GuideCell,
    label: String,
    isLoading: Boolean,
    isFaint: Boolean,
    hasReminder: Boolean,
    rowIndex: Int,
    shimmerPhase: Float,
    channelName: String,
    now: Long,
    formatTime: (Long) -> String,
    timeScroll: ScrollState?,
    cellLeft: Dp,
    cellWidth: Dp,
    modifier: Modifier,
    onHold: () -> Unit,
    onWatch: () -> Unit,
) {
    val program = cell.program
    val isOn = program?.isOn(now) == true
    val shape = RoundedCornerShape(6.dp)
    val description = listOfNotNull(
        channelName,
        label.ifEmpty { null },
        program?.let { "${formatTime(it.startMillis)}–${formatTime(it.endMillis)}" },
        if (hasReminder) stringResource(R.string.reminder_set) else null,
    ).joinToString(", ")
    Box(
        modifier
            .height(RowHeight)
            .selectable(6.dp, onLongClick = onHold, onClick = onWatch)
            .semantics { contentDescription = description }
            .then(
                when {
                    isLoading -> Modifier
                    program == null || isFaint -> Modifier.background(TellypadColors.Background, shape).border(1.dp, TellypadColors.OnNow, shape)
                    isOn -> Modifier.background(TellypadColors.OnNow, shape)
                    else -> Modifier.background(TellypadColors.OnLater, shape)
                },
            )
            .clip(shape)
            .then(if (isLoading) Modifier else Modifier.padding(horizontal = 8.dp)),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (isLoading) {
            SkeletonRowCells(rowIndex = rowIndex, shimmerPhase = shimmerPhase, modifier = Modifier.fillMaxSize())
        } else {
            val labelModifier = if (timeScroll != null) {
                Modifier.offset {
                    val scrolledPast = (timeScroll.value - cellLeft.roundToPx()).coerceAtLeast(0)
                    val maxShift = ((cellWidth - 16.dp).roundToPx() - 120.dp.roundToPx()).coerceAtLeast(0)
                    IntOffset(x = scrolledPast.coerceAtMost(maxShift), y = 0)
                }
            } else {
                Modifier
            }
            Row(labelModifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (hasReminder) {
                    Icon(painterResource(R.drawable.ic_notifications), contentDescription = null, Modifier.size(16.dp), tint = TellypadColors.Accent)
                }
                Text(
                    label,
                    fontSize = TextSize.Body,
                    fontWeight = if (isOn) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (program == null || isFaint) TellypadColors.TextSecondary else TellypadColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Why there's no guide, and [choices] of what to do about it, the first one selected. */
@Composable
fun GuideMessage(title: String, about: String?, choices: List<MenuItem>) {
    val first = remember { FocusRequester() }
    LaunchedEffect(title) { first.requestFocus() }
    Column(
        Modifier.fillMaxSize().padding(horizontal = Overscan.Horizontal, vertical = Overscan.Vertical),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, fontSize = TextSize.Display, fontWeight = FontWeight.SemiBold)
        if (about != null) {
            Text(about, fontSize = TextSize.Heading, color = TellypadColors.TextSecondary, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 440.dp))
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            choices.forEachIndexed { index, choice ->
                Text(
                    choice.label,
                    fontSize = TextSize.Heading,
                    modifier = Modifier
                        .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                        .selectable(TileCorner, onClick = choice.onClick)
                        .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                )
            }
        }
    }
}

/** Staggered placeholder cell widths (in half-hours) so loading rows mirror real guide rows. */
private val LoadingCellSpans = listOf(
    listOf(1f, 2f, 1.5f),
    listOf(1.5f, 1.5f, 1.5f),
    listOf(2f, 1f, 1.5f),
    listOf(1f, 1.5f, 2f),
)

@Composable
private fun rememberShimmerPhase(active: Boolean): Float {
    if (!active || !LocalShimmerEnabled.current) return 0.35f
    val context = LocalContext.current
    val animationsOn by produceState(initialValue = false, context) {
        value = withContext(Dispatchers.IO) {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        }
    }
    if (!animationsOn) return 0.35f
    val transition = rememberInfiniteTransition(label = "guide-shimmer")
    val phase by transition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "guide-shimmer-phase",
    )
    return phase
}

private fun shimmerBrush(phase: Float, base: Color, highlight: Color, spanPx: Float = 960f): Brush {
    val center = phase * spanPx
    val halfBand = spanPx * 0.22f
    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(center - halfBand, 0f),
        end = Offset(center + halfBand, 48f),
    )
}

@Composable
private fun SkeletonRowCells(rowIndex: Int, shimmerPhase: Float, modifier: Modifier = Modifier) {
    val cellShape = RoundedCornerShape(6.dp)
    val nowBrush = shimmerBrush(shimmerPhase, TellypadColors.Surface, TellypadColors.OnNow)
    val laterBrush = shimmerBrush(shimmerPhase, TellypadColors.OnLater, TellypadColors.Surface)
    val spans = LoadingCellSpans[rowIndex % LoadingCellSpans.size]
    Box(modifier.clipToBounds()) {
        var offsetHalfHours = 0f
        spans.forEachIndexed { cellIndex, span ->
            Box(
                Modifier
                    .offset(x = HalfHourWidth * offsetHalfHours)
                    .width((HalfHourWidth * span - Gap).coerceAtLeast(2.dp))
                    .height(RowHeight)
                    .background(if (cellIndex == 0) nowBrush else laterBrush, cellShape),
            )
            offsetHalfHours += span
        }
    }
}

/** Shown while channels and the first listings are being read. */
@Composable
fun GuideLoading(cameUpAt: Long, now: Long, formatTime: (Long) -> String) {
    val start = Guide.startAt(cameUpAt)
    val labelShape = RoundedCornerShape(4.dp)
    val shimmerPhase = rememberShimmerPhase(active = true)
    val titleBrush = shimmerBrush(shimmerPhase, TellypadColors.Surface, TellypadColors.OnNow, spanPx = 280f)
    val subBrush = shimmerBrush(shimmerPhase, TellypadColors.Panel, TellypadColors.Surface, spanPx = 280f)
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event -> event.key in Arrows },
    ) {
        val visibleRows = if (LocalContext.current.isTv) {
            Guide.ROWS
        } else {
            val rowsAreaHeight = (maxHeight - Overscan.Vertical - 85.dp - 42.dp).coerceAtLeast(RowHeight)
            ((rowsAreaHeight + Gap) / (RowHeight + Gap)).toInt().coerceIn(1, Guide.ROWS)
        }
        Column(Modifier.fillMaxSize().padding(top = Overscan.Vertical)) {
            Row(
                Modifier.fillMaxWidth().height(85.dp).padding(horizontal = Overscan.Horizontal),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.live_tv),
                        fontSize = TextSize.Display,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.loading),
                        fontSize = TextSize.Body,
                        color = TellypadColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(formatTime(now), fontSize = TextSize.Display, maxLines = 1, softWrap = false)
            }
            Times(start, formatTime)
            Box(Modifier.fillMaxSize()) {
                NowLine(now, start, visibleRows)
                Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
                    for (index in 0..visibleRows) {
                        Row(Modifier.height(RowHeight), verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                Modifier.padding(start = Overscan.Horizontal).width(ChannelWidth),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(Modifier.width(if (index % 2 == 0) 92.dp else 76.dp).height(12.dp).background(titleBrush, labelShape))
                                Box(Modifier.width(40.dp).height(10.dp).background(subBrush, labelShape))
                            }
                            SkeletonRowCells(
                                rowIndex = index,
                                shimmerPhase = shimmerPhase,
                                modifier = Modifier.padding(start = 8.dp).weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}
