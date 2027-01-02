package tv.tellypad.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.tellypad.R
import tv.tellypad.core.Home
import tv.tellypad.core.TvApp

val TileCorner = 8.dp

/** An app: its banner or rectangular adaptive icon, a centered legacy icon, or its name when it has no art. */
@Composable
fun AppTile(
    app: TvApp,
    modifier: Modifier = Modifier,
    regionName: String? = null,
    regionDescription: String? = regionName,
    onLongClick: (() -> Unit)? = null,
    onFocus: () -> Unit = {},
    onClick: () -> Unit,
) {
    if (app.packageName == Home.LIVE_TV) return LiveTvTile(app.label, modifier, onLongClick, onFocus, onClick)
    // Without its label, an app with the same name and icon as another looks just like it.
    val labelShown = app.isToldApart
    // What tells it apart comes last, so it mustn't be cut off.
    val labelLines = if (app.isToldApart) 2 else 1
    val loader = LocalAppArt.current
    val art by produceState(loader.cached(app.packageName), app.packageName, loader) { value = loader.load(app.packageName) }
    val description = if (regionDescription.isNullOrBlank()) app.label else "${app.label}, $regionDescription"
    Tile(description, modifier, TellypadColors.Surface, onLongClick, onFocus, onClick) {
        Box(Modifier.fillMaxSize()) {
            val shown = art
            val regionInLabelRow = shown != null && shown.fillsTile && !shown.isBanner && labelShown
            when {
                shown == null -> {
                    Box(Modifier.fillMaxSize().padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                        TileLabel(app.label, maxLines = if (regionName.isNullOrBlank()) 2 else labelLines)
                    }
                }
                shown.fillsTile -> {
                    Image(shown.image, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    if (!shown.isBanner && labelShown) {
                        Row(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))),
                                )
                                .padding(horizontal = 4.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TileLabel(app.label, maxLines = labelLines, modifier = Modifier.weight(1f), color = TellypadColors.OnScrim)
                            if (!regionName.isNullOrBlank()) {
                                RegionTileBadge(regionName)
                            }
                        }
                    }
                }
                labelShown -> {
                    Column(
                        Modifier.fillMaxSize().padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Image(shown.image, contentDescription = null, Modifier.size(if (app.isToldApart) 16.dp else 24.dp))
                        TileLabel(app.label, maxLines = labelLines)
                    }
                }
                else -> {
                    Image(
                        shown.image,
                        contentDescription = null,
                        Modifier.fillMaxSize().padding(8.dp),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
            if (!regionInLabelRow && !regionName.isNullOrBlank()) {
                RegionTileBadge(regionName, Modifier.align(Alignment.BottomEnd).padding(4.dp))
            }
        }
    }
}

@Composable
private fun RegionTileBadge(regionName: String, modifier: Modifier = Modifier) {
    Text(
        regionName,
        fontSize = TextSize.Badge,
        color = TellypadColors.OnScrim,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** Tellypad's own guide, which looks like an app but has no banner of its own. */
@Composable
private fun LiveTvTile(label: String, modifier: Modifier, onLongClick: (() -> Unit)?, onFocus: () -> Unit, onClick: () -> Unit) {
    Tile(label, modifier, TellypadColors.LiveTv, onLongClick, onFocus, onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(R.drawable.ic_live_tv), contentDescription = null, Modifier.size(24.dp), tint = TellypadColors.OnLiveTv)
            TileLabel(label, maxLines = 1)
        }
    }
}

/** A tile that opens settings, told apart from apps by its color, and [kind] where they're mixed. */
@Composable
fun SettingTile(
    label: String,
    modifier: Modifier = Modifier,
    kind: String? = null,
    onFocus: () -> Unit = {},
    onClick: () -> Unit,
) {
    Tile(label, modifier, TellypadColors.SettingTile, onLongClick = null, onFocus = onFocus, onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            TileLabel(label, maxLines = 2)
            if (kind != null) Text(kind, fontSize = TextSize.Badge)
        }
    }
}

