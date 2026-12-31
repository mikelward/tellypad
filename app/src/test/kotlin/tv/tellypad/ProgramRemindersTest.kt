package tv.tellypad

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Color
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings
import tv.tellypad.apps.ProgramReminders
import tv.tellypad.apps.ReminderNotice
import tv.tellypad.apps.reminderBanner
import tv.tellypad.core.Reminder

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProgramRemindersTest {
    private val app = ApplicationProvider.getApplicationContext<TellypadApp>()
    private val min = 60_000L

    /** 20:00 today, wherever the test runs. */
    private val eight = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 20)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    private var now = eight
    private val shown = mutableListOf<String>()
    private val notice = object : ReminderNotice(app) {
        override suspend fun show(due: List<Reminder>, now: Long) { shown += due.map { it.title } }
    }
    private val askedOn = java.util.concurrent.ConcurrentLinkedQueue<Thread>()
    private val reminders = ProgramReminders(app, app.home, app.appScope, notice) {
        askedOn += Thread.currentThread()
        now
    }
    private val alarm get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.singleOrNull()

    private fun reminder(title: String, startsIn: Int, channel: String = "BBC One") =
        Reminder(channel, channel, title, eight + startsIn * min, eight + (startsIn + 60) * min)

    private fun saved() = runBlocking { app.home.state.first().reminders.map { it.title } }

    @Test
    fun `the alarm is for the first reminder, and goes with the last`() = runBlocking {
        reminders.set(reminder("The Late Film", 120))
        reminders.set(reminder("Kitchen Rivals", 60))
        assertEquals(eight + 50 * min, alarm?.triggerAtMs)
        // It never wakes the TV.
        assertEquals(AlarmManager.RTC, alarm?.type)
        reminders.cancel("BBC One", eight + 60 * min)
        assertEquals(eight + 110 * min, alarm?.triggerAtMs)
        reminders.cancel("BBC One", eight + 120 * min)
        assertNull(alarm)
    }

    @Test
    fun `shows what's due once, and waits for the rest`() = runBlocking {
        reminders.set(reminder("Kitchen Rivals", 60))
        reminders.set(reminder("The Late Film", 120))
        now = eight + 55 * min
        reminders.check()
        reminders.check()
        assertEquals(listOf("Kitchen Rivals"), shown)
        assertEquals(listOf("The Late Film"), saved())
        assertEquals(eight + 110 * min, alarm?.triggerAtMs)
    }

    @Test
    fun `waits until the TV's screen is on, while the program is`() = runBlocking {
        val screen = shadowOf(app.getSystemService(PowerManager::class.java))
        reminders.set(reminder("Kitchen Rivals", 60))
        now = eight + 55 * min
        screen.turnScreenOn(false)
        reminders.check()
        assertEquals(emptyList<String>(), shown)
        now = eight + 70 * min
        screen.turnScreenOn(true)
        reminders.check()
        assertEquals(listOf("Kitchen Rivals"), shown)
    }

    @Test
    fun `the TV starting sets the alarm again`() {
        val start = System.currentTimeMillis() + 60 * min
        runBlocking { app.home.changeReminders { listOf(Reminder("BBC One", "BBC One", "Kitchen Rivals", start, start + 60 * min)) } }
        assertNull(alarm)
        app.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(app.packageName))
        val giveUp = System.nanoTime() + 10_000_000_000
        while (alarm == null && System.nanoTime() < giveUp) shadowOf(Looper.getMainLooper()).idle()
        assertEquals(start - 10 * min, alarm?.triggerAtMs)
    }

    @Test
    fun `sets the alarm even if Live TV closes while it's being saved`() {
        val liveTv = CoroutineScope(Dispatchers.Unconfined)
        liveTv.launch { reminders.set(reminder("Kitchen Rivals", 60)) }
        liveTv.cancel()
        val giveUp = System.nanoTime() + 10_000_000_000
        while (alarm == null && System.nanoTime() < giveUp) shadowOf(Looper.getMainLooper()).idle()
        assertEquals(eight + 50 * min, alarm?.triggerAtMs)
        assertEquals(listOf("Kitchen Rivals"), saved())
    }

    @Test
    fun `the main thread doesn't wait for Android to set an alarm or show a notification`() {
        // The test's own thread is the main one.
        runBlocking { reminders.set(reminder("Kitchen Rivals", 60)) }
        assertEquals(1, askedOn.size)
        assertFalse(Looper.getMainLooper().thread in askedOn)

        ShadowSettings.setCanDrawOverlays(false)
        val askedNotifications = java.util.concurrent.ConcurrentLinkedQueue<Thread>()
        val watched = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any? {
                if (name == NOTIFICATION_SERVICE) askedNotifications += Thread.currentThread()
                return super.getSystemService(name)
            }
        }
        show(reminder("Kitchen Rivals", 60), ReminderNotice(watched))
        assertEquals(1, askedNotifications.size)
        assertFalse(Looper.getMainLooper().thread in askedNotifications)
    }

    @Test
    fun `without access to show over other apps, it's a notification`() {
        ShadowSettings.setCanDrawOverlays(false)
        show(reminder("Kitchen Rivals", 60))
        val posted = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.single()
        assertEquals("Kitchen Rivals", posted.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Starts at ${time(60)} on BBC One", posted.extras.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `with it, there's no notification`() {
        ShadowSettings.setCanDrawOverlays(true)
        show(reminder("Kitchen Rivals", 60))
        assertEquals(0, shadowOf(app.getSystemService(NotificationManager::class.java)).size())
    }

    /** Shown on the main thread, which is the test's own, so it mustn't be blocked meanwhile. */
    private fun show(reminder: Reminder, notice: ReminderNotice = ReminderNotice(app)) {
        val showing = CoroutineScope(Dispatchers.Default).launch { notice.show(listOf(reminder), eight + 55 * min) }
        while (!showing.isCompleted) shadowOf(Looper.getMainLooper()).idle()
    }

    private fun time(minutes: Int): String = android.text.format.DateFormat.getTimeFormat(app).format(java.util.Date(eight + minutes * min))

    /** Where it goes, over what stands in for another app. */
    private fun capture(name: String, vararg due: Reminder) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val density = activity.resources.displayMetrics.density
        val screen = FrameLayout(activity).apply {
            setBackgroundColor(Color.rgb(70, 95, 80))
            setPadding(0, (27 * density).toInt(), (48 * density).toInt(), 0)
            addView(reminderBanner(activity, due.toList(), eight + 55 * min), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END))
        }
        activity.setContentView(screen)
        shadowOf(Looper.getMainLooper()).idle()
        screen.captureRoboImage("src/test/snapshots/images/$name.png")
    }

    @Test
    fun `banner screenshot`() = capture("reminder-banner", reminder("Kitchen Rivals", 60))

    @Test
    fun `several at once screenshot`() = capture(
        "reminder-banner-several",
        reminder("The Harbour", 50, "BBC Two"),
        reminder("A very long title that goes on for much longer than the banner is wide", 60),
        reminder("Grand Sheds", 60, "Channel 4"),
        reminder("Moonbase", 60, "Pluto Sci-Fi"),
    )
}
