package tv.tellypad.apps

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.provider.Settings
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.tellypad.LiveTvActivity
import tv.tellypad.R
import tv.tellypad.core.Reminder
import tv.tellypad.core.TellypadLog
import java.util.Date

/** Says what's about to start, over whatever's on: a small banner if that's allowed, or else a notification. */
open class ReminderNotice(private val context: Context) {
    open suspend fun show(due: List<Reminder>, now: Long) {
        // Only a window's own calls need the main thread.
        if (canShowBanner(context) && withContext(Dispatchers.Main) { showBanner(due, now) }) {
            TellypadLog.event("reminders: showed a banner")
        } else {
            withContext(Dispatchers.IO) { notify(due, now) }
        }
    }

    private fun showBanner(due: List<Reminder>, now: Long): Boolean = try {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val over = context.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        val windows = over.getSystemService(WindowManager::class.java)
        val banner = reminderBanner(over, due, now)
        windows.addView(banner, bannerPlace(over))
        banner.postDelayed({ windows.removeView(banner) }, SHOWN_MILLIS)
        true
    } catch (e: RuntimeException) {
        // The access can be taken away at any moment, and a TV can refuse the window.
        TellypadLog.failure(e, "reminders: couldn't show a banner")
        false
    }

    private fun bannerPlace(over: Context) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // The remote keeps working the app underneath.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.END
        x = over.px(48)
        y = over.px(27)
        title = over.getString(R.string.reminders)
    }

    private fun notify(due: List<Reminder>, now: Long) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) {
            TellypadLog.warning("reminders: neither a banner nor a notification is allowed")
            return
        }
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.reminders), NotificationManager.IMPORTANCE_HIGH),
        )
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, LiveTvActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        due.forEach { reminder ->
            notifications.notify(
                "${reminder.channelKey}@${reminder.startMillis}",
                NOTIFICATION,
                Notification.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notifications)
                    .setContentTitle(reminder.title)
                    .setContentText(reminderText(context, reminder, now))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setTimeoutAfter(reminder.endMillis - now)
                    .build(),
            )
        }
        TellypadLog.event("reminders: showed a notification")
    }

    companion object {
        private const val SHOWN_MILLIS = 15_000L
        private const val CHANNEL = "reminders"
        private const val NOTIFICATION = 1

        suspend fun canShowBanner(context: Context): Boolean = withContext(Dispatchers.IO) { Settings.canDrawOverlays(context) }

        /** Android's screen to allow it. Not every TV has one. */
        fun bannerAccess(context: Context) = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null))

        suspend fun canNotify(context: Context): Boolean =
            withContext(Dispatchers.IO) { context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() }
    }
}

/** Such as `Starts at 21:00 on BBC One`. */
internal fun reminderText(context: Context, reminder: Reminder, now: Long): String = context.getString(
    if (reminder.startMillis > now) R.string.starts_at else R.string.started_at,
    DateFormat.getTimeFormat(context).format(Date(reminder.startMillis)),
    reminder.channelName,
)

private fun Context.px(dp: Int) = (dp * resources.displayMetrics.density).toInt()

/** Plain views, as Compose needs an activity's lifecycle that a window over other apps doesn't have. */
internal fun reminderBanner(context: Context, due: List<Reminder>, now: Long): View = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    background = GradientDrawable().apply {
        setColor(tv.tellypad.ui.TellypadPalette.Default.panel.toArgb())
        setStroke(context.px(1), tv.tellypad.ui.TellypadPalette.Default.onNow.toArgb())
        cornerRadius = context.px(12).toFloat()
    }
    setPadding(context.px(16), context.px(12), context.px(16), context.px(12))
    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    fun line(words: String, size: Float, color: Int, above: Int, bold: Boolean) = addView(
        TextView(context).apply {
            text = words
            textSize = size
            setTextColor(color)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = context.px(320)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        },
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.px(above) },
    )
    due.take(MAX_SHOWN).forEachIndexed { index, reminder ->
        line(reminder.title, 16f, tv.tellypad.ui.TellypadPalette.Default.text.toArgb(), above = if (index == 0) 0 else 8, bold = true)
        line(reminderText(context, reminder, now), 13f, tv.tellypad.ui.TellypadPalette.Default.textSecondary.toArgb(), above = 0, bold = false)
    }
    if (due.size > MAX_SHOWN) {
        val more = due.size - MAX_SHOWN
        line(context.resources.getQuantityString(R.plurals.more_reminders, more, more), 13f, tv.tellypad.ui.TellypadPalette.Default.textSecondary.toArgb(), above = 8, bold = false)
    }
}

private const val MAX_SHOWN = 3
