package tv.tellypad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tv.tellypad.R
import tv.tellypad.core.WatchItem
import tv.tellypad.data.LocalArt


/**
 * Something to go back to: its picture and how far through it is. With [isSaved], a bookmark says it's in Watch later. With [showDetails], a line under
 * its name says which app it's in, its region and how much is left; without, only a badge says the region.
 */
@Composable
fun WatchCard(
    item: WatchItem,
    appName: String,
    modifier: Modifier = Modifier,
    regionName: String? = null,
    regionDescription: String? = regionName,
    onLongClick: (() -> Unit)? = null,
    onFocus: () -> Unit = {},
    width: Dp = CardWidth,
    isSaved: Boolean = false,
    isWatched: Boolean = false,
    showDetails: Boolean = false,
    onClick: () -> Unit,
) {
    val details = listOfNotNull(appName.ifEmpty { null }, regionName?.ifBlank { null }, status(item)).joinToString(" · ")
    val spokenDetails = listOfNotNull(appName.ifEmpty { null }, regionDescription?.ifBlank { null }, status(item)).joinToString(" · ")
    val description = listOfNotNull(
        "${item.title}, $spokenDetails",
        if (isWatched) stringResource(R.string.watched) else null,
        if (isSaved) stringResource(R.string.watch_later) else null,
    ).joinToString(", ")
    Box(Modifier.width(width)) {
        Column(Modifier.fillMaxWidth().dimWhenScrolledOff { isWatched }) {
            Box(
                modifier
                    .fillMaxWidth()
                    .aspectRatio(163f / 92)
                    .selectable(TileCorner, onLongClick, onFocus, onClick)
                    .semantics { contentDescription = description }
                    .clip(RoundedCornerShape(TileCorner))
                    .background(TellypadColors.Surface),
            ) {
                val picture = picture(item)
                if (picture != null) {
                    Image(picture, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
                item.progress?.let {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(it).height(4.dp).background(TellypadColors.Accent))
                }
                if (!showDetails && !regionName.isNullOrBlank()) {
                    Text(
                        regionName,
                        fontSize = TextSize.Badge,
                        color = TellypadColors.OnScrim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.72f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                item.title,
                fontSize = TextSize.Body,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (showDetails) {
                Text(details, fontSize = TextSize.Secondary, color = TellypadColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        CardCornerBadges(isSaved = isSaved, isWatched = isWatched)
    }
}

/** The picture the app gave, or the app's own. */
@Composable
private fun picture(item: WatchItem): ImageBitmap? {
    val art = LocalArt.current
    val appArt = LocalAppArt.current
    val picture by produceState(item.art?.let(art::cached), item.art, item.packageName) {
        value = item.art?.let { art.load(it) } ?: appArt.load(item.packageName)?.takeIf { it.fillsTile }?.image
    }
    return picture
}

@Composable
private fun status(item: WatchItem): String? {
    if (item.isNew) return stringResource(R.string.new_episode)
    return item.minutesLeft?.let { timeLeft(it) }
}

@Composable
internal fun timeLeft(minutes: Int): String =
    if (minutes < 60) stringResource(R.string.minutes_left, minutes) else stringResource(R.string.hours_left, minutes / 60, minutes % 60)
