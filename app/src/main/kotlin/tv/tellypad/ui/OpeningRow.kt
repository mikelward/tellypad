package tv.tellypad.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import tv.tellypad.R

/** One row of Home's cards. The [chevron] is in the margin after them, if there's more than they show. */
@Composable
internal fun <T> CardRow(
    cards: List<T>,
    keyOf: (T) -> String,
    margin: Dp,
    chevron: (@Composable () -> Unit)?,
    card: @Composable (index: Int, card: T) -> Unit,
) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = margin, end = if (chevron == null) margin else 0.dp)) {
        cards.forEachIndexed { index, it ->
            if (index > 0) Spacer(Modifier.width(CardGap))
            key(keyOf(it)) { card(index, it) }
        }
        // Beside the pictures, not the titles under them.
        if (chevron != null) Box(Modifier.width(maxOf(margin, ChevronSize)).height(CardWidth * (92f / 163)), Alignment.Center) { chevron() }
    }
}

/** What didn't fit in a row, on its page, [perLine] to a line. */
@Composable
internal fun <T> CardGrid(cards: List<T>, keyOf: (T) -> String, margin: Dp, perLine: Int, card: @Composable (T) -> Unit) {
    Column(Modifier.padding(horizontal = margin), verticalArrangement = Arrangement.spacedBy(CardGap)) {
        cards.chunked(perLine).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(CardGap)) { line.forEach { key(keyOf(it)) { card(it) } } }
        }
    }
}

/** The page that's past the end of a row, in front of Home. The chevron shows that Left goes back. */
@Composable
internal fun RowPage(
    title: String,
    isTv: Boolean,
    modifier: Modifier,
    backIsNext: () -> Boolean,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val back = @Composable { Chevron(R.drawable.ic_chevron_left, stringResource(R.string.back), backIsNext, onBack) }
    // Touches stop here, rather than go to Home behind it.
    Box(modifier.fillMaxSize().background(TellypadColors.Background).pointerInput(Unit) {}) {
        Column(Modifier.fillMaxSize().padding(top = Overscan.Vertical)) {
            Row(Modifier.padding(horizontal = Overscan.Horizontal), verticalAlignment = Alignment.CenterVertically) {
                if (!isTv) back()
                Text(title, fontSize = TextSize.Display, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
            }
            Column(
                // The space above is for the ring around the first line.
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 12.dp, bottom = Overscan.Vertical),
            ) { content() }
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

private val ChevronSize = 32.dp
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
