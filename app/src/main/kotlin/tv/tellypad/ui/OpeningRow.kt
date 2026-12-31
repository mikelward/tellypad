package tv.tellypad.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max

/** One row of Home's cards. [more] is after them, and [rest] is underneath, [perLine] to a line, while it's open. */
@Composable
internal fun <T> CardRow(
    cards: List<T>,
    rest: List<T>,
    keyOf: (T) -> String,
    margin: Dp,
    perLine: Int,
    more: (@Composable () -> Unit)?,
    onRestHeight: (Int) -> Unit,
    card: @Composable (index: Int, card: T) -> Unit,
) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = margin),
        horizontalArrangement = Arrangement.spacedBy(CardGap),
    ) {
        cards.forEachIndexed { index, it -> key(keyOf(it)) { card(index, it) } }
        more?.invoke()
    }
    if (rest.isNotEmpty()) {
        Column(Modifier.onSizeChanged { onRestHeight(it.height) }.padding(horizontal = margin)) {
            rest.chunked(perLine).forEachIndexed { line, inLine ->
                Row(Modifier.padding(top = CardGap), horizontalArrangement = Arrangement.spacedBy(CardGap)) {
                    inLine.forEachIndexed { index, it -> key(keyOf(it)) { card(cards.size + line * perLine + index, it) } }
                }
            }
        }
    }
}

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
            val above = if (section.isFirst) here.positionInParent().y else section.above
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
