package tv.tellypad

import tv.tellypad.apps.AppUpdater
import tv.tellypad.core.TellypadLog
import java.util.concurrent.atomic.AtomicInteger

/**
 * The Application under Robolectric: the debug log records, but without the file sink's crash
 * handler (which would replace the test runner's) and without the binder calls for process exits.
 */
class TestTellypadApp : TellypadApp() {
    /** What GitHub answers, so no test asks the real one; null when it can't be reached. */
    @Volatile var releases: String? = null

    /** How often Tellypad asked for its versions. */
    val checks = AtomicInteger()

    /** Optional fake cloud sync client for Settings UI tests. */
    @Volatile var syncClient: tv.tellypad.data.SettingsSyncClient? = null

    override val sync: tv.tellypad.data.SettingsSyncClient
        get() = syncClient ?: super.sync

    override val updater by lazy { AppUpdater(this, isDebug = true, currentVersionCode = 15, fetchText = { checks.incrementAndGet(); releases }, memory = updateMemory) }

    override fun installDiagnosticLog() {
        TellypadLog.clearSinks()
    }

    override fun logProcessExits() = Unit
}
