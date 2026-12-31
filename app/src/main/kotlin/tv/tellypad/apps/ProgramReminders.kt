package tv.tellypad.apps

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tv.tellypad.HomeModel
import tv.tellypad.TellypadApp
import tv.tellypad.core.Reminder
import tv.tellypad.core.Reminders
import tv.tellypad.core.TellypadLog

/** Shows what the user asked to be reminded of, shortly before it starts. */
class ProgramReminders(
    private val context: Context,
    private val home: HomeModel,
    /** Off the main thread, and lasting longer than any screen. */
    private val scope: CoroutineScope,
    private val notice: ReminderNotice = ReminderNotice(context),
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** One change at a time, so the alarm is for what was saved last. */
    private val changing = Mutex()

    /** False if it couldn't be saved. */
    suspend fun set(reminder: Reminder): Boolean = change { Reminders.set(it, reminder) }

    /** False if that couldn't be saved. */
    suspend fun cancel(channelKey: String, startMillis: Long): Boolean = change { Reminders.cancel(it, channelKey, startMillis) }

    private suspend fun change(change: (List<Reminder>) -> List<Reminder>): Boolean =
        // Saved with its alarm even if whoever asked goes away.
        scope.async { changing.withLock { home.changeReminders(change).also { schedule() } } }.await()

    /** Sets the alarm again. Android forgets it when the TV restarts or the app is stopped. */
    suspend fun reschedule() = changing.withLock { schedule() }

    /** Shows what's due, unless nobody can see it, and sets the alarm for what's left. */
    suspend fun check() = changing.withLock {
        val at = now()
        val due = Reminders.due(home.state.first().reminders, at)
        // A TV on standby can still run alarms, with its screen off.
        val isOn = context.getSystemService(PowerManager::class.java).isInteractive
        TellypadLog.event("reminders: %s due, screen on %s", safe(due.size), safe(isOn))
        if (isOn) {
            if (due.isNotEmpty()) notice.show(due, at)
            home.changeReminders { Reminders.remaining(it, at) }
        }
        schedule()
    }

    private suspend fun schedule() {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val alarm = PendingIntent.getBroadcast(
            context, 0, Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val next = Reminders.nextCheck(home.state.first().reminders, now())
        if (next == null) {
            alarms.cancel(alarm)
        } else {
            // Doesn't wake the TV: it comes when the TV is next on.
            alarms.setWindow(AlarmManager.RTC, next, Reminders.WINDOW, alarm)
        }
    }
}

/** Runs when a reminder is due, and when the TV starts, as that clears alarms. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TellypadApp
        val pending = goAsync()
        app.appScope.launch {
            try {
                if (intent.action == Intent.ACTION_BOOT_COMPLETED) app.reminders.reschedule() else app.reminders.check()
            } finally {
                pending.finish()
            }
        }
    }
}
