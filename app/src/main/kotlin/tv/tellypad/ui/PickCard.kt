package tv.tellypad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tv.tellypad.R

/** The Live TV button first in Sports and Live. */
@Composable
internal fun LiveTvCard(row: String, modifier: Modifier = Modifier, onFocus: () -> Unit = {}, onClick: () -> Unit) {
    val label = stringResource(R.string.live_tv)
    IconCard(R.drawable.ic_live_tv, label, modifier, "$label, $row", onFocus = onFocus, onClick = onClick)
}

/** The dice first in a row, which picks something from it. */
@Composable
internal fun PickCard(row: String, modifier: Modifier = Modifier, onFocus: () -> Unit = {}, onClick: () -> Unit) =
    IconCard(R.drawable.ic_casino, stringResource(R.string.pick_for_me), modifier, "${stringResource(R.string.pick_for_me)}, $row", onFocus = onFocus, onClick = onClick)

/** The way to everything of [row]'s in Watch later, after what it shows of it. */
@Composable
internal fun SeeAllCard(row: String, modifier: Modifier = Modifier, onFocus: () -> Unit = {}, onClick: () -> Unit) {
    val label = stringResource(R.string.see_all)
    IconCard(R.drawable.ic_bookmark, label, modifier, "$label, ${stringResource(R.string.watch_later)}, $row", onFocus, onClick)
}

/** A tile in a row that isn't something to watch: as big as the cards beside it. */
@Composable
private fun IconCard(
    icon: Int,
    label: String,
    modifier: Modifier,
    description: String,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    Column(Modifier.width(CardWidth)) {
        Box(
            modifier
                .fillMaxWidth()
                .aspectRatio(163f / 92)
                .selectable(TileCorner, onFocus = onFocus, onClick = onClick)
                .semantics { contentDescription = description }
                .background(TellypadColors.SettingTile, RoundedCornerShape(TileCorner)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(40.dp), tint = TellypadColors.Accent)
        }
        Text(
            label,
            fontSize = TextSize.Body,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
