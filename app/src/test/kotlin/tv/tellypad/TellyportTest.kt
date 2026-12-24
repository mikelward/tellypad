package tv.tellypad

import android.app.Application
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.database.MatrixCursor
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import tv.tellypad.apps.Opener
import tv.tellypad.apps.Tellyport
import tv.tellypad.core.WatchItem

@RunWith(RobolectricTestRunner::class)
class TellyportTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val packages = shadowOf(context.packageManager)
    private val tellyport = Tellyport(context)
    private val opener = Opener(context, tellyport)

    class Apps : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): MatrixCursor {
            asked++
            val answer = mapped
            whileAsked()
            if (broken) throw IllegalStateException("broken")
            return MatrixCursor(arrayOf("package_name")).apply { answer.forEach { addRow(arrayOf(it)) } }
        }
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    }

    companion object {
        private var mapped = listOf<String>()
        private var broken = false
        private var asked = 0
        private var whileAsked = {}
    }

    @Before
    fun setUp() {
        mapped = listOf("hulu")
        broken = false
        asked = 0
        whileAsked = {}
        shadowOf(context).checkActivities(true)
        listOf("hulu", "plex").forEach { install(it, Intent.ACTION_MAIN, Intent.CATEGORY_LEANBACK_LAUNCHER) }
    }

    private fun install(packageName: String, action: String, category: String) {
        val name = ComponentName(packageName, "$packageName.Main")
        packages.addActivityIfNotPresent(name)
        packages.addIntentFilterForActivity(name, IntentFilter(action).apply { addCategory(category) })
    }

    private fun installTellyport(name: String = "tv.tellyport", opens: Boolean = true) {
        packages.installPackage(PackageInfo().apply { packageName = name })
        if (opens) install(name, "tv.tellyport.action.OPEN_APP_IN_REGION", Intent.CATEGORY_DEFAULT)
        Robolectric.setupContentProvider(Apps::class.java, "$name.apps")
        shadowOf(context).grantPermissions("$name.permission.OPEN_APPS")
    }

    private fun opened(): Intent = shadowOf(context).nextStartedActivity

    @Test
    fun `an app with a region opens through Tellyport, and others as usual`() = runTest {
        installTellyport()
        assertTrue(opener.openApp("hulu"))
        opened().run {
            assertEquals("tv.tellyport", `package`)
            assertEquals("hulu", getStringExtra(Intent.EXTRA_PACKAGE_NAME))
        }
        assertTrue(opener.openApp("plex"))
        assertEquals("plex", opened().component?.packageName)
        assertEquals(1, asked)
    }

    @Test
    fun `resuming or searching an app with a region goes through Tellyport too`() = runTest {
        installTellyport("tv.tellyport.debug")
        assertTrue(opener.resume(WatchItem("hulu", "The Kitchen", link = "https://example.com")))
        assertEquals("tv.tellyport.debug", opened().`package`)
        assertTrue(opener.searchIn("hulu", "kitchen"))
        assertEquals("tv.tellyport.debug", opened().`package`)
    }

    @Test
    fun `without Tellyport or its permission, apps just open`() = runTest {
        assertNull(tellyport.intentFor("hulu"))
        installTellyport()
        shadowOf(context).denyPermissions("tv.tellyport.permission.OPEN_APPS")
        assertTrue(opener.openApp("hulu"))
        assertEquals("hulu", opened().component?.packageName)
        assertEquals(0, asked)
    }

    @Test
    fun `an app isn't opened in the wrong region when Tellyport won't open it`() = runTest {
        installTellyport(opens = false)
        assertFalse(opener.openApp("hulu"))
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test
    fun `a change is picked up, and a failure keeps the last answer`() = runTest {
        installTellyport()
        tellyport.prepare()
        mapped = listOf("plex")
        context.contentResolver.notifyChange(Uri.parse("content://tv.tellyport.apps/apps"), null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNull(tellyport.intentFor("hulu"))
        broken = true
        tellyport.refresh()
        assertEquals("tv.tellyport", tellyport.intentFor("plex")?.`package`)
        assertNull(tellyport.intentFor("hulu"))
    }

    @Test
    fun `when Tellyport has never said which apps have a region, it opens them all`() = runTest {
        installTellyport()
        broken = true
        assertTrue(opener.openApp("plex"))
        assertEquals("tv.tellyport", opened().`package`)
        // It answered, with none.
        broken = false
        mapped = emptyList()
        assertTrue(opener.openApp("hulu"))
        assertEquals("hulu", opened().component?.packageName)
    }

    @Test
    fun `a change while Tellyport is answering isn't missed`() = runTest {
        installTellyport()
        whileAsked = {
            whileAsked = {}
            mapped = listOf("hulu", "plex")
            tellyport.refresh()
        }
        tellyport.prepare()
        assertEquals("tv.tellyport", tellyport.intentFor("plex")?.`package`)
    }

    @Test
    fun `one build's answer isn't used for the other`() = runTest {
        installTellyport("tv.tellyport.debug")
        assertNull(tellyport.intentFor("plex"))
        installTellyport()
        broken = true
        assertEquals("tv.tellyport", tellyport.intentFor("plex")?.`package`)
    }
}
