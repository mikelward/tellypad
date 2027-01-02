package tv.tellypad.ui

import android.view.KeyEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import tv.tellypad.data.LocalArt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.max
import tv.tellypad.R
import tv.tellypad.core.HomeSection

private val ScrolledOffPaint = Paint().apply {
    alpha = 0.55f
    colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.20f) })
}

/** Desaturates and dims cards marked to be hidden without triggering recomposition during scroll. */
internal fun Modifier.dimWhenScrolledOff(isMarked: () -> Boolean): Modifier = drawWithContent {
    if (!isMarked()) {
        drawContent()
        return@drawWithContent
    }
    val bleed = 16.dp.toPx()
    drawIntoCanvas { canvas ->
        canvas.saveLayer(Rect(-bleed, -bleed, size.width + bleed, size.height + bleed), ScrolledOffPaint)
        try {
            drawContent()
        } finally {
            canvas.restore()
        }
    }
}

/** Marks a scrolled-off card that will be hidden when the user leaves the row or page. */
@Composable
private fun BoxScope.PendingHideBadge(isMarked: () -> Boolean) {
    if (!isMarked()) return
    Box(
        Modifier
            .align(Alignment.TopEnd)
            .padding(4.dp)
            .background(Color.Black.copy(alpha = 0.72f), CircleShape)
            .padding(3.dp)
            .testTag("pending-hide-badge"),
    ) {
        Icon(
            painterResource(R.drawable.ic_delete),
            contentDescription = null,
            Modifier.size(14.dp),
            tint = TellypadColors.OnScrim,
        )
    }
}

@Composable
private fun TrackableCard(
    onPlaced: ((LayoutCoordinates) -> Unit)?,
    isMarkedHidden: (() -> Boolean)?,
    content: @Composable () -> Unit,
) {
    if (onPlaced == null && isMarkedHidden == null) {
        content()
        return
    }
    Box(if (onPlaced != null) Modifier.onPlaced(onPlaced) else Modifier) {
        Box(if (isMarkedHidden != null) Modifier.dimWhenScrolledOff(isMarkedHidden) else Modifier) {
            content()
        }
        if (isMarkedHidden != null) {
            PendingHideBadge(isMarkedHidden)
        }
    }
}

/** One row of Home's cards. The [chevron] is in the margin after them, if there's more than they show. */
@Composable
internal fun <T> CardRow(
    cards: List<T>,
    keyOf: (T) -> String,
    margin: Dp,
    chevron: (@Composable () -> Unit)?,
    onOpenPage: (() -> Unit)? = null,
    onScrollChanged: ((layoutInfo: LazyListLayoutInfo, isScrolling: Boolean) -> Unit)? = null,
    isMarkedHidden: ((T) -> Boolean)? = null,
    listState: LazyListState = rememberLazyListState(),
    onItemDisposed: ((String) -> Unit)? = null,
    preloadAhead: Int = 0,
    artUrlOf: ((T) -> String?)? = null,
    card: @Composable (index: Int, card: T) -> Unit,
) {
    val scrollChanged = rememberUpdatedState(onScrollChanged)
    val openOnDrag = rememberUpdatedState(onOpenPage)
    val dragThresholdPx = with(LocalDensity.current) { DragOpenThreshold.toPx() }
    val dragPastEnd = remember(onOpenPage != null, dragThresholdPx) {
        if (onOpenPage == null) {
            null
        } else {
            object : NestedScrollConnection {
                private var overscroll = 0f

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    if (available.x < 0f) {
                        overscroll += -available.x
                        if (overscroll >= dragThresholdPx) {
                            overscroll = 0f
                            openOnDrag.value?.invoke()
                        }
                    } else if (consumed.x > 0f || available.x > 0f) {
                        overscroll = 0f
                    }
                    return Offset.Zero
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    overscroll = 0f
                    return Velocity.Zero
                }
            }
        }
    }
    if (chevron == null) {
        LaunchedEffect(listState, onScrollChanged != null) {
            if (onScrollChanged == null) return@LaunchedEffect
            snapshotFlow {
                Triple(
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset,
                    listState.isScrollInProgress,
                )
            }.collect { (_, _, scrolling) ->
                scrollChanged.value?.invoke(listState.layoutInfo, scrolling)
            }
        }
        if (preloadAhead > 0 && artUrlOf != null) {
            val art = LocalArt.current
            val artUrlOfUpdated = rememberUpdatedState(artUrlOf)
            LaunchedEffect(listState, cards, preloadAhead) {
                withFrameNanos {}
                snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
                    .distinctUntilChanged()
                    .collectLatest { lastVisible ->
                        if (lastVisible == null) return@collectLatest
                        val from = lastVisible + 1
                        val to = minOf(cards.lastIndex, lastVisible + preloadAhead)
                        for (index in from..to) {
                            val url = artUrlOfUpdated.value(cards[index]) ?: continue
                            if (art.cached(url) == null) art.load(url)
                        }
                    }
            }
        }
        val cacheWindow = remember(preloadAhead > 0) {
            LazyLayoutCacheWindow(aheadFraction = if (preloadAhead > 0) 1f else 0f)
        }
        LazyRow(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (dragPastEnd != null) Modifier.nestedScroll(dragPastEnd) else Modifier),
            contentPadding = PaddingValues(start = margin, end = margin),
            horizontalArrangement = Arrangement.spacedBy(CardGap),
            cacheWindow = cacheWindow,
        ) {
            itemsIndexed(cards, key = { _, item -> keyOf(item) }) { index, item ->
                val itemKey = keyOf(item)
                if (onItemDisposed != null) {
                    DisposableEffect(itemKey) {
                        onDispose { onItemDisposed(itemKey) }
                    }
                }
                TrackableCard(
                    onPlaced = null,
                    isMarkedHidden = if (isMarkedHidden != null) ({ isMarkedHidden(item) }) else null,
                ) {
                    card(index, item)
                }
            }
        }
    } else {
        Row(
            Modifier
                .then(if (dragPastEnd != null) Modifier.nestedScroll(dragPastEnd) else Modifier)
                .horizontalScroll(rememberScrollState())
                .padding(start = margin, end = 0.dp),
        ) {
            cards.forEachIndexed { index, it ->
                if (index > 0) Spacer(Modifier.width(CardGap))
                val itemKey = keyOf(it)
                key(itemKey) {
                    TrackableCard(
                        onPlaced = null,
                        isMarkedHidden = if (isMarkedHidden != null) ({ isMarkedHidden(it) }) else null,
                    ) {
                        card(index, it)
                    }
                }
            }
            // Beside the pictures, not the titles under them.
            Box(Modifier.width(maxOf(margin, ChevronSize)).height(CardWidth * (92f / 163)), Alignment.Center) { chevron() }
        }
    }
}

