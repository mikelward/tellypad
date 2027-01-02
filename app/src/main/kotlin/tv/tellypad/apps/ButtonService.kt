package tv.tellypad.apps

import android.accessibilityservice.AccessibilityService
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.WorkerThread
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.tellypad.MainActivity
import tv.tellypad.SearchActivity
import tv.tellypad.TellypadApp
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvSetting

/**
 * Makes the Home and mic buttons open Tellypad, which Android allows only an accessibility
 * service. The user turns it on. It can't read the screen, and keeps nothing it's told.
 */
class ButtonService : AccessibilityService(), ButtonPresses.Actions {
    private val app get() = application as TellypadApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var googleHome: ComponentName? = null
    internal val presses = ButtonPresses(
        this,
        { millis, action ->
            val run = Runnable(action)
            handler.postDelayed(run, millis)
            ({ handler.removeCallbacks(run) })
        },
        SystemClock::elapsedRealtime,
    )

    override fun onCreate() {
        super.onCreate()
        running = this
    }

    override fun onServiceConnected() {
        TellypadLog.event("buttons: connected")
        _connected.value = true
        presses.capture = pendingCapture
        scope.launch { googleHome = withContext(Dispatchers.IO) { googleHome(this@ButtonService) } }
        scope.launch {
            app.home.state.collect {
                presses.homeOn = it.homeButton
                presses.micOn = it.micButton
                presses.shortcuts = it.buttonShortcuts
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean = presses.key(event)

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val home = googleHome ?: return
        // Only that screen: the same app draws others, such as the quick settings panel.
        if (event.packageName == home.packageName && event.className == home.className) presses.googleHomeShown()
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        super.onDestroy()
        TellypadLog.event("buttons: disconnected")
        if (running === this) {
            running = null
            _connected.value = false
        }
        presses.capture = null
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
    }

    override fun openHome() = open(homeIntent(this), "home")

    override fun openVoiceSearch() = open(SearchActivity.intent(this, byVoice = true), "voice search")

    override fun cycleProfile() = open(MainActivity.cycleProfileIntent(this), "profile switcher")

    override fun openApp(packageName: String, profileId: String?) {
        scope.launch { openAppNow(packageName, profileId) }
    }

    internal suspend fun openAppNow(packageName: String, profileId: String?) {
        if (app.opener.openApp(packageName, profileId)) {
            app.home.opened(packageName)
        } else {
            val label = app.home.home.value?.apps?.all?.firstOrNull { it.packageName == packageName }?.label
                ?: packageName
            TellypadLog.event("buttons: couldn't open shortcut app")
            android.widget.Toast.makeText(
                this@ButtonService,
                getString(tv.tellypad.R.string.could_not_open, label),
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }

    override fun addToWatchLater() {
        val handledByScreen = focusedWatchLaterHandler?.invoke() == true
        if (handledByScreen) {
            TellypadLog.event("buttons: added item to Watch later")
            android.widget.Toast.makeText(this, tv.tellypad.R.string.added_to_watch_later, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val item = focusedWatchLaterProvider?.invoke()
            ?: PlaybackListener.takeCurrentPlayingForWatchLater()?.let(tv.tellypad.core.WatchLater::from)
        if (item != null) {
            app.home.watchLater(item)
            TellypadLog.event("buttons: added item to Watch later")
            android.widget.Toast.makeText(this, tv.tellypad.R.string.added_to_watch_later, android.widget.Toast.LENGTH_SHORT).show()
        } else {
            TellypadLog.event("buttons: nothing to add to Watch later")
            android.widget.Toast.makeText(this, tv.tellypad.R.string.nothing_to_watch_later, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    override fun openTvSettings() {
        scope.launch { app.opener.open(TvSetting.TV) }
    }

    private fun open(intent: Intent, what: String) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            TellypadLog.event("buttons: opened %s", safe(what))
        } catch (e: ActivityNotFoundException) {
            TellypadLog.failure(e, "buttons: couldn't open %s", safe(what))
        } catch (e: SecurityException) {
            TellypadLog.failure(e, "buttons: not allowed to open %s", safe(what))
        }
    }

    companion object {
        /** The one Android is running, if it is. Main thread only. */
        private var running: ButtonService? = null
        private var pendingCapture: ((keyCode: Int, scanCode: Int) -> Boolean)? = null
        private var focusedWatchLaterProvider: (() -> tv.tellypad.core.LaterItem?)? = null
        private var focusedWatchLaterHandler: (() -> Boolean)? = null
        private val _connected = kotlinx.coroutines.flow.MutableStateFlow(false)

        /** True while Android has bound [ButtonService] and [onServiceConnected] has run. */
        val connected: kotlinx.coroutines.flow.StateFlow<Boolean> = _connected

        private fun homeIntent(context: Context) =
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

        /** Lets Google's home screen stay up when the user asks for it. */
        fun visitGoogle(visiting: Boolean) {
            running?.presses?.visitingGoogle = visiting
        }

        /** Temporarily intercepts the next remote key press while Settings is assigning a button. */
        fun setCapture(listener: ((keyCode: Int, scanCode: Int) -> Boolean)?) {
            pendingCapture = listener
            running?.presses?.capture = listener
        }

        /** Registers the currently resumed Tellypad screen's focused item for the Watch later shortcut. */
        fun setFocusedWatchLaterProvider(provider: (() -> tv.tellypad.core.LaterItem?)?) {
            focusedWatchLaterProvider = provider
        }

        /** Registers a handler for the currently resumed screen to save its focused item to Watch later. */
        fun setFocusedWatchLaterHandler(handler: (() -> Boolean)?) {
            focusedWatchLaterHandler = handler
        }

        @WorkerThread
        fun isAllowed(context: Context): Boolean {
            val self = ComponentName(context, ButtonService::class.java)
            return Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == self }
        }

        /** The home screen the TV came with, or null if Android won't say or it's turned off. */
        @WorkerThread
        fun googleHome(context: Context): ComponentName? = context.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .filter { it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
            // The TV's settings has a blank one, for while it's starting.
            .filter { it.activityInfo.packageName != "com.android.tv.settings" && it.activityInfo.packageName != "com.android.settings" }
            .maxByOrNull { it.priority }
            ?.activityInfo?.run { ComponentName(packageName, name) }
    }
}
