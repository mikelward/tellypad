package tv.tellypad.apps

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.tv.TvContract.PreviewPrograms
import androidx.annotation.WorkerThread
import com.mikelward.androidlog.safe
import tv.tellypad.core.PreviewRow
import tv.tellypad.core.SharedCatalog
import tv.tellypad.core.SharedProgram
import tv.tellypad.core.TellypadLog

/** Reads films and shows apps already share on Android TV's home screen rows (`PreviewPrograms`). */
open class SharedPrograms(private val context: Context) {

    fun isAllowed(): Boolean = context.checkSelfPermission(SharedWatching.PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Returns deduplicated shared preview programs on this TV; empty when disallowed or unavailable. */
    @WorkerThread
    open fun load(): List<SharedProgram> {
        if (!isAllowed()) return emptyList()
        return try {
            // Android refuses selection/sort from non-system apps; query all columns safely.
            context.contentResolver.query(PreviewPrograms.CONTENT_URI, null, null, null, null)?.use { rows ->
                val raw = generateSequence { if (rows.moveToNext()) rows else null }.mapNotNull(::read).toList()
                val items = SharedCatalog.deduplicate(raw)
                TellypadLog.event("catalog: %s shared", safe(items.size))
                items
            } ?: run {
                TellypadLog.warning("catalog: this TV has no shared program rows")
                emptyList()
            }
        } catch (e: RuntimeException) {
            TellypadLog.failure(e, "catalog: couldn't read shared program rows")
            emptyList()
        }
    }

    private fun read(row: Cursor): SharedProgram? = SharedCatalog.read(
        PreviewRow(
            packageName = row.string(PreviewPrograms.COLUMN_PACKAGE_NAME),
            title = row.string(PreviewPrograms.COLUMN_TITLE),
            browsable = row.long(PreviewPrograms.COLUMN_BROWSABLE),
            poster = row.string(PreviewPrograms.COLUMN_POSTER_ART_URI),
            thumbnail = row.string(PreviewPrograms.COLUMN_THUMBNAIL_URI),
            link = row.string(PreviewPrograms.COLUMN_INTENT_URI),
            releaseDate = row.string(PreviewPrograms.COLUMN_RELEASE_DATE),
            availability = row.long(PreviewPrograms.COLUMN_AVAILABILITY),
            offerPrice = row.string(PreviewPrograms.COLUMN_OFFER_PRICE),
            type = row.long(PreviewPrograms.COLUMN_TYPE),
        ),
    )

    private fun Cursor.string(column: String): String? = getColumnIndex(column).takeIf { it >= 0 }?.let(::getString)

    private fun Cursor.long(column: String): Long? = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong)
}
