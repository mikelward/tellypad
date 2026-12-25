package tv.tellypad.core

import com.mikelward.androidlog.DebugLog
import com.mikelward.androidlog.safe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class BugReportTest {
    private val device = BugReport.Device("123+abc1234", "Example TV", 34, isTv = true)

    @Test
    fun `says the version, the device and what's on, then the log`() {
        val report = BugReport.section(device, listOf("Home button" to true, "Mic button" to false), 12, listOf("first", "last"))
        assertEquals(
            """
            Tellypad 123+abc1234 on Example TV, Android SDK 34, TV
            Turned on: Home button
            Turned off: Mic button
            Installed apps: 12

            --- log ---
            first
            last
            """.trimIndent(),
            report,
        )
    }

    @Test
    fun `leaves out what exceptions said and keeps the rest`() {
        val log = object : DebugLog() {}
        log.event("titles: %s results", safe(3))
        val cause = IllegalStateException("cause-secret\nCaused by: more-secret")
        val failure = IOException("https://example.com/?api_key=top-secret", cause).apply { addSuppressed(IOException("closing-secret")) }
        log.failure(failure, "titles: %s failed", safe("search/movie"))

        val report = BugReport.withoutExceptionMessages(BugReport.section(device, emptyList(), 0, log.snapshot()))

        assertFalse(report, "secret" in report)
        assertTrue(report, "titles: 3 results" in report)
        assertTrue(report, "titles: search/movie failed" in report)
        val lines = report.lines()
        assertTrue(report, "java.io.IOException" in lines)
        assertTrue(report, "Caused by: java.lang.IllegalStateException" in lines)
        assertTrue(report, "\tSuppressed: java.io.IOException" in lines)
        assertTrue(report, lines.any { it.startsWith("\tat tv.tellypad.core.BugReportTest") })
        assertTrue(report, lines.first().startsWith("Tellypad 123+abc1234 on Example TV"))
    }
}
