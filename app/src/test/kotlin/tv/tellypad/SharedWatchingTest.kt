package tv.tellypad

import android.app.Application
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.database.MatrixCursor
import android.media.tv.TvContract
import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import tv.tellypad.apps.Opener
import tv.tellypad.apps.SharedWatching
import tv.tellypad.apps.linkIntent
import tv.tellypad.core.WatchItem

@RunWith(RobolectricTestRunner::class)
class SharedWatchingTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val shared = SharedWatching(context)

    /** Stands in for the TV's list: like the real one, it refuses a selection. */
    class TvList : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): MatrixCursor {
            if (broken) throw IllegalArgumentException("Invalid column")
            if (selection != null) throw SecurityException("Selection not allowed for $uri")
            val columns = rows.first().keys
            require(projection.orEmpty().all { it in columns }) { "Invalid column" }
            return MatrixCursor(columns.toTypedArray()).apply { rows.forEach { row -> addRow(columns.map { row[it] }) } }
        }
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    }

    companion object {
        private var rows = listOf<Map<String, Any?>>()
        private var broken = false
    }

    private val row = mapOf(
        WatchNextPrograms.COLUMN_PACKAGE_NAME to "hulu",
        WatchNextPrograms.COLUMN_TITLE to "The Kitchen",
        WatchNextPrograms.COLUMN_BROWSABLE to 1,
        WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE to WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE,
        WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS to 5,
        WatchNextPrograms.COLUMN_DURATION_MILLIS to 10,
        WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS to 99,
        WatchNextPrograms.COLUMN_POSTER_ART_URI to "https://example.com/a.png",
        WatchNextPrograms.COLUMN_INTENT_URI to "https://example.com/watch",
    )

    @Before
    fun setUp() {
        rows = listOf(row)
        broken = false
        Robolectric.setupContentProvider(TvList::class.java, TvContract.AUTHORITY)
    }

    private fun allow() = shadowOf(context).grantPermissions(SharedWatching.PERMISSION)

    @Test
    fun `isAvailable reports whether PackageManager defines READ_TV_LISTINGS`() {
        org.junit.Assert.assertFalse(shared.isAvailable())
        shadowOf(context.packageManager).addPermissionInfo(
            android.content.pm.PermissionInfo().apply { name = SharedWatching.PERMISSION },
        )
        assertTrue(shared.isAvailable())
    }

    @Test
    fun `reads what apps share, once allowed`() {
        assertEquals(emptyList<WatchItem>(), shared.load())
        allow()
        assertEquals(
            listOf(WatchItem("hulu", "The Kitchen", 5, 10, 99, art = "https://example.com/a.png", link = "https://example.com/watch")),
            shared.load(),
        )
    }

    @Test
    fun `reads watchlist rows separately, leaves out hidden and untitled rows, and marks new ones`() {
        allow()
        rows = listOf(
            row + (WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE to WatchNextPrograms.WATCH_NEXT_TYPE_WATCHLIST),
            row + (WatchNextPrograms.COLUMN_BROWSABLE to 0),
            row + (WatchNextPrograms.COLUMN_TITLE to null),
            row + (WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE to WatchNextPrograms.WATCH_NEXT_TYPE_NEXT),
        )
        val loaded = shared.load()!!
        assertEquals(listOf(true, false), loaded.map { it.isWatchlist })
        assertEquals(listOf(false, true), loaded.map { it.isNew })
        assertEquals(listOf(0L, 5L), loaded.map { it.positionMillis })
    }

    @Test
    fun `a TV whose list lacks what can be done without still shows it`() {
        allow()
        rows = listOf(row.filterKeys { it in listOf(WatchNextPrograms.COLUMN_PACKAGE_NAME, WatchNextPrograms.COLUMN_TITLE) })
        assertEquals(listOf(WatchItem("hulu", "The Kitchen")), shared.load())
    }

    @Test
    fun `a list that can't be read isn't the same as an empty one`() {
        allow()
        broken = true
        assertNull(shared.load())
    }

    @Test
    fun `a link opens only its own app`() {
        val sneaky = Intent(Intent.ACTION_VIEW, Uri.parse("content://contacts/1"))
            .setComponent(ComponentName("elsewhere", "elsewhere.Main"))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        sneaky.selector = Intent(Intent.ACTION_MAIN).setPackage("elsewhere")
        val intent = linkIntent(sneaky.toUri(Intent.URI_INTENT_SCHEME), "hulu")!!
        assertEquals("hulu", intent.`package`)
        assertNull(intent.component)
        assertNull(intent.selector)
        assertEquals(0, intent.flags)
        assertNull(linkIntent("intent:#Intent;nonsense", "hulu"))
    }

    @Test
    fun `resuming follows the link, or opens the app without one`() = runTest {
        shadowOf(context).checkActivities(true)
        val packages = shadowOf(context.packageManager)
        val main = ComponentName("hulu", "hulu.Main")
        packages.addActivityIfNotPresent(main)
        packages.addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        val item = WatchItem("hulu", "The Kitchen", link = "https://example.com/watch")

        // Nothing in the app takes the link.
        assertTrue(Opener(context).resume(item))
        assertEquals(main, shadowOf(context).nextStartedActivity.component)

        val watch = ComponentName("hulu", "hulu.Watch")
        packages.addActivityIfNotPresent(watch)
        packages.addIntentFilterForActivity(
            watch,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
            },
        )
        assertTrue(Opener(context).resume(item))
        assertEquals(Uri.parse("https://example.com/watch"), shadowOf(context).nextStartedActivity.data)
    }
}