private val DragOpenThreshold = 48.dp

/**
 * The pages past the ends of Home's rows, of which one at a time is drawn. It's drawn before it's opened, out
 * of sight and a line a frame, as drawing one takes a slow TV long enough to see.
 *
 * Opening one mustn't draw all of Home again either, so what changes then is read only when something is
 * pressed or selected, or in something small.
 */
@Stable
internal class RowPages {
    /** The sections that have one. */
    var available by mutableStateOf(emptySet<HomeSection>())

    /** The section with what's selected, if it has a page: the one that's likely to be opened. */
    var near by mutableStateOf<HomeSection?>(null)

    /** The one that's drawn, in front or not. */
    var drawn by mutableStateOf<HomeSection?>(null)
        private set

    /** How many of its lines are, or [ALL]. */
    var linesDrawn by mutableIntStateOf(0)
    val isReady get() = linesDrawn == ALL

    /** The one that was opened last, until it's closed. */
    var opened by mutableStateOf<HomeSection?>(null)
        private set

    /** Keys hidden from Home's row when opening [opened], so the page keeps starting at the next card. */
    var hiddenFromHome by mutableStateOf(emptySet<String>())
        private set

    /** What was pressed while the page wasn't ready. */
    private val kept = mutableListOf<KeyEvent>()

    /** The one in front of Home. It closes by itself once there's nothing left to go on it. */
    fun inFront(): HomeSection? = opened?.takeIf { it in available }

    /** It's in front, but there isn't everything to select yet. */
    val isOpening get() = inFront() != null && !isReady

    fun draw(section: HomeSection) {
        if (drawn == section) return
        drawn = section
        linesDrawn = 1
    }

    fun open(section: HomeSection, hiddenFromHome: Set<String> = emptySet()) {
        kept.clear()
        draw(section)
        this.hiddenFromHome = hiddenFromHome
        opened = section
    }

    fun close() {
        kept.clear()
        hiddenFromHome = emptySet()
        opened = null
    }

    /** Keeps a press for when there's somewhere for it to go. False if it's for something other than the page. */
    fun keep(event: androidx.compose.ui.input.key.KeyEvent): Boolean {
        if (event.key !in PageKeys) return false
        kept += event.nativeKeyEvent
        return true
    }

    fun takeKept(): List<KeyEvent> = kept.toList().also { kept.clear() }

    companion object {
        const val ALL = Int.MAX_VALUE
        private val PageKeys = OkKeys + setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)
    }
}

/** Draws [content] once it's the turn of its [line]. */
@Composable
private fun InTurn(line: Int, pages: RowPages, content: @Composable () -> Unit) {
    val isTurn by remember(line, pages) { derivedStateOf { line < pages.linesDrawn } }
    if (isTurn) content()
}

