package tv.tellypad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import tv.tellypad.R
import tv.tellypad.core.Guide
import tv.tellypad.core.GuideCell
import tv.tellypad.core.GuideChannel
import tv.tellypad.core.GuideWindow
import tv.tellypad.core.LiveChannel
import tv.tellypad.data.LocalArt

interface GuideActions {
    fun watch(channel: LiveChannel)
    fun setAtTop(channel: GuideChannel, top: Boolean)
    fun hide(channel: GuideChannel)
    fun showHidden()
}

private val ChannelWidth = 140.dp
private val HalfHourWidth = 220.dp
private val RowHeight = 46.dp
private val Gap = 4.dp

/** How much time the screen has room for, and a little more that runs off the edge. */
private const val TIME_DRAWN = 4 * Guide.HALF_HOUR

private fun widthOf(millis: Long): Dp = HalfHourWidth * (millis.toFloat() / Guide.HALF_HOUR)

/**
 * The guide: channels down, time across, and about what's selected at the top. It begins at
 * the half hour that [cameUpAt] is in, and starts from there again when that changes. [channels] are
 * in the order to show, and those whose keys are in [top] were put there.
 */
@Composable
fun GuideScreen(
    channels: List<GuideChannel>,
    cameUpAt: Long,
    now: Long,
    formatTime: (Long) -> String,
    actions: GuideActions,
    /** What's under a channel's name besides its number: its region, or the app it's from. */
    sources: Map<String, String> = emptyMap(),
    top: List<String> = emptyList(),
    hasHidden: Boolean = false,
) {
    if (channels.isEmpty()) return
    val start = Guide.startAt(cameUpAt)
    var selectedId by remember { mutableStateOf(channels.first().channel.id) }
    var lastRow by remember { mutableStateOf(0) }
    // Coming back, however soon, starts again from what's on now.
    var at by remember(cameUpAt) { mutableStateOf(cameUpAt) }
    var firstRow by remember { mutableStateOf(0) }
    var firstTime by remember(cameUpAt) { mutableStateOf(start) }
    var menuFor by remember { mutableStateOf<GuideChannel?>(null) }
    val target = remember { FocusRequester() }

    // A channel that's hidden or gone leaves its place selected.
    val row = lastRow.takeIf { channels.getOrNull(it)?.channel?.id == selectedId }
        ?: channels.indexOfFirst { it.channel.id == selectedId }.takeIf { it >= 0 } ?: lastRow.coerceAtMost(channels.lastIndex)
    val selected = channels[row]
    val end = start + Guide.LENGTH
    val cells = remember(selected, start) { Guide.cells(selected.programs, start, end) }
    val cellIndex = Guide.indexAt(cells, at)
    val cell = cells[cellIndex]
    val shown = Guide.show(GuideWindow(firstRow, firstTime), row, at, start)

    fun select(newRow: Int, newAt: Long) {
        selectedId = channels[newRow].channel.id
        lastRow = newRow
        at = newAt
    }

    LaunchedEffect(channels, row, cell.startMillis, menuFor, shown) {
        selectedId = selected.channel.id
        lastRow = row
        firstRow = shown.firstRow
        firstTime = shown.startMillis
        if (menuFor == null) target.requestFocus()
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(top = Overscan.Vertical)) {
            About(selected, cell, now, formatTime)
            Times(shown.startMillis, formatTime)
            Box(
                Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { event ->
                        val move = event.key
                        if (move !in Arrows) return@onPreviewKeyEvent false
                        if (event.type == KeyEventType.KeyDown) {
                            when (move) {
                                Key.DirectionUp -> if (row > 0) select(row - 1, at)
                                Key.DirectionDown -> if (row < channels.lastIndex) select(row + 1, at)
                                Key.DirectionLeft -> cells.getOrNull(cellIndex - 1)?.let { select(row, Guide.timeIn(it, now)) }
                                else -> cells.getOrNull(cellIndex + 1)?.let { select(row, Guide.timeIn(it, now)) }
                            }
                        }
                        // Always handled: a press at the edge mustn't take the selection out of the guide.
                        true
                    },
            ) {
                NowLine(now, shown.startMillis)
                Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
                    // One more than fits, so that it's clear there's more below.
                    for (index in shown.firstRow..minOf(shown.firstRow + Guide.ROWS, channels.lastIndex)) {
                        val channel = channels[index]
                        key(channel.channel.id) {
                            GuideRow(
                                channel = channel,
                                source = sources[channel.channel.packageName],
                                cells = if (index == row) cells else remember(channel, start) { Guide.cells(channel.programs, start, end) },
                                from = shown.startMillis,
                                now = now,
                                formatTime = formatTime,
                                selected = cell.takeIf { index == row },
                                target = target,
                                onHold = {
                                    // What's already selected stays put, wherever in it the guide is.
                                    if (index != row || it != cell) select(index, Guide.timeIn(it, now))
                                    menuFor = channel
                                },
                            ) { actions.watch(channel.channel) }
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
                    add(item(stringResource(R.string.watch)) { actions.watch(about.channel) })
                    if (about.key in top) {
                        add(item(stringResource(R.string.move_back)) { actions.setAtTop(about, false) })
                    }
                    if (about.key != channels.first().key) {
                        add(item(stringResource(R.string.move_to_top)) { actions.setAtTop(about, true) })
                    }
                    add(item(stringResource(R.string.hide_channel)) { actions.hide(about) })
                    if (hasHidden) add(item(stringResource(R.string.show_hidden_channels), actions::showHidden))
                },
                onDismiss = { menuFor = null },
            )
        }
    }
}

