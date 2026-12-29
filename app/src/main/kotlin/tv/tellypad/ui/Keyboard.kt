package tv.tellypad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tv.tellypad.R

private val KeyWidth = 55.5.dp
private val KeyHeight = 39.dp
private val KeyGap = 5.dp
private val SwitchWidth = 90.dp
private val TvKeyboardWidth = 180.dp

private val Letters = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
private val Symbols = listOf("1234567890", "-&':.,!?+", "/()@#$%")

/**
 * A QWERTY keyboard for the remote. [selected] is given to the last key used, to come back to.
 * Up from the top row goes to [above], the best result, however far along the row it's pressed.
 * Left and Right go around the ends of a row. Holding Delete calls [onClear].
 */
@Composable
fun Keyboard(
    selected: FocusRequester,
    above: FocusRequester,
    onType: (String) -> Unit,
    onDelete: () -> Unit,
    onClear: () -> Unit,
    onTvKeyboard: () -> Unit,
) {
    var symbols by rememberSaveable { mutableStateOf(false) }
    var last by rememberSaveable { mutableStateOf("g") }
    val rows = if (symbols) Symbols else Letters
    val current = if (last.length > 1 || rows.any { last in it }) last else SWITCH
    val starts = remember { List(Letters.size + 1) { FocusRequester() } }
    val ends = remember { List(Letters.size + 1) { FocusRequester() } }
    fun Modifier.startOf(row: Int) = focusRequester(starts[row]).focusProperties { start = ends[row] }
    fun Modifier.endOf(row: Int) = focusRequester(ends[row]).focusProperties { end = starts[row] }

    @Composable
    fun Key(id: String, label: String, width: Dp, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
        Box(
            modifier
                .width(width)
                .height(KeyHeight)
                .then(if (id == current) Modifier.focusRequester(selected) else Modifier)
                .selectable(TileCorner, onLongClick = onLongClick, onFocus = { last = id }, onClick = onClick)
                .background(TellypadColors.Key, RoundedCornerShape(TileCorner)),
            contentAlignment = Alignment.Center,
        ) { Text(label, fontSize = TextSize.Title) }
    }

    Column(
        Modifier.fillMaxWidth().background(TellypadColors.Panel).padding(top = 12.dp, bottom = Overscan.Vertical),
        verticalArrangement = Arrangement.spacedBy(KeyGap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        rows.forEachIndexed { index, row ->
            // The bottom row is shifted right, as on a real keyboard, and ends with Delete.
            val start = if (index == 2) KeyWidth + KeyGap else 0.dp
            Row(Modifier.padding(start = start), horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
                row.forEachIndexed { column, char ->
                    val key = char.toString()
                    var modifier: Modifier = if (index == 0) Modifier.focusProperties { up = above } else Modifier
                    if (column == 0) modifier = modifier.startOf(index)
                    if (column == row.lastIndex && index != 2) modifier = modifier.endOf(index)
                    Key(key, key, KeyWidth, modifier) { onType(key) }
                }
                if (index == 2) {
                    Key(DELETE, stringResource(R.string.delete), KeyWidth * 2 + KeyGap, Modifier.endOf(index), onLongClick = onClear, onClick = onDelete)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
            Key(SWITCH, if (symbols) "abc" else "123", SwitchWidth, Modifier.startOf(rows.size)) { symbols = !symbols }
            Key(SPACE, stringResource(R.string.space), KeyWidth * 10 + KeyGap * 7 - SwitchWidth - TvKeyboardWidth) { onType(" ") }
            Key(TV_KEYBOARD, stringResource(R.string.use_tv_keyboard), TvKeyboardWidth, Modifier.endOf(rows.size), onClick = onTvKeyboard)
        }
    }
}

private const val DELETE = "delete"
private const val SWITCH = "switch"
private const val SPACE = "space"
private const val TV_KEYBOARD = "tv keyboard"
