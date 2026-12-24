package tv.tellypad

import androidx.test.core.app.ApplicationProvider
import com.mikelward.androidlog.DebugLog
import com.mikelward.androidlog.safe
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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
}
