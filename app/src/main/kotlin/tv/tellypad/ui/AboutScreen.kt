package tv.tellypad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tv.tellypad.R

/**
 * Tellypad's version, and who its film and show data comes from. TMDB's terms ask for its logo
 * and this notice, with the logo less prominent than Tellypad's own name.
 */
@Composable
fun AboutScreen(version: String, onVersion: () -> Unit) {
    SettingsScreen(
        stringResource(R.string.about),
        listOf(SettingItem(stringResource(R.string.version), null, version, onVersion)),
    ) {
        Image(
            painterResource(R.drawable.tmdb_logo),
            contentDescription = stringResource(R.string.tmdb),
            modifier = Modifier.padding(top = 20.dp).height(16.dp),
        )
        Text(stringResource(R.string.tmdb_notice), fontSize = TextSize.Secondary, color = TellypadColors.TextSecondary)
        Text(stringResource(R.string.justwatch_credit), fontSize = TextSize.Secondary, color = TellypadColors.TextSecondary)
    }
}
