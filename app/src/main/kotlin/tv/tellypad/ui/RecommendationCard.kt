package tv.tellypad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Color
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
import tv.tellypad.core.RecommendedTitle
import tv.tellypad.data.LocalArt

private val RecommendationCardWidth = 134.dp

/** A recommended film or show on Home, or one that [isSaved] for later, which a bookmark says. */
@Composable
fun RecommendationCard(
    item: RecommendedTitle,
    modifier: Modifier = Modifier,
    regionBadge: String? = null,
    regionDescription: String? = regionBadge,
    onLongClick: (() -> Unit)? = null,
    onFocus: () -> Unit = {},
    width: Dp = RecommendationCardWidth,
    isSaved: Boolean = false,
    isWatched: Boolean = false,
    onClick: () -> Unit,
) {
    val subtitle = listOfNotNull(
        item.serviceName.ifBlank { null },
        item.year?.ifBlank { null },
    ).joinToString(" · ")
    val description = listOfNotNull(
        item.title,
        subtitle.ifBlank { null },
        regionDescription?.ifBlank { null },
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
                val picture = recommendationPicture(item.art, item.packageName)
                if (picture != null) {
                    Image(picture, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
                if (!regionBadge.isNullOrBlank()) {
                    Text(
                        regionBadge,
                        fontSize = TextSize.Badge,
                        color = TellypadColors.OnScrim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(4.dp))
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
            Text(
                subtitle,
                fontSize = TextSize.Secondary,
                color = TellypadColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        CardCornerBadges(isSaved = isSaved, isWatched = isWatched)
    }
}

@Composable
private fun recommendationPicture(url: String?, packageName: String): ImageBitmap? {
    val art = LocalArt.current
    val appArt = LocalAppArt.current
    val picture by produceState(url?.let(art::cached), url, packageName) {
        value = url?.let { art.load(it) } ?: packageName.ifEmpty { null }?.let { appArt.load(it) }?.takeIf { it.fillsTile }?.image
    }
    return picture
}
