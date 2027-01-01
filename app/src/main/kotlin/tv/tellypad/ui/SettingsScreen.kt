package tv.tellypad.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.tellypad.R

/** One setting, or a group of them. [value] is how it stands now, and [about] what it does. One of several to choose from is [chosen] instead. */
data class SettingItem(
    val title: String,
    val about: String?,
    val value: String,
    val onLongClick: (() -> Unit)? = null,
    @DrawableRes val icon: Int? = null,
    val chosen: Boolean = false,
    val onClick: () -> Unit,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(title: String, items: List<SettingItem>, start: Int = 0, about: String? = null, below: @Composable () -> Unit = {}) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }
    val spec = with(LocalDensity.current) { remember { KeepClearOfEdges(44.dp.toPx()) } }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Overscan.Horizontal, vertical = Overscan.Vertical)
                .widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                title,
                fontSize = TextSize.Display,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(bottom = 4.dp).semantics { heading() },
            )
            if (about != null) Text(about, fontSize = TextSize.Heading, color = TellypadColors.TextSecondary, modifier = Modifier.padding(bottom = 12.dp))
            items.forEachIndexed { index, item ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(if (index == start) Modifier.focusRequester(first) else Modifier)
                        .selectable(TileCorner, item.onLongClick, onClick = item.onClick)
                        .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (item.icon != null) Icon(painterResource(item.icon), contentDescription = null, Modifier.size(20.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.title, fontSize = TextSize.Heading, fontWeight = FontWeight.Medium)
                        if (item.about != null) Text(item.about, fontSize = TextSize.Secondary, color = TellypadColors.TextSecondary)
                    }
                    // A long list of names wraps up to two lines, leaving room for the title and fitting on one screen.
                    Text(
                        item.value,
                        Modifier.widthIn(max = 400.dp),
                        fontSize = TextSize.Heading,
                        color = TellypadColors.Accent,
                        textAlign = TextAlign.End,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.chosen) Icon(painterResource(R.drawable.ic_check), stringResource(R.string.chosen), Modifier.size(16.dp), tint = TellypadColors.Accent)
                }
            }
            below()
        }
    }
}
