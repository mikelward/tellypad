package tv.tellypad.apps

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * Says when Tellypad comes up and goes away, and for which app, so Tellyport can turn a region off
 * after a while on Home. [say] is called in order, one at a time, and only the latest counts.
 * [scope] runs it and [isScreenOn], which both ask other processes, so it can't be the main thread's.
 */
class HomeSignal(
    scope: CoroutineScope,
    private val isScreenOn: () -> Boolean,
    private val say: suspend (showing: Boolean, opened: String?) -> Unit,
) : Application.ActivityLifecycleCallbacks {
    /** [visit] keeps leaving and coming straight back from looking like nothing happened. */
    private data class Home(val showing: Boolean, val opened: String?, val visit: Int)

    private val home = MutableStateFlow<Home?>(null)
    private var started = 0
    private var visit = 0

    /** The app being opened now, until one of Tellypad's screens is in front again. */
    @Volatile private var opening: String? = null

    init {
        scope.launch {
            home.filterNotNull().collect {
                // The TV going to sleep on Home isn't leaving it.
                if (it.showing || isScreenOn()) say(it.showing, it.opened)
            }
        }
    }

    /** [packageName] is about to open, or null if it's not known which app will, or none did. */
    fun opening(packageName: String?) {
        opening = packageName
    }

    override fun onActivityStarted(activity: Activity) {
        if (started++ == 0) home.value = Home(showing = true, opened = null, visit = ++visit)
    }

    override fun onActivityResumed(activity: Activity) {
        opening = null
    }

    override fun onActivityStopped(activity: Activity) {
        if (--started == 0) home.value = Home(showing = false, opened = opening, visit = visit)
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
