package tv.tellypad.apps

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.tv.TvContract.Channels
import android.media.tv.TvContract.PreviewPrograms
import android.provider.BaseColumns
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
        val channelNames = loadPreviewChannelNames()
        return try {
            // Android refuses selection/sort from non-system apps; query all columns safely.
            context.contentResolver.query(PreviewPrograms.CONTENT_URI, null, null, null, null)?.use { rows ->
                val raw = generateSequence { if (rows.moveToNext()) rows else null }
                    .mapNotNull { read(it, channelNames) }
                    .toList()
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

    private fun loadPreviewChannelNames(): Map<Pair<String, Long>, String> = try {
        context.contentResolver.query(Channels.CONTENT_URI, null, null, null, null)?.use { rows ->
            val names = LinkedHashMap<Pair<String, Long>, String>()
            while (rows.moveToNext()) {
                if (rows.string(Channels.COLUMN_TYPE) != Channels.TYPE_PREVIEW) continue
                val id = rows.long(BaseColumns._ID) ?: continue
                val pkg = rows.string(Channels.COLUMN_PACKAGE_NAME)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val name = rows.string(Channels.COLUMN_DISPLAY_NAME)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                names[pkg to id] = name
            }
            names
        } ?: emptyMap()
    } catch (e: RuntimeException) {
        TellypadLog.failure(e, "catalog: couldn't read preview channel names")
        emptyMap()
    }

    private fun read(row: Cursor, channelNames: Map<Pair<String, Long>, String>): SharedProgram? {
        val packageName = row.string(PreviewPrograms.COLUMN_PACKAGE_NAME)
        val channelId = row.long(PreviewPrograms.COLUMN_CHANNEL_ID)
        val rowName = if (packageName != null && channelId != null) {
            channelNames[packageName.trim() to channelId]
        } else {
            null
        }
        return SharedCatalog.read(
            PreviewRow(
                packageName = packageName,
                title = row.string(PreviewPrograms.COLUMN_TITLE),
                browsable = row.long(PreviewPrograms.COLUMN_BROWSABLE),
                poster = row.string(PreviewPrograms.COLUMN_POSTER_ART_URI),
                thumbnail = row.string(PreviewPrograms.COLUMN_THUMBNAIL_URI),
                link = row.string(PreviewPrograms.COLUMN_INTENT_URI),
                releaseDate = row.string(PreviewPrograms.COLUMN_RELEASE_DATE),
                availability = row.long(PreviewPrograms.COLUMN_AVAILABILITY),
                offerPrice = row.string(PreviewPrograms.COLUMN_OFFER_PRICE),
                type = row.long(PreviewPrograms.COLUMN_TYPE),
                rowName = rowName,
                author = row.string(PreviewPrograms.COLUMN_AUTHOR),
                durationMillis = row.long(PreviewPrograms.COLUMN_DURATION_MILLIS),
                posterAspectRatio = row.long(PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO),
                thumbnailAspectRatio = row.long(PreviewPrograms.COLUMN_THUMBNAIL_ASPECT_RATIO),
            ),
        )
    }

    private fun Cursor.string(column: String): String? = getColumnIndex(column).takeIf { it >= 0 }?.let(::getString)

    private fun Cursor.long(column: String): Long? = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong)
}