/** These tiles of a page, [perLine] to a line with [linesBefore] above them, each drawn in its turn. */
internal fun List<@Composable () -> Unit>.inTurn(perLine: Int, linesBefore: Int, pages: RowPages): List<@Composable () -> Unit> =
    mapIndexed { index, tile -> { InTurn(linesBefore + index / perLine, pages, tile) } }

/** Hides [content] from a screen reader unless it [isInFront], without drawing it again when that changes. */
@Composable
internal fun InFront(isInFront: () -> Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.then(if (isInFront()) Modifier else Modifier.clearAndSetSemantics {})) { content() }
}

/**
 * What didn't fit in a row, on its page, [perLine] to a line. When [anchorKey] is set, items
 * before it collapse into rows of [perLine] with the last kept row left sparse so [anchorKey]
 * and everything below keep their columns.
 */
@Composable
internal fun <T> CardGrid(
    cards: List<T>,
    keyOf: (T) -> String,
    margin: Dp,
    perLine: Int,
    pages: RowPages,
    anchorKey: String? = null,
    onCardPlaced: ((String, LayoutCoordinates) -> Unit)? = null,
    isMarkedHidden: ((T) -> Boolean)? = null,
    card: @Composable (T) -> Unit,
) {
    val gapPx = with(LocalDensity.current) { CardGap.roundToPx() }
    val rows = tv.tellypad.core.VideoScrolling.gridRows(cards, perLine, anchorKey, keyOf)
    val rowSizes = rows.map { it.size }
    Layout(
        content = {
            rows.forEachIndexed { rowIndex, row ->
                row.forEach { item ->
                    val itemKey = keyOf(item)
                    key(itemKey) {
                        InTurn(rowIndex, pages) {
                            TrackableCard(
                                onPlaced = if (onCardPlaced != null) ({ coords -> onCardPlaced(itemKey, coords) }) else null,
                                isMarkedHidden = if (isMarkedHidden != null) ({ isMarkedHidden(item) }) else null,
                            ) {
                                card(item)
                            }
                        }
                    }
                }
            }
        },
        modifier = Modifier.padding(horizontal = margin),
    ) { measurables, constraints ->
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(childConstraints) }
        val lines = buildList {
            var cursor = 0
            for (size in rowSizes) {
                if (cursor >= placeables.size) break
                val end = minOf(cursor + size, placeables.size)
                add(placeables.subList(cursor, end))
                cursor = end
            }
        }
        val rowWidths = lines.map { line -> line.sumOf { it.width } + gapPx * (line.size - 1).coerceAtLeast(0) }
        val rowHeights = lines.map { line -> line.maxOf { it.height } }
        val width = (rowWidths.maxOrNull() ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
        val totalHeight = rowHeights.sum() + gapPx * (lines.size - 1).coerceAtLeast(0)
        val height = totalHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var y = 0
            lines.forEachIndexed { rowIndex, line ->
                var x = 0
                line.forEach { placeable ->
                    placeable.placeRelative(x, y)
                    x += placeable.width + gapPx
                }
                y += rowHeights[rowIndex] + gapPx
            }
        }
    }
}

