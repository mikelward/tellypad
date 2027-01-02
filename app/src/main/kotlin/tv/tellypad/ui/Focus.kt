package tv.tellypad.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val OkKeys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.ButtonA)

/** How far the ring reaches past what it surrounds. */
private val RingGap = 3.dp
private val RingWidth = 2.5.dp

/**
 * Something the remote can select, with a ring around it while it is: OK runs [onClick], and
 * holding OK runs [onLongClick].
 *
 * The keys are handled here because holding OK can put a menu under
 * the still-held button. Whatever is selected next must ignore the rest of that press, so only a
 * press that began here counts.
 */
@Composable
fun Modifier.selectable(
    corner: Dp,
    onLongClick: (() -> Unit)? = null,
    onFocus: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    var focused by remember { mutableStateOf(false) }
    val hold = remember { KeyHold() }
    val click by rememberUpdatedState(onClick)
    val longClick by rememberUpdatedState(onLongClick)
    val accent = TellypadColors.Accent
    return this
        .onFocusChanged {
            if (it.isFocused && !focused) onFocus?.invoke()
            focused = it.isFocused
            if (!focused) hold.pressed = false
        }
        .drawWithContent {
            drawContent()
            if (focused) {
                val out = (RingGap + RingWidth / 2).toPx()
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(-out, -out),
                    size = Size(size.width + 2 * out, size.height + 2 * out),
                    cornerRadius = CornerRadius(corner.toPx() + out),
                    style = Stroke(RingWidth.toPx()),
                )
            }
        }
        .onPreviewKeyEvent { event ->
            if (event.key !in OkKeys) return@onPreviewKeyEvent false
            when (event.type) {
                KeyEventType.KeyDown -> {
                    if (event.repeatCount == 0) {
                        hold.pressed = true
                    } else if (hold.pressed && longClick != null) {
                        // Android starts repeating a held key once it counts as a long press.
                        hold.pressed = false
                        longClick?.invoke()
                    }
                }
                KeyEventType.KeyUp -> if (hold.pressed) {
                    hold.pressed = false
                    if (!event.nativeKeyEvent.isCanceled) click()
                }
            }
            true
        }
        // Not combinedClickable: it can't be selected once a mouse or an air remote has been used.
        .focusable()
        .pointerInput(onLongClick != null) {
            detectTapGestures(
                onLongPress = if (longClick == null) null else ({ longClick?.invoke() }),
                onTap = { click() },
            )
        }
        .semantics(mergeDescendants = true) {
            role = Role.Button
            onClick { click(); true }
            if (onLongClick != null) onLongClick { longClick?.invoke(); true }
        }
}

internal class KeyHold(var pressed: Boolean = false)

internal val KeyEvent.repeatCount: Int get() = nativeKeyEvent.repeatCount

/** Scrolls just far enough to keep what's selected [margin] pixels clear of the edges. */
@OptIn(ExperimentalFoundationApi::class)
class KeepClearOfEdges(private val margin: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val before = offset - margin
        val after = offset + size + margin - containerSize
        return when {
            before < 0 -> before
            after > 0 -> minOf(after, before)
            else -> 0f
        }
    }
}
