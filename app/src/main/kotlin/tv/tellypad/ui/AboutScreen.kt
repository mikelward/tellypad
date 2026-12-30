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
import tv.tellypad.BuildConfig
import tv.tellypad.R
import tv.tellypad.apps.UpdateState

/** Rows of [AboutScreen] that something else selects. */
object AboutScreenRows {
    const val UPDATES = 1
    const val BUG_REPORT = 5
}

/**
 * Tellypad's version, update actions, and who its film and show data comes from. TMDB's terms ask
 * for its logo and this notice, with the logo less prominent than Tellypad's own name.
 */
@Composable
fun AboutScreen(
    version: String,
    onVersion: () -> Unit,
    updateState: UpdateState = UpdateState.Idle,
    isDebug: Boolean = BuildConfig.FROM_GITHUB,
    usesServer: Boolean = BuildConfig.SERVER.isNotEmpty(),
    onUpdateAction: () -> Unit = {},
    onOpenPlayStore: () -> Unit = {},
    onGetTellyport: () -> Unit = {},
    checksForUpdates: Boolean = true,
    onChecksForUpdates: () -> Unit = {},
    onBugReport: () -> Unit = {},
    start: Int = 0,
) {
    val updateValue = when (updateState) {
        UpdateState.Idle -> stringResource(R.string.check_now)
        UpdateState.Checking -> stringResource(R.string.checking_updates)
        UpdateState.UpToDate -> stringResource(R.string.up_to_date)
        is UpdateState.Available -> if (isDebug) {
            stringResource(R.string.install_update, updateState.update.tagName)
        } else {
            stringResource(R.string.update_on_play, updateState.update.tagName)
        }
        UpdateState.Downloading -> stringResource(R.string.downloading_update)
        UpdateState.PermissionNeeded -> stringResource(R.string.allow_installs)
        UpdateState.Failed -> stringResource(R.string.update_check_failed)
    }
    SettingsScreen(
        stringResource(R.string.about),
        listOf(
            SettingItem(stringResource(R.string.version), null, version, onClick = onVersion),
            SettingItem(
                stringResource(R.string.updates),
                stringResource(if (isDebug) R.string.updates_about_debug else R.string.updates_about_play),
                updateValue,
                onClick = onUpdateAction,
            ),
            SettingItem(
                stringResource(R.string.check_automatically),
                stringResource(R.string.check_automatically_about),
                stringResource(if (checksForUpdates) R.string.on else R.string.off),
                onClick = onChecksForUpdates,
            ),
            SettingItem(stringResource(R.string.google_play), null, stringResource(R.string.open), onClick = onOpenPlayStore),
            SettingItem(
                stringResource(R.string.get_tellyport),
                stringResource(R.string.get_tellyport_about),
                stringResource(R.string.open),
                onClick = onGetTellyport,
            ),
            SettingItem(stringResource(R.string.bug_report), null, "", onClick = onBugReport),
        ),
        start,
    ) {
        Image(
            painterResource(R.drawable.tmdb_logo),
            contentDescription = stringResource(R.string.tmdb),
            modifier = Modifier.padding(top = 20.dp).height(16.dp),
        )
        Text(stringResource(R.string.tmdb_notice), fontSize = TextSize.Secondary, color = TellypadColors.TextSecondary)
        // On one line, as the remote can't scroll to what doesn't fit.
        val credits = listOfNotNull(
            R.string.justwatch_credit,
            R.string.tvmaze_credit,
            R.string.openligadb_credit.takeIf { usesServer },
        )
        Text(
            credits.map { stringResource(it) }.joinToString(" "),
            fontSize = TextSize.Secondary,
            color = TellypadColors.TextSecondary,
        )
    }
}
