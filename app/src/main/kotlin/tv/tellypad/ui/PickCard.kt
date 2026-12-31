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

/** The dice first in Up next: as big as the cards beside it. */
@Composable
internal fun PickCard(modifier: Modifier = Modifier, onFocus: () -> Unit = {}, onClick: () -> Unit) {
    val label = stringResource(R.string.pick_for_me)
    Column(Modifier.width(134.dp)) {
        Box(
            modifier
                .fillMaxWidth()
                .aspectRatio(163f / 92)
                .selectable(TileCorner, onFocus = onFocus, onClick = onClick)
                .semantics { contentDescription = label }
                .background(TellypadColors.SettingTile, RoundedCornerShape(TileCorner)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_casino), contentDescription = null, Modifier.size(40.dp), tint = TellypadColors.Accent)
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