@Composable
private fun Tile(
    label: String,
    modifier: Modifier,
    color: Color,
    onLongClick: (() -> Unit)?,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .selectable(TileCorner, onLongClick, onFocus, onClick)
            .semantics { contentDescription = label }
            .clip(RoundedCornerShape(TileCorner))
            .background(color),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun TileLabel(
    label: String,
    maxLines: Int,
    modifier: Modifier = Modifier,
    color: Color = TellypadColors.Text,
) {
    Text(
        label,
        fontSize = TextSize.Body,
        fontWeight = FontWeight.Bold,
        color = color,
        textAlign = TextAlign.Center,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(horizontal = 4.dp),
    )
}

/** A rounded button in the top bar; collapses to a circular button when [label] is null or [compact] is true. */
@Composable
fun TopBarButton(
    @DrawableRes icon: Int?,
    label: String?,
    modifier: Modifier = Modifier,
    color: Color = TellypadColors.Text,
    contentDescription: String? = null,
    compact: Boolean = false,
    /** Shorter fallback for [label] used only when [label] (plus [suffix]) would overflow. */
    shortLabel: String? = null,
    /** Trailing text (such as " · 92%") that stays whole while [label] ellipsizes first. */
    suffix: String? = null,
    onFocus: () -> Unit = {},
    onClick: () -> Unit,
) {
    Row(
        modifier
            .height(TopBarHeight)
            .widthIn(min = TopBarHeight)
            .selectable(TopBarHeight / 2, onFocus = onFocus, onClick = onClick)
            .semantics {
                if (contentDescription != null && (label == null || icon == null)) {
                    this.contentDescription = contentDescription
                }
            }
            .background(TellypadColors.Surface, RoundedCornerShape(TopBarHeight / 2))
            .padding(
                horizontal = when {
                    label == null -> 0.dp
                    compact -> 10.dp
                    else -> 16.dp
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (icon != null && label != null) Arrangement.spacedBy(8.dp) else Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(if (label == null) 20.dp else 18.dp))
        }
        if (label != null) {
            TopBarLabel(label, shortLabel, suffix, color)
        }
    }
}

@Composable
private fun TopBarLabel(
    label: String,
    shortLabel: String?,
    suffix: String?,
    color: Color,
) {
    if (shortLabel == null && suffix == null) {
        Text(
            label,
            fontSize = TextSize.Heading,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 300.dp),
        )
        return
    }
    if (shortLabel == null) {
        TopBarLabelWithSuffix(label, suffix!!, color)
        return
    }
    BoxWithConstraints(Modifier.widthIn(max = 300.dp)) {
        val measurer = rememberTextMeasurer()
        val style = LocalTextStyle.current.copy(fontSize = TextSize.Heading)
        val fullWidth = measurer.measure(label, style = style, maxLines = 1, softWrap = false).size.width
        val suffixWidth = suffix?.let { measurer.measure(it, style = style, maxLines = 1, softWrap = false).size.width } ?: 0
        val shownLabel = if (constraints.hasBoundedWidth && fullWidth + suffixWidth > constraints.maxWidth) {
            shortLabel
        } else {
            label
        }
        if (suffix != null) {
            TopBarLabelWithSuffix(shownLabel, suffix, color)
        } else {
            Text(
                shownLabel,
                fontSize = TextSize.Heading,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TopBarLabelWithSuffix(
    label: String,
    suffix: String,
    color: Color,
) {
    Row(
        modifier = Modifier
            .widthIn(max = 300.dp)
            .clearAndSetSemantics { text = AnnotatedString("$label$suffix") },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            fontSize = TextSize.Heading,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            suffix,
            fontSize = TextSize.Heading,
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** A circular icon button in the top bar. */
@Composable
fun TopBarIconButton(
    @DrawableRes icon: Int,
    label: String,
    modifier: Modifier = Modifier,
    /** A dot on the icon's corner: there's something new behind it. [label] says what. */
    dot: Boolean = false,
    onFocus: () -> Unit = {},
    onClick: () -> Unit,
) {
    Box(
        modifier
            .size(TopBarHeight)
            .selectable(TopBarHeight / 2, onFocus = onFocus, onClick = onClick)
            .semantics { contentDescription = label }
            .background(TellypadColors.Surface, RoundedCornerShape(TopBarHeight / 2)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp))
        if (dot) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 8.dp)
                    .size(12.dp)
                    .background(TellypadColors.Surface, CircleShape)
                    .padding(2.dp)
                    .background(TellypadColors.Accent, CircleShape),
            )
        }
    }
}

val TopBarHeight = 44.dp

/** A circular colored avatar with the profile's initial, used in the top bar and switcher menu. */
@Composable
fun ProfileAvatar(
    initial: String,
    colorSlot: Int,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 32.dp,
    fontSize: androidx.compose.ui.unit.TextUnit = TextSize.Heading,
) {
    val color = TellypadColors.ProfileColors[colorSlot.coerceIn(0, TellypadColors.ProfileColors.lastIndex)]
    Box(
        modifier
            .size(size)
            .background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initial,
            fontSize = fontSize,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
        )
    }
}

/** A pill profile button in the top bar showing the active profile's colored avatar and full name. */
@Composable
fun TopBarProfileButton(
    profile: tv.tellypad.core.UserProfile,
    contentDescription: String,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit = {},
    onClick: () -> Unit,
) {
    Row(
        modifier
            .height(TopBarHeight)
            .selectable(TopBarHeight / 2, onFocus = onFocus, onClick = onClick)
            .semantics(mergeDescendants = true) { this.contentDescription = contentDescription }
            .background(TellypadColors.Surface, RoundedCornerShape(TopBarHeight / 2))
            .padding(start = 6.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ProfileAvatar(
            initial = profile.initial,
            colorSlot = profile.colorSlot,
            size = 32.dp,
            fontSize = TextSize.Body,
        )
        Text(
            profile.name,
            fontSize = TextSize.Heading,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 128.dp),
        )
    }
}

