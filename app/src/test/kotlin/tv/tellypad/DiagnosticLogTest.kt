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

    @Test
    fun `opening a TV setting logs its action and resolved system component`() {
        val context = ApplicationProvider.getApplicationContext<TellypadApp>()
        val shadowPm = org.robolectric.Shadows.shadowOf(context.packageManager)
        val component = android.content.ComponentName("com.android.permissioncontroller", "com.android.permissioncontroller.role.ui.DefaultAppListActivity")
        val activityInfo = android.content.pm.ActivityInfo().apply {
            packageName = component.packageName
            name = component.className
            exported = true
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = component.packageName
                flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM
            }
        }
        shadowPm.addOrUpdateActivity(activityInfo)
        shadowPm.addIntentFilterForActivity(
            component,
            android.content.IntentFilter(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS).apply {
                addCategory(android.content.Intent.CATEGORY_DEFAULT)
            },
        )

        val opened = kotlinx.coroutines.runBlocking {
            tv.tellypad.apps.Opener(context, dispatcher = kotlinx.coroutines.Dispatchers.Unconfined).open(tv.tellypad.core.TvSetting.ASSISTANT)
        }
        assertTrue(opened)
        val report = context.bugReport(emptyList(), 0)
        assertTrue(report, "open: opened setting ASSISTANT via android.settings.VOICE_INPUT_SETTINGS -> com.android.permissioncontroller/" in report)
    }

    @Test
    fun `opening a TV setting withholds non-system third-party target components`() {
        val context = ApplicationProvider.getApplicationContext<TellypadApp>()
        val shadowPm = org.robolectric.Shadows.shadowOf(context.packageManager)
        val component = android.content.ComponentName("com.example.customsettings", "com.example.customsettings.SecretActivity")
        val activityInfo = android.content.pm.ActivityInfo().apply {
            packageName = component.packageName
            name = component.className
            exported = true
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = component.packageName
                flags = 0
            }
        }
        shadowPm.addOrUpdateActivity(activityInfo)
        shadowPm.addIntentFilterForActivity(
            component,
            android.content.IntentFilter(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS).apply {
                addCategory(android.content.Intent.CATEGORY_DEFAULT)
            },
        )

        val opened = kotlinx.coroutines.runBlocking {
            tv.tellypad.apps.Opener(context, dispatcher = kotlinx.coroutines.Dispatchers.Unconfined).open(tv.tellypad.core.TvSetting.ASSISTANT)
        }
        assertTrue(opened)
        val report = context.bugReport(emptyList(), 0)
        assertTrue(report, "open: opened setting ASSISTANT via android.settings.VOICE_INPUT_SETTINGS -> non-system(" in report)
        assertFalse(report, "com.example.customsettings" in report)
    }
}
