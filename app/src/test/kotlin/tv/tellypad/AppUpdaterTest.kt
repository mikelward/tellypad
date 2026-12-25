package tv.tellypad

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import tv.tellypad.apps.AppUpdater
import tv.tellypad.apps.UpdateMemory
import tv.tellypad.apps.UpdateState
import tv.tellypad.core.AvailableUpdate
import tv.tellypad.core.UpdateCheck

@RunWith(RobolectricTestRunner::class)
class AppUpdaterTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    private val releaseJson = """
        [{
          "tag_name": "v20",
          "draft": false,
          "html_url": "https://github.com/mikelward/tellypad/releases/tag/v20",
          "assets": [{
            "name": "tellypad-debug.apk",
            "browser_download_url": "https://github.com/mikelward/tellypad/releases/download/v20/tellypad-debug.apk"
          }]
        }]
    """.trimIndent()

    @Test
    fun `check reports Available, UpToDate, and Failed`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val available = AppUpdater(context, isDebug = true, currentVersionCode = 15, dispatcher = dispatcher, fetchText = { releaseJson })
        val result = available.check()
        assertTrue(result is UpdateCheck.Available)
        assertTrue(available.state.value is UpdateState.Available)

        val upToDate = AppUpdater(context, isDebug = true, currentVersionCode = 20, dispatcher = dispatcher, fetchText = { releaseJson })
        assertEquals(UpdateCheck.UpToDate, upToDate.check())
        assertEquals(UpdateState.UpToDate, upToDate.state.value)

        val failed = AppUpdater(context, isDebug = true, currentVersionCode = 15, dispatcher = dispatcher, fetchText = { null })
        assertEquals(UpdateCheck.Failed, failed.check())
        assertEquals(UpdateState.Failed, failed.state.value)
    }

    @Test
    fun `checks by itself once a day, and an hour after a failure, even if Tellypad is closed in between`() = runTest {
        val start = 1_800_000_000_000L
        var now = start
        var answer: String? = null
        var asked = 0
        val memory = UpdateMemory()
        // A new one each time, as after Android closes Tellypad.
        fun updater(version: Int = 15) = AppUpdater(
            context,
            isDebug = true,
            currentVersionCode = version,
            dispatcher = StandardTestDispatcher(testScheduler),
            fetchText = { asked++; answer },
            now = { now },
            memory = memory,
        )
        val first = updater()
        first.checkInBackground()
        // Nobody asked, so nobody's told it failed.
        assertEquals(UpdateState.Idle, first.state.value)
        updater().checkInBackground()
        assertEquals(1, asked)

        now += AppUpdater.RETRY_MILLIS
        answer = releaseJson
        updater().checkInBackground()
        assertEquals(2, asked)

        // Closed, and not due: what was found still shows.
        now += AppUpdater.CHECK_EVERY_MILLIS - 1
        val reopened = updater()
        reopened.checkInBackground()
        assertEquals(2, asked)
        assertEquals(20, reopened.newVersion.first()?.versionCode)
        assertTrue(reopened.state.value is UpdateState.Available)

        // A later failure doesn't take it back.
        now += 1
        answer = null
        reopened.checkInBackground()
        assertEquals(3, asked)
        reopened.check()
        assertEquals(20, reopened.newVersion.first()?.versionCode)

        // Installing it does.
        assertNull(updater(version = 20).newVersion.first())

        // The TV's clock was ahead when it last checked, which mustn't stop it checking.
        now = start - 30 * AppUpdater.CHECK_EVERY_MILLIS
        updater().checkInBackground()
        assertEquals(5, asked)
    }

    @Test
    fun `release build installs by opening Google Play`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val updater = AppUpdater(context, isDebug = false, currentVersionCode = 15, dispatcher = dispatcher)
        val update = AvailableUpdate(20, "v20", "https://github.com/mikelward/tellypad/releases/tag/v20")
        assertTrue(updater.install(update))
        val started = shadowOf(context).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("market://details?id=tv.tellypad", started.dataString)
    }

    @Test
    fun `debug build requests install permission when not yet allowed`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val updater = AppUpdater(
            context,
            isDebug = true,
            currentVersionCode = 15,
            dispatcher = dispatcher,
            canInstallPackages = { false },
        )
        val update = AvailableUpdate(
            20,
            "v20",
            "https://github.com/mikelward/tellypad/releases/tag/v20",
            "https://github.com/mikelward/tellypad/releases/download/v20/tellypad-debug.apk",
        )
        assertTrue(updater.install(update))
        assertEquals(UpdateState.PermissionNeeded, updater.state.value)
        val started = shadowOf(context).nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, started.action)
    }

    @Test
    fun `debug build downloads APK and launches package installer`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val fakeUri = Uri.parse("content://tv.tellypad.debug.updates/updates/tellypad-debug.apk")
        val updater = AppUpdater(
            context,
            isDebug = true,
            currentVersionCode = 15,
            dispatcher = dispatcher,
            downloadFile = { _, dest ->
                dest.writeText("fake-apk-bytes")
                true
            },
            uriForFile = { fakeUri },
            canInstallPackages = { true },
        )
        val update = AvailableUpdate(
            20,
            "v20",
            "https://github.com/mikelward/tellypad/releases/tag/v20",
            "https://github.com/mikelward/tellypad/releases/download/v20/tellypad-debug.apk",
        )
        assertTrue(updater.install(update))
        val started = shadowOf(context).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(fakeUri, started.data)
        assertEquals("application/vnd.android.package-archive", started.type)
        assertTrue((started.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
    }

    @Test
    fun `debug build refuses untrusted APK URL`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val updater = AppUpdater(context, isDebug = true, currentVersionCode = 15, dispatcher = dispatcher, canInstallPackages = { true })
        val update = AvailableUpdate(20, "v20", "https://example.com", "https://evil.example/app.apk")
        assertFalse(updater.install(update))
        assertEquals(UpdateState.Failed, updater.state.value)
    }

    @Test
    fun `cancelling during install restores Available state`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val updater = AppUpdater(
            context,
            isDebug = true,
            currentVersionCode = 15,
            dispatcher = dispatcher,
            canInstallPackages = { throw kotlinx.coroutines.CancellationException("cancelled") },
        )
        val update = AvailableUpdate(
            20,
            "v20",
            "https://github.com/mikelward/tellypad/releases/tag/v20",
            "https://github.com/mikelward/tellypad/releases/download/v20/tellypad-debug.apk",
        )
        try {
            updater.install(update)
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Expected.
        }
        assertEquals(UpdateState.Available(update), updater.state.value)
    }

    @Test
    fun `Play check paginates when page 1 has only non-Play releases`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val page1 = (120 downTo 21).joinToString(",", "[", "]") { """{"tag_name":"v$it","draft":false,"assets":[]}""" }
        val page2 = """[{"tag_name":"v20","draft":false,"assets":[{"name":"on-google-play.txt"}]}]"""
        val requested = mutableListOf<String>()
        val updater = AppUpdater(
            context,
            isDebug = false,
            currentVersionCode = 15,
            dispatcher = dispatcher,
            fetchText = { url ->
                requested += url
                if (url.contains("page=2")) page2 else page1
            },
        )
        val result = updater.check() as UpdateCheck.Available
        assertEquals(20, result.update.versionCode)
        assertEquals(2, requested.size)
    }
}
