package tv.tellypad

import android.app.Application
import android.content.Context
import com.mikelward.androidlog.DebugLog
import com.mikelward.androidlog.android.DebugFileSink
import com.mikelward.androidlog.android.LogcatSink
import com.mikelward.androidlog.android.ProcessExits
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import tv.tellypad.core.TellypadLog

open class TellypadApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The persisted debug log; null if it couldn't be set up. */
    var diagnosticSink: DebugFileSink? = null
        private set

    override fun onCreate() {
        super.onCreate()
        installDiagnosticLog()
        TellypadLog.pinnedEvent("app: started, version %s", safe(BuildConfig.VERSION_NAME))
        logProcessExits()
    }

    /**
     * Logcat plus the persisted file, before anything else runs, so a crash anywhere after
     * onCreate is captured. A failure to set up the file is logged, which still reaches logcat,
     * and the app carries on without it.
     */
    protected open fun installDiagnosticLog() {
        try {
            diagnosticSink = installDiagnosticSinks(TellypadLog, this)
        } catch (e: Exception) {
            TellypadLog.failure(e, "app: saving the debug log failed")
        }
    }

    /** Why the previous processes ended (ANR, crash, update), off the main thread. */
    protected open fun logProcessExits() {
        Thread {
            try {
                ProcessExits.logRecent(this, TellypadLog)
            } catch (e: Exception) {
                TellypadLog.failure(e, "app: process exit collection failed")
            }
        }.start()
    }

    companion object {
        const val TAG = "Tellypad"
    }
}

/** Registers logcat and the persisted file on [log]; the file's rotation runs before this run's writes. */
internal fun installDiagnosticSinks(log: DebugLog, context: Context, installCrashHandler: Boolean = true): DebugFileSink {
    log.addSink(LogcatSink(TellypadApp.TAG), DebugLog.Destination.DEVICE)
    val fileSink = DebugFileSink(log, context)
    fileSink.start(installCrashHandler)
    log.addSink(fileSink, DebugLog.Destination.DEVICE)
    return fileSink
}
