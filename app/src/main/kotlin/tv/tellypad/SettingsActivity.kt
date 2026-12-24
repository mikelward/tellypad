package tv.tellypad

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.tellypad.apps.PlaybackListener
import tv.tellypad.apps.SharedWatching
import tv.tellypad.ui.SettingItem
import tv.tellypad.ui.SettingsScreen
import tv.tellypad.ui.TellypadTheme

class SettingsActivity : ComponentActivity() {
    private val app get() = application as TellypadApp
    private var sharesWatching by mutableStateOf(false)
    private var remembersPlaying by mutableStateOf(false)

    private val askForWatching = registerForActivityResult(RequestPermission()) { allowed ->
        // Refused for good, Android stops asking: its own page is then the only way.
        if (!allowed && !shouldShowRequestPermissionRationale(SharedWatching.PERMISSION)) openAppInfo()
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { TellypadTheme { SettingsScreen(items()) } }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        lifecycleScope.launch {
            val (shares, remembers) = withContext(Dispatchers.IO) { app.sharedWatching.isAllowed() to PlaybackListener.isAllowed(app) }
            sharesWatching = shares
            remembersPlaying = remembers
        }
    }

    @Composable
    private fun items(): List<SettingItem> = listOf(
        SettingItem(stringResource(R.string.continue_watching), stringResource(R.string.shared_watching_about), onOff(sharesWatching)) {
            // Android only lets the user take a permission back on the app's own page.
            if (sharesWatching) openAppInfo() else askForWatching.launch(SharedWatching.PERMISSION)
        },
        SettingItem(stringResource(R.string.remember_playing), stringResource(R.string.remember_playing_about), onOff(remembersPlaying)) {
            opening(getString(R.string.notification_access)) { app.opener.openNotificationAccess() }
        },
    )

    private fun openAppInfo() = opening(getString(R.string.app_info)) { app.opener.openAppInfo(packageName) }

    /** Runs [open], and says so if nothing opened. */
    private fun opening(what: String, open: suspend () -> Boolean) {
        lifecycleScope.launch {
            if (!open()) Toast.makeText(this@SettingsActivity, getString(R.string.could_not_open, what), Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun onOff(on: Boolean) = stringResource(if (on) R.string.on else R.string.off)
