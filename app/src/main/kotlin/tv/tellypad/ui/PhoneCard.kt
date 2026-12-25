package tv.tellypad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import tv.tellypad.R

/** The QR code and address of a page this TV is showing to phones. [vpnOn] says a VPN may keep them from reaching it. */
@Composable
internal fun PhoneCard(title: String, description: String, url: String, qr: QrCodeMatrix?, vpnOn: Boolean) {
    val isTv = LocalContext.current.isTv
    Column(
        Modifier
            .width(260.dp)
            .background(TellypadColors.Surface, RoundedCornerShape(TileCorner))
            .padding(if (isTv) 18.dp else 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (isTv) 10.dp else 8.dp),
    ) {
        Text(title, fontSize = TextSize.Heading)
        qr?.let { QrCodeCard(matrix = it, description = description, size = if (isTv) 168.dp else 136.dp) }
        Text(
            stringResource(R.string.phone_entry_hint),
            color = TellypadColors.TextSecondary,
            fontSize = TextSize.Secondary,
            textAlign = TextAlign.Center,
        )
        Text(url, color = TellypadColors.Text, fontSize = TextSize.Secondary, textAlign = TextAlign.Center)
        if (vpnOn) {
            Text(
                stringResource(R.string.phone_entry_vpn),
                color = TellypadColors.Text,
                fontSize = TextSize.Secondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}
