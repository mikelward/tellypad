package tv.tellypad.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class MenuItem(
    val label: String,
    @param:DrawableRes val icon: Int? = null,
    val accent: Boolean = false,
    val onClick: () -> Unit,
) {
    constructor(label: String, onClick: () -> Unit) : this(label, icon = null, accent = false, onClick = onClick)
}

/** [heading] is null for choices that need none. */
data class MenuSection(val heading: String?, val items: List<MenuItem>)

/** A list of choices down the right-hand side, holding the selection until one is picked or Back. */
@Composable
fun SideMenu(title: String, items: List<MenuItem>, onDismiss: () -> Unit) {
    val isTv = LocalContext.current.isTv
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
                .padding(start = if (isTv) 32.dp else Overscan.Horizontal, end = Overscan.Horizontal, top = Overscan.Vertical, bottom = Overscan.Vertical)
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Top),
        ) {
            Text(
                title,
                fontSize = TextSize.Title,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            items.forEachIndexed { index, item ->
                SideMenuRow(item, if (index == 0) Modifier.focusRequester(first) else Modifier, verticalPadding = 12.dp)
            }
        }
    }
}

/** A sectioned side menu down the right-hand side, keeping choices grouped and compact. */
@Composable
fun SectionedSideMenu(title: String, sections: List<MenuSection>, onDismiss: () -> Unit) {
    val isTv = LocalContext.current.isTv
    val visibleSections = sections.filter { it.items.isNotEmpty() }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (visibleSections.isNotEmpty()) first.requestFocus()
    }
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize().background(TellypadColors.Background.copy(alpha = 0.6f)), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier
                .fillMaxHeight()
                .width(320.dp)
                .background(TellypadColors.Panel)
                .verticalScroll(rememberScrollState())
                .padding(start = if (isTv) 32.dp else Overscan.Horizontal, end = Overscan.Horizontal, top = Overscan.Vertical, bottom = Overscan.Vertical)
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Top),
        ) {
            Text(
                title,
                fontSize = TextSize.Title,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            var isFirstItem = true
            visibleSections.forEachIndexed { sectionIndex, section ->
                section.heading?.let { heading ->
                    Text(
                        heading,
                        fontSize = TextSize.Secondary,
                        fontWeight = FontWeight.Medium,
                        color = TellypadColors.TextSecondary,
                        modifier = Modifier
                            .padding(top = if (sectionIndex > 0) 8.dp else 4.dp)
                            .semantics { heading() },
                    )
                } ?: if (sectionIndex > 0) Spacer(Modifier.height(8.dp)) else Unit
                section.items.forEach { item ->
                    val modifier = if (isFirstItem) {
                        isFirstItem = false
                        Modifier.focusRequester(first)
                    } else {
                        Modifier
                    }
                    SideMenuRow(item, modifier, verticalPadding = 10.dp)
                }
            }
        }
    }
}

@Composable
private fun SideMenuRow(item: MenuItem, modifier: Modifier, verticalPadding: Dp) {
    val color = if (item.accent) TellypadColors.Accent else TellypadColors.Text
    if (item.icon == null) {
        Text(
            item.label,
            fontSize = TextSize.Heading,
            color = color,
            modifier = modifier
                .fillMaxWidth()
                .selectable(TileCorner, onClick = item.onClick)
                .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                .padding(horizontal = 16.dp, vertical = verticalPadding),
        )
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .selectable(TileCorner, onClick = item.onClick)
                .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
                .padding(horizontal = 16.dp, vertical = verticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painterResource(item.icon),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(18.dp),
            )
            Text(
                item.label,
                fontSize = TextSize.Heading,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
