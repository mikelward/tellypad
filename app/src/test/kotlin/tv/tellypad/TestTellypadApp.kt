package tv.tellypad

import tv.tellypad.core.TellypadLog

/**
 * The Application under Robolectric: the debug log records, but without the file sink's crash
 * handler (which would replace the test runner's) and without the binder calls for process exits.
 */
class TestTellypadApp : TellypadApp() {
    override fun installDiagnosticLog() {
        TellypadLog.clearSinks()
    }

    override fun logProcessExits() = Unit
}
