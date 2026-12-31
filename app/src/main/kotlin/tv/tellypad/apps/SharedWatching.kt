package tv.tellypad.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.tv.TvContract.WatchNextPrograms
import androidx.annotation.WorkerThread
import com.mikelward.androidlog.safe
import tv.tellypad.core.SharedRow
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.WatchItem
import tv.tellypad.core.Watching
import java.net.URISyntaxException

/** The list of part-watched shows that apps share with Android TV. */
open class SharedWatching(private val context: Context) {

    /** Whether this device defines Android TV's shared listings permission (`READ_TV_LISTINGS`). */
    open fun isAvailable(): Boolean = try {
        context.packageManager.getPermissionInfo(PERMISSION, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        // Expected on phones and tablets without Android TV's TvProvider.
        TellypadLog.verbose("watching: %s not defined on this device", safe(PERMISSION))
        false
    }

    fun isAllowed(): Boolean = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Null when Android won't say; empty when no app shares anything. */
    @WorkerThread
    open fun load(): List<WatchItem>? {
        if (!isAllowed()) return emptyList()
        return try {
            // Android refuses any selection or order from an app that isn't part of the system.
            // Every column it has: naming one it lacks would lose the whole list.
            context.contentResolver.query(WatchNextPrograms.CONTENT_URI, null, null, null, null)?.use { rows ->
                val items = generateSequence { if (rows.moveToNext()) rows else null }.mapNotNull(::read).toList()
                TellypadLog.event("watching: %s shared", safe(items.size))
                items
            } ?: run {
                TellypadLog.warning("watching: this TV has no shared list")
                emptyList()
            }
        } catch (e: RuntimeException) {
            // Refused, or the TV's list failed.
            TellypadLog.failure(e, "watching: couldn't read the shared list")
            null
        }
    }

    private fun read(row: Cursor): WatchItem? = Watching.read(
        SharedRow(
            packageName = row.string(WatchNextPrograms.COLUMN_PACKAGE_NAME),
            title = row.string(WatchNextPrograms.COLUMN_TITLE),
            browsable = row.long(WatchNextPrograms.COLUMN_BROWSABLE),
            type = row.long(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE),
            positionMillis = row.long(WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS),
            durationMillis = row.long(WatchNextPrograms.COLUMN_DURATION_MILLIS),
            engagedAt = row.long(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS),
            poster = row.string(WatchNextPrograms.COLUMN_POSTER_ART_URI),
            thumbnail = row.string(WatchNextPrograms.COLUMN_THUMBNAIL_URI),
            link = row.string(WatchNextPrograms.COLUMN_INTENT_URI),
            programType = row.long(WatchNextPrograms.COLUMN_TYPE),
        ),
    )

    /** Null where the TV's list has no such column, or nothing in it. */
    private fun Cursor.string(column: String): String? = getColumnIndex(column).takeIf { it >= 0 }?.let(::getString)

    private fun Cursor.long(column: String): Long? = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong)

    companion object {
        const val PERMISSION = "android.permission.READ_TV_LISTINGS"
    }
}

/**
 * The intent in [link], which [packageName] wrote, held to that app: it can't name another app,
 * borrow Tellypad's access to anything, or reach a screen its own app doesn't export. Null if it
 * can't be read.
 */
fun linkIntent(link: String, packageName: String): Intent? = try {
    Intent.parseUri(link, Intent.URI_INTENT_SCHEME or Intent.URI_ANDROID_APP_SCHEME).apply {
        selector = null
        if (component?.packageName != packageName) component = null
        setPackage(packageName)
        flags = 0
        clipData = null
    }
} catch (e: URISyntaxException) {
    TellypadLog.failure(e, "watching: %s gave an unreadable link", packageName)
    null
}