private val Arrows = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

/** What's selected. Always the same height, so moving about the guide doesn't move it. */
@Composable
private fun About(channel: GuideChannel, cell: GuideCell, now: Long, formatTime: (Long) -> String) {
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
                channel.programs != null -> stringResource(R.string.no_listings)
                else -> ""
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

/** Behind the programs, so that it never crosses out a title. */
@Composable
private fun NowLine(now: Long, from: Long) {
    if (now < from) return
    Box(Modifier.offset(x = Overscan.Horizontal + ChannelWidth + 8.dp + widthOf(now - from) - 4.dp, y = (-8).dp)) {
        Box(Modifier.size(8.dp).background(TellypadColors.Accent, CircleShape))
        Box(Modifier.offset(x = 3.dp).width(2.dp).height((RowHeight + Gap) * (Guide.ROWS + 1)).background(TellypadColors.Accent))
    }
}

@Composable
private fun GuideRow(
    channel: GuideChannel,
    source: String?,
    cells: List<GuideCell>,
    from: Long,
    now: Long,
    formatTime: (Long) -> String,
    selected: GuideCell?,
    target: FocusRequester,
    onHold: (GuideCell) -> Unit,
    onWatch: () -> Unit,
) {
    // Over its neighbors, which would cut into the ring around what's selected.
    Row(Modifier.zIndex(if (selected != null) 1f else 0f).height(RowHeight), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.padding(start = Overscan.Horizontal).width(ChannelWidth)) {
            Text(channel.channel.name, fontSize = TextSize.Heading, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val details = listOfNotNull(channel.channel.number, source).joinToString(" · ")
            if (details.isNotEmpty()) {
                Text(details, fontSize = TextSize.Secondary, color = TellypadColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.padding(start = 8.dp).weight(1f)) {
            for (cell in cells) {
                if (cell.endMillis <= from || cell.startMillis >= from + TIME_DRAWN) continue
                key(cell.startMillis) {
                    val left = maxOf(cell.startMillis, from)
                    val right = minOf(cell.endMillis, from + TIME_DRAWN)
                    // Kept as it was, so a long press isn't lost when the time changes.
                    val hold by rememberUpdatedState(onHold)
                    Cell(
                        cell,
                        label = when {
                            cell.program != null -> cell.program?.title.orEmpty()
                            channel.programs != null -> stringResource(R.string.no_listings)
                            // Still being read.
                            else -> ""
                        },
                        channelName = channel.channel.name,
                        now = now,
                        formatTime = formatTime,
                        modifier = Modifier
                            .offset(x = widthOf(left - from))
                            .width((widthOf(right - left) - Gap).coerceAtLeast(2.dp))
                            .then(if (cell == selected) Modifier.zIndex(1f).focusRequester(target) else Modifier),
                        onHold = { hold(cell) },
                        onWatch = onWatch,
                    )
                }
            }
        }
    }
}

@Composable
private fun Cell(
    cell: GuideCell,
    label: String,
    channelName: String,
    now: Long,
    formatTime: (Long) -> String,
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
    ).joinToString(", ")
    Box(
        modifier
            .height(RowHeight)
            .selectable(6.dp, onLongClick = onHold, onClick = onWatch)
            .semantics { contentDescription = description }
            .then(
                when {
                    program == null -> Modifier.background(TellypadColors.Background, shape).border(1.dp, TellypadColors.OnNow, shape)
                    isOn -> Modifier.background(TellypadColors.OnNow, shape)
                    else -> Modifier.background(TellypadColors.OnLater, shape)
                },
            )
            .clip(shape)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            label,
            fontSize = TextSize.Body,
            fontWeight = if (isOn) FontWeight.SemiBold else FontWeight.Normal,
            color = if (program == null) TellypadColors.TextSecondary else TellypadColors.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
            Text(about, fontSize = TextSize.Heading, color = TellypadColors.TextSecondary, textAlign = TextAlign.Center, modifier = Modifier.width(440.dp))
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
