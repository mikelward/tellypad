package tv.tellypad

import androidx.test.core.app.ApplicationProvider
import com.mikelward.androidlog.DebugLog
import com.mikelward.androidlog.android.DebugReport
import com.mikelward.androidlog.safe
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.tellypad.core.TellypadLog
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class DiagnosticLogTest {
    @Test
    fun `a line reaches the saved log`() {
        val log = object : DebugLog() {}
        val sink = installDiagnosticSinks(log, ApplicationProvider.getApplicationContext(), installCrashHandler = false)
        log.event("test: opened %s", safe("something"))
        sink.flushForCrash()
        assertTrue(log.snapshot().any { "opened something" in it })
    }

    @Test
    fun `a bug report has the log without what exceptions said`() {
        TellypadLog.failure(IOException("https://example.com/?api_key=secret"), "titles: search failed")
        val report = ApplicationProvider.getApplicationContext<TellypadApp>().bugReport(listOf("Home button" to true), 3)
        assertTrue(report, report.startsWith("Tellypad ${BuildConfig.VERSION_NAME} on "))
        assertTrue(report, "Turned on: Home button" in report)
        assertTrue(report, "titles: search failed\njava.io.IOException\n" in report)
        assertFalse(report, "secret" in report)
        assertTrue(report.length <= DebugReport.MAX_REPORT_CHARS)
    }
}