/** The page that's past the end of a row. It's at its top again once it [isAway]. The chevron shows that Left goes back. */
@Composable
internal fun RowPage(
    title: String,
    isTv: Boolean,
    isAway: () -> Boolean,
    backIsNext: () -> Boolean,
    onBack: () -> Unit,
    onScrollChanged: ((viewport: LayoutCoordinates, scrollValue: Int, isScrolling: Boolean) -> Unit)? = null,
    scroll: ScrollState = rememberScrollState(),
    content: @Composable () -> Unit,
) {
    val back = @Composable { Chevron(R.drawable.ic_chevron_left, stringResource(R.string.back), backIsNext, onBack) }
    var viewport by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val backOnSwipe = rememberUpdatedState(onBack)
    val awayNow = rememberUpdatedState(isAway)
    val scrollChanged = rememberUpdatedState(onScrollChanged)
    val swipeThresholdPx = with(LocalDensity.current) { DragOpenThreshold.toPx() }
    LaunchedEffect(scroll) { snapshotFlow(isAway).collect { if (it) scroll.scrollTo(0) } }
    LaunchedEffect(scroll, onScrollChanged != null) {
        if (onScrollChanged == null) return@LaunchedEffect
        snapshotFlow { scroll.value to scroll.isScrollInProgress }.collect { (value, scrolling) ->
            if (!awayNow.value()) {
                val coords = viewport?.takeIf { it.isAttached } ?: return@collect
                scrollChanged.value?.invoke(coords, value, scrolling)
            }
        }
    }
    // Touches stop here rather than go to Home behind it, and a left-to-right swipe goes back.
    Box(
        Modifier
            .fillMaxSize()
            .background(TellypadColors.Background)
            .pointerInput(swipeThresholdPx) {
                var dragged = 0f
                var closed = false
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragged = 0f
                        closed = false
                    },
                    onDragEnd = {
                        dragged = 0f
                        closed = false
                    },
                    onDragCancel = {
                        dragged = 0f
                        closed = false
                    },
                ) { _, dragAmount ->
                    if (closed || awayNow.value()) return@detectHorizontalDragGestures
                    if (dragAmount > 0f) {
                        dragged += dragAmount
                        if (dragged >= swipeThresholdPx) {
                            closed = true
                            dragged = 0f
                            backOnSwipe.value()
                        }
                    } else if (dragAmount < 0f) {
                        dragged = 0f
                    }
                }
            },
    ) {
        Column(Modifier.fillMaxSize().padding(top = Overscan.Vertical)) {
            Row(Modifier.padding(horizontal = Overscan.Horizontal), verticalAlignment = Alignment.CenterVertically) {
                if (!isTv) back()
                Text(title, fontSize = TextSize.Display, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
            }
            Box(Modifier.weight(1f).onPlaced { viewport = it }) {
                Column(
                    // The space above is for the ring around the first line.
                    Modifier.fillMaxSize().verticalScroll(scroll).padding(top = 12.dp, bottom = Overscan.Vertical),
                ) { content() }
            }
        }
        if (isTv) Box(Modifier.align(Alignment.CenterStart).width(Overscan.Horizontal), Alignment.Center) { back() }
    }
}

/** Points to a page, or back from it. Only a touch or a screen reader selects it: on the remote, it's Left or Right that goes there. */
@Composable
internal fun Chevron(icon: Int, description: String, isNext: () -> Boolean, onClick: () -> Unit) {
    Icon(
        painterResource(icon),
        contentDescription = description,
        Modifier.focusProperties { canFocus = false }.clickable(onClick = onClick).size(ChevronSize),
        tint = if (isNext()) TellypadColors.Accent else TellypadColors.TextSecondary,
    )
}

/**
 * Going [direction] from this, the tile at the edge, calls [go]. Holding the button down stops here, so it
 * takes another press. It's in [atEdge] while it's selected.
 */
internal fun Modifier.pastEdge(direction: Key, tile: String, atEdge: MutableState<String?>, go: () -> Unit): Modifier =
    onFocusChanged {
        if (it.hasFocus) atEdge.value = tile else if (atEdge.value == tile) atEdge.value = null
    }.onKeyEvent {
        if (it.key != direction || it.type != KeyEventType.KeyDown) return@onKeyEvent false
        if (it.repeatCount == 0) go()
        true
    }

internal val ChevronSize = 32.dp
internal val CardWidth = 134.dp
internal val CardGap = 12.dp

/**
 * Scrolls Home so that this section is at the top of the screen when something in it is selected, or as
 * near as still shows what's selected. The [isFirst] keeps what's above it on the screen too.
 */
internal data class SectionToTop(
    val isFirst: Boolean,
    /** How tall the screen is, in pixels, like the others. */
    val screen: Float,
    /** Space above the section. */
    val above: Float,
    /** Space above everything, which the first section's place doesn't count. */
    val margin: Float,
    /** Space below what's selected. */
    val below: Float,
) : ModifierNodeElement<SectionToTopNode>() {
    override fun create() = SectionToTopNode(this)
    override fun update(node: SectionToTopNode) { node.section = this }
    override fun InspectorInfo.inspectableProperties() { name = "sectionToTop" }
}

internal class SectionToTopNode(var section: SectionToTop) : Modifier.Node(), BringIntoViewModifierNode {
    override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        bringIntoView {
            val selected = boundsProvider()
            if (selected == null || !isAttached || !childCoordinates.isAttached) return@bringIntoView null
            val here = requireLayoutCoordinates()
            val bottom = selected.bottom + here.localPositionOf(childCoordinates, Offset.Zero).y
            val above = if (section.isFirst) here.positionInParent().y + section.margin else section.above
            val top = max(-above, bottom + section.below - section.screen)
            // A whole screen of it, which ScreenfulsToTop puts exactly there.
            Rect(0f, top, here.size.width.toFloat(), top + section.screen)
        }
    }
}

/** Scrolls a whole screenful, which [SectionToTop] asks for, to exactly where it says, and anything smaller as [other] does. */
@OptIn(ExperimentalFoundationApi::class)
internal class ScreenfulsToTop(private val other: BringIntoViewSpec) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        if (size >= containerSize - 1) offset else other.calculateScrollDistance(offset, size, containerSize)
}
