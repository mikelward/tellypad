package tv.tellypad.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class MenuItem(val label: String, val onClick: () -> Unit)

/** A list of choices down the right-hand side, holding the selection until one is picked or Back. */
@Composable
fun SideMenu(title: String, items: List<MenuItem>, notes: List<String> = emptyList(), onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize().background(TellypadColors.Background.copy(alpha = 0.6f)), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier
                .fillMaxHeight()
                .width(320.dp)
                .background(TellypadColors.Panel)
                .verticalScroll(rememberScrollState())
                .padding(start = 32.dp, end = Overscan.Horizontal, top = Overscan.Vertical, bottom = Overscan.Vertical)
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        ) {
            Text(
                title,
                fontSize = TextSize.Title,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            notes.forEach { note ->
                Text(
                    note,
                    fontSize = TextSize.Body,
                    color = TellypadColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            items.forEachIndexed { index, item ->
                Text(
                    item.label,
                    fontSize = TextSize.Heading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                        .selectable(TileCorner, onClick = item.onClick)
                        .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}
