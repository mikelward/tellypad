package tv.tellypad

import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tv.tellypad.apps.ButtonService
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.HomeActions
import tv.tellypad.ui.HomeScreen
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.TellypadTheme
import java.util.Date

class MainActivity : ComponentActivity(), HomeActions {
    private val app get() = application as TellypadApp
    private var homePresses by mutableIntStateOf(0)
    private var buttonsAllowed by androidx.compose.runtime.mutableStateOf(true)
    private var sharesWatching by androidx.compose.runtime.mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides app.appArt, LocalArt provides app.art) {
                    val home by app.home.home.collectAsStateWithLifecycle()
                    val state by app.home.state.collectAsStateWithLifecycle(tv.tellypad.data.SavedState())
                    val audio by app.audio.collectAsStateWithLifecycle()
                    val regions by app.tellyport.regions.collectAsStateWithLifecycle()
                    val activeRegion by app.tellyport.activeRegion.collectAsStateWithLifecycle()
                    val buttonsConnected by ButtonService.connected.collectAsStateWithLifecycle()
                    val setupPrompt = tv.tellypad.core.Setup.banner(
                        homeButton = state.homeButton,
                        micButton = state.micButton,
                        buttonsAllowed = buttonsAllowed,
                        buttonsConnected = buttonsConnected,
                        sharesWatching = sharesWatching,
                        setupBannerDismissed = state.setupBannerDismissed,
                    )
                    HomeScreen(home, audio, currentTime(), this, homePresses, regions, activeRegion, setupPrompt)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.home.shown()
        ButtonService.visitGoogle(false)
        lifecycleScope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                buttonsAllowed = ButtonService.isAllowed(app)
                sharesWatching = app.sharedWatching.isAllowed()
            }
            app.tellyport.prepare()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homePresses++
    }

    override fun open(app: TvApp) = opening(app.label) {
        this.app.opener.openApp(app.packageName).also { if (it) this.app.home.opened(app.packageName) }
    }

    override fun openInRegion(app: TvApp, profileId: String?) = opening(app.label) {
        this.app.opener.openApp(app.packageName, profileId).also { if (it) this.app.home.opened(app.packageName) }
    }

    override fun resume(item: WatchItem) = opening(item.title) {
        app.opener.resume(item).also { if (it) app.home.opened(item.packageName) }
    }

    override fun resumeInRegion(item: WatchItem, profileId: String?) = opening(item.title) {
        app.opener.resume(item, profileId).also { if (it) app.home.opened(item.packageName) }
    }

    override fun hide(item: WatchItem) = app.home.hide(item)

    override fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    override fun openSetup() = startActivity(SettingsActivity.setupIntent(this))

    override fun openAccessibility() = opening(getString(R.string.setting_accessibility)) { app.opener.open(TvSetting.ACCESSIBILITY) }

    override fun dismissSetup() = app.home.dismissSetupBanner()

    override fun openSearch() = startActivity(SearchActivity.intent(this, byVoice = false))

    /** The mic or search button, on remotes that send it to apps. */
    override fun onSearchRequested(): Boolean {
        startActivity(SearchActivity.intent(this, byVoice = true))
        return true
    }

    override fun openTvSettings() = opening(getString(R.string.tv_settings)) { app.opener.open(TvSetting.TV) }

    override fun openAudio() = opening(getString(R.string.tv_settings)) { app.opener.open(TvSetting.BLUETOOTH) }

    override fun openTellyport() = opening(getString(R.string.tellyport)) { app.opener.openTellyport() }

    override fun openAppInfo(app: TvApp) = opening(getString(R.string.app_info)) { this.app.opener.openAppInfo(app.packageName) }

    /** Runs [open], and says so if nothing opened. */
    private fun opening(what: String, open: suspend () -> Boolean) {
        lifecycleScope.launch { if (!open()) say(getString(R.string.could_not_open, what)) }
    }

    override fun addToDock(app: TvApp) {
        if (!this.app.home.addToDock(app.packageName)) say(getString(R.string.dock_full))
    }

    override fun removeFromDock(app: TvApp) = this.app.home.removeFromDock(app.packageName)

    override fun moveInDock(app: TvApp, by: Int) = this.app.home.moveInDock(app.packageName, by)

    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}

/** The time in the TV's own format, changing on the minute while Home is showing. */
@Composable
private fun currentTime(): String {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun now() = DateFormat.getTimeFormat(context).format(Date())
    val time by produceState(now(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = now()
                delay(MINUTE - System.currentTimeMillis() % MINUTE)
            }
        }
    }
    return time
}

private const val MINUTE = 60_000L
