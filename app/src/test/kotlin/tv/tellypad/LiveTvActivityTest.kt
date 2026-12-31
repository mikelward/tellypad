package tv.tellypad

import android.Manifest
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.provider.Settings
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.media.tv.TvContract
import android.media.tv.TvContract.Channels
import android.media.tv.TvContract.Programs
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowToast
import tv.tellypad.apps.GuideState
import tv.tellypad.apps.LiveTvGuide
import tv.tellypad.apps.SharedWatching
import tv.tellypad.core.AustralianGuide
import tv.tellypad.core.UkGuide

@RunWith(RobolectricTestRunner::class)
class LiveTvActivityTest {
    @get:Rule val compose = createAndroidComposeRule<LiveTvActivity>()

    private val app get() = compose.activity.application as TellypadApp

    /** The TV's channels, each with a program on until an hour from now, so none has a gap. */
    class Listings : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<out String>?, s: String?, sa: Array<out String>?, so: String?): Cursor {
            if (broken) throw IllegalStateException("The TV's list failed")
            if (uri == Channels.CONTENT_URI) {
                return MatrixCursor(arrayOf(Channels._ID, Channels.COLUMN_DISPLAY_NUMBER, Channels.COLUMN_DISPLAY_NAME, Channels.COLUMN_TYPE)).apply {
                    (1..channelCount).forEach { addRow(arrayOf<Any?>(it.toLong(), "$it", "Channel $it", Channels.TYPE_DVB_T)) }
                }
            }
            val id = uri.getQueryParameter("channel")
            if (id == slowChannel) reading.await(20, TimeUnit.SECONDS)
            if (id == brokenChannel) throw IllegalStateException("The TV's list failed")
            return MatrixCursor(
                arrayOf(Programs.COLUMN_TITLE, Programs.COLUMN_START_TIME_UTC_MILLIS, Programs.COLUMN_END_TIME_UTC_MILLIS, Programs.COLUMN_SHORT_DESCRIPTION),
            ).apply {
                addRow(arrayOf<Any?>("Show $id", now - 3_600_000, now + 3_600_000, "About $id"))
                addRow(arrayOf<Any?>("Later $id", now + 3_600_000, now + 7_200_000, null))
            }
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            logosAsked.incrementAndGet()
            throw FileNotFoundException("No logo")
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, sa: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, s: String?, sa: Array<out String>?) = 0
    }

    companion object {
        /** When the listings are from: the same however often they're read, as a TV's are. */
        private var now = 0L
        private var channelCount = 0
        private var broken = false
        private var brokenChannel: String? = null

        private val logosAsked = AtomicInteger()

        /** Not read until [reading] is done. */
        private var slowChannel: String? = null
        private var reading = CountDownLatch(1)
    }

    @Before
    fun setUp() {
        now = System.currentTimeMillis()
        channelCount = 0
        broken = false
        brokenChannel = null
        slowChannel = null
        logosAsked.set(0)
        reading = CountDownLatch(1)
        Robolectric.setupContentProvider(Listings::class.java, TvContract.AUTHORITY)
    }

    private fun waitForText(text: String) = compose.waitFor { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun allowed(channels: Int) {
        channelCount = channels
        shadowOf(app).grantPermissions(SharedWatching.PERMISSION)
        comeBack()
    }

    private fun comeBack() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }

    @Test
    fun `asks to read the listings before it says there are no channels`() {
        waitForText("See what's on now")
        compose.onNodeWithText("Allow").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf(SharedWatching.PERMISSION), shadowOf(compose.activity).lastRequestedPermission.requestedPermissions.toList())
        allowed(channels = 0)
        waitForText("No channels yet")
        compose.onNodeWithText("Play Store").assertIsFocused()
    }

    @Test
    fun `a TV that fails to say isn't one with no channels, and can be tried again`() {
        broken = true
        allowed(channels = 2)
        waitForText("Couldn't read your TV's channels")
        broken = false
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        waitForText("Show 1")
        // Once there's a guide, it's kept.
        broken = true
        compose.runOnUiThread { app.refreshGuide() }
        comeBack()
        compose.onNodeWithText("Show 2").assertIsDisplayed()
    }

    @Test
    fun `OK tunes to the channel, and hiding every channel can be undone`() {
        allowed(channels = 2)
        waitForText("About 1")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val opened = shadowOf(app)
        compose.waitFor { opened.peekNextStartedActivity() != null }
        opened.nextStartedActivity.run {
            assertEquals(Intent.ACTION_VIEW, action)
            assertEquals(TvContract.buildChannelUri(2), data)
        }
        repeat(2) {
            compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
            compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
            compose.onNodeWithText("Hide channel").assertIsFocused()
            compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
            compose.waitFor { compose.onAllNodes(hasContentDescription("Channel", substring = true)).fetchSemanticsNodes().size == 2 - 2 * it }
        }
        waitForText("All your channels are hidden")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        waitForText("Show 1")
    }

    @Test
    fun `coming back is back to what's on now, on the same channel`() {
        allowed(channels = 2)
        waitForText("About 1")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNode(hasContentDescription("Later 2", substring = true)).assertIsFocused()
        comeBack()
        waitForText("About 2")
        compose.onNode(hasContentDescription("Show 2", substring = true)).assertIsFocused()
    }

    @Test
    fun `coming back looks again for a logo that was missing`() {
        allowed(channels = 1)
        waitForText("Show 1")
        compose.waitFor { logosAsked.get() == 1 }
        comeBack()
        compose.waitFor { logosAsked.get() == 2 }
    }

    @Test
    fun `shows a loading state while channels are read, then focuses the first program`() {
        slowChannel = "1"
        try {
            allowed(channels = 2)
            waitForText("Loading…")
            compose.onNodeWithText("Live TV").assertIsDisplayed()
            compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
            compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        } finally {
            reading.countDown()
        }
        waitForText("Show 1")
        compose.onNode(hasContentDescription("Show 1", substring = true)).assertIsFocused()
    }

    @Test
    fun `added channels stay visible while retrying an unreadable TV guide`() {
        testApp.listings = ukListings("The Harbour")
        broken = true
        runBlocking { app.home.setListings(UkGuide, "https://example.com/epg.xml") }
        allowed(channels = 1)
        waitForText("The Harbour")
        assertEquals(GuideState.Unreadable, app.guide.value)

        broken = false
        slowChannel = "1"
        try {
            comeBack()
            compose.waitFor { app.lineup.value?.isLoading == true }
            compose.onNodeWithText("BBC One").assertIsDisplayed()
            compose.onNode(hasContentDescription("BBC One, The Harbour", substring = true)).assertIsDisplayed()
            compose.onNodeWithText("Loading…").assertDoesNotExist()
        } finally {
            reading.countDown()
        }
        waitForText("Show 1")
    }

    @Test
    fun `coming back hours later shows the first channels while the rest are read`() {
        now -= 10 * 3_600_000L
        allowed(channels = 40)
        compose.waitFor { (app.guide.value as? GuideState.Channels)?.channels?.last()?.programs != null }
        now += 10 * 3_600_000L
        slowChannel = "30"
        try {
            comeBack()
            waitForText("About 1")
            // Not yet known to have nothing listed.
            assertEquals(null, (app.guide.value as GuideState.Channels).channels.last().programs)
        } finally {
            reading.countDown()
        }
        compose.waitFor { (app.guide.value as GuideState.Channels).channels.last().programs != null }
    }

    @Test
    fun `a favorite channel is read with the first ones, and a hidden one last`() {
        allowed(channels = 40)
        compose.waitFor { (app.guide.value as? GuideState.Channels)?.channels?.last()?.programs != null }
        val channels = (app.guide.value as GuideState.Channels).channels
        app.home.setFavoriteChannel(channels[39].key, true)
        app.home.hideChannel(channels[1].key)
        runBlocking { withTimeout(10_000) { app.lineup.first { it?.channels?.size == 39 && it.arrangement.choices.favorites.isNotEmpty() } } }
        now += 60_000
        slowChannel = "2"
        try {
            comeBack()
            // All but the hidden one have been read by the time it's asked about.
            compose.waitFor { (app.guide.value as GuideState.Channels).channels[39].programs?.first()?.startMillis == now - 3_600_000 }
        } finally {
            reading.countDown()
        }
    }

    private fun chooseRemindMe() {
        allowed(channels = 1)
        waitForText("About 1")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Remind me").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    private fun reminders() = runBlocking { app.home.state.first().reminders.map { it.title } }

    @Test
    fun `sets a reminder at once if they can show over other apps`() {
        ShadowSettings.setCanDrawOverlays(true)
        chooseRemindMe()
        compose.waitFor { reminders() == listOf("Later 1") }
        compose.waitFor { ShadowToast.getTextOfLatestToast() == "Reminder set" }
        compose.waitFor { compose.onAllNodes(hasContentDescription("Reminder set", substring = true)).fetchSemanticsNodes().size == 1 }
    }

    @Test
    fun `asks once to show reminders over other apps, and keeps the reminder if Android closes Live TV meanwhile`() {
        ShadowSettings.setCanDrawOverlays(false)
        chooseRemindMe()
        waitForText("Show reminders over other apps?")
        compose.onNodeWithText("Allow").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val asked = shadowOf(compose.activity).nextStartedActivityForResult
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, asked.intent.action)
        assertEquals("package:${app.packageName}", asked.intent.dataString)
        assertEquals(emptyList<String>(), reminders())
        ShadowSettings.setCanDrawOverlays(true)
        compose.activityRule.scenario.recreate()
        compose.runOnUiThread {
            compose.activity.activityResultRegistry.dispatchResult(asked.requestCode, android.app.Activity.RESULT_CANCELED, null)
        }
        compose.waitFor { reminders() == listOf("Later 1") }
    }

    @Test
    fun `not now means a notification, without asking about other apps again`() {
        ShadowSettings.setCanDrawOverlays(false)
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
        notifications.setNotificationsEnabled(false)
        chooseRemindMe()
        waitForText("Show reminders over other apps?")
        // Back leaves it unset, with the program still selected.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNode(hasContentDescription("Later 1", substring = true)).assertIsFocused()
        assertEquals(emptyList<String>(), reminders())
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        waitForText("Show reminders over other apps?")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Not now").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val asked = shadowOf(compose.activity).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked.requestedPermissions.toList())
        // Refused, so nothing could be shown, and it says so.
        compose.runOnUiThread {
            compose.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
        }
        compose.waitFor { ShadowToast.getTextOfLatestToast() == "Reminders need notifications, or to show over other apps" }
        assertEquals(emptyList<String>(), reminders())

        compose.waitFor { runBlocking { app.home.state.first().declinedReminderBanner } }
        notifications.setNotificationsEnabled(true)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { reminders() == listOf("Later 1") }
        compose.waitFor { ShadowToast.getTextOfLatestToast() == "Reminder set, but it may not show over other apps" }
    }

    private val testApp get() = app as TestTellypadApp

    /** UK listings with BBC One's [title] on now. */
    private fun ukListings(title: String): String {
        val time = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.ROOT)
        return """<tv><programme channel="BBCOneLondonHD.uk" start="${time.format(now - 3_600_000)}" stop="${time.format(now + 3_600_000)}"><title>$title</title></programme></tv>"""
    }

    @Test
    fun `the UK channels fill an empty guide, and OK opens one in its app's store page if it isn't here`() {
        testApp.listings = ukListings("The Harbour")
        allowed(channels = 0)
        waitForText("No channels yet")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.onNodeWithText("More channels").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val settings = shadowOf(app).nextStartedActivity
        assertEquals(SettingsActivity::class.java.name, settings.component?.className)
        assertTrue(settings.getBooleanExtra("tv.tellypad.MORE_CHANNELS", false))
        runBlocking { app.home.setListings(UkGuide, "https://example.com/epg.xml") }
        comeBack()
        waitForText("BBC One")
        compose.waitFor { compose.onAllNodes(hasContentDescription("BBC One, The Harbour", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("ITV1").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { shadowOf(app).peekNextStartedActivity() != null }
        assertEquals("bbc.iplayer.android", shadowOf(app).nextStartedActivity.data?.getQueryParameter("id"))
    }

    @Test
    fun `the UK channels go after the TV's own, and stay when new listings can't be read`() {
        testApp.listings = ukListings("The Harbour")
        // The TV's own first, so that's what is selected, and stays so.
        allowed(channels = 1)
        waitForText("Show 1")
        runBlocking { app.home.setListings(UkGuide, "https://example.com/epg.xml") }
        comeBack()
        waitForText("The Harbour")
        assertEquals(listOf("Channel 1", "BBC One", "BBC Two"), app.lineup.value?.channels?.toList()?.take(3)?.map { it.channel.name })
        // Somewhere else, that can't be reached.
        testApp.listings = null
        runBlocking { app.home.setListings(UkGuide, "https://example.com/other.xml") }
        comeBack()
        compose.waitFor { ShadowToast.getTextOfLatestToast() == "Couldn't get listings for UK. Check More channels in Tellypad settings." }
        compose.onNodeWithText("BBC One").assertIsDisplayed()
        // Off, they go.
        runBlocking { app.home.setListings(UkGuide, null) }
        comeBack()
        compose.waitFor { app.lineup.value?.channels?.size == 1 }
    }

    @Test
    fun `the Australian channels go after the UK ones, and say when their listings can't be read`() {
        allowed(channels = 1)
        waitForText("Show 1")
        testApp.listings = ukListings("The Harbour")
        runBlocking { app.home.setListings(UkGuide, "https://example.com/epg.xml") }
        comeBack()
        waitForText("The Harbour")
        // These aren't Australian listings.
        runBlocking { app.home.setListings(AustralianGuide, "https://example.com/au.xml") }
        comeBack()
        compose.waitFor { ShadowToast.getTextOfLatestToast() == "Couldn't get listings for Australia. Check More channels in Tellypad settings." }
        val names = app.lineup.value?.channels?.toList()?.map { it.channel.name }.orEmpty()
        assertEquals(listOf("Channel 1", "BBC One"), names.take(2))
        assertEquals("S4C", names[names.indexOf("ABC TV") - 1])
    }

    @Test
    fun `listings that fail before the page is up are still reported`() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        testApp.listings = null
        runBlocking {
            app.home.setListings(UkGuide, "https://example.com/other.xml")
            app.refreshGuide()
            withTimeout(10_000) {
                app.addedGuides.first().reading?.join()
                // Nothing was listening when it failed.
                app.addedGuides.first().failed.first()
            }
        }
    }

    @Test
    fun `channels are put in order without waiting on the main thread`() {
        allowed(channels = 3)
        waitForText("Show 1")
        app.home.setFavoriteChannel((app.guide.value as GuideState.Channels).channels.last().key, true)
        // This blocks the main thread, so nothing that needs it could finish.
        val lineup = runBlocking { withTimeout(10_000) { app.lineup.first { it?.arrangement?.choices?.favorites?.isNotEmpty() == true } } }
        assertEquals(listOf(3L, 1L, 2L), lineup?.channels?.toList()?.map { it.channel.id })
        compose.waitFor { compose.onAllNodes(hasContentDescription("Channel", substring = true)).fetchSemanticsNodes().size == 6 }
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        waitForText("About 3")
    }

    @Test
    fun `the first channels show while the rest are read, and one that fails doesn't stop them`() {
        channelCount = 40
        brokenChannel = "3"
        shadowOf(app).grantPermissions(SharedWatching.PERMISSION)
        val parts = mutableListOf<GuideState.Channels>()
        val guide = LiveTvGuide(app).loadGuide { parts += it } as GuideState.Channels
        assertEquals((1L..40L).toList(), parts.single().channels.map { it.channel.id })
        assertEquals(listOf(3L) + (22L..40L), parts.single().channels.filter { it.programs == null }.map { it.channel.id })
        assertEquals(listOf(3L), guide.channels.filter { it.programs == null }.map { it.channel.id })
        assertEquals(listOf("Show 40", "Later 40"), guide.channels.last().programs?.map { it.title })
    }

    @Test
    fun `a filter with nothing in it says so, and Back or OK shows every channel`() {
        allowed(channels = 2)
        waitForText("About 1")
        for (leave in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BACK)) {
            compose.press(KeyEvent.KEYCODE_DPAD_UP)
            compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
            compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
            compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
            waitForText("No favorite channels")
            compose.onNodeWithText("Show all channels").assertIsFocused()
            compose.press(leave)
            waitForText("About 1")
        }
    }

    @Test
    fun `the filter is kept on coming back from a channel`() {
        allowed(channels = 2)
        waitForText("About 1")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        // It's first once it's saved.
        compose.waitFor { compose.onAllNodes(hasContentDescription("Favorite")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { compose.onAllNodes(hasContentDescription("Channel", substring = true)).fetchSemanticsNodes().size == 2 }
        comeBack()
        compose.waitForIdle()
        compose.onNodeWithText("Favorites").assertIsDisplayed()
        compose.onNodeWithText("Show 1").assertDoesNotExist()
    }
}
