package tv.tellypad.apps

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.tv.TvContract
import android.media.tv.TvContract.Channels
import android.media.tv.TvContract.Programs
import androidx.annotation.WorkerThread
import com.mikelward.androidlog.safe
import tv.tellypad.core.ChannelRow
import tv.tellypad.core.LiveChannel
import tv.tellypad.core.LiveTv
import tv.tellypad.core.ProgramRow
import tv.tellypad.core.TellypadLog

/** Reads live TV channels and currently-airing EPG programs from Android TV's TV Input Framework. */
open class LiveTvGuide(
    private val context: Context,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun isAllowed(): Boolean = context.checkSelfPermission(SharedWatching.PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Returns live TV channels with what's currently airing; empty when disallowed or unavailable. */
    @WorkerThread
    open fun load(): List<LiveChannel> {
        if (!isAllowed()) return emptyList()
        val nowMillis = now()
        val channels = readChannels()
        if (channels.isEmpty()) return emptyList()
        val liveChannelIds = channels
            .filter { it.browsable != 0L && it.type != LiveTv.TYPE_PREVIEW && !it.name.isNullOrBlank() }
            .map { it.id }
            .distinct()
        val programs = readCurrentPrograms(liveChannelIds, nowMillis)
        val built = LiveTv.build(channels, programs, nowMillis)
        TellypadLog.event("live: %s channels", safe(built.size))
        return built
    }

    private fun readChannels(): List<ChannelRow> = try {
        context.contentResolver.query(Channels.CONTENT_URI, CHANNEL_PROJECTION, null, null, null)?.use { rows ->
            generateSequence { if (rows.moveToNext()) rows else null }.mapNotNull { row ->
                val id = row.long(Channels._ID) ?: return@mapNotNull null
                ChannelRow(
                    id = id,
                    number = row.string(Channels.COLUMN_DISPLAY_NUMBER),
                    name = row.string(Channels.COLUMN_DISPLAY_NAME),
                    browsable = row.long(Channels.COLUMN_BROWSABLE),
                    type = row.string(Channels.COLUMN_TYPE),
                    packageName = row.string(Channels.COLUMN_PACKAGE_NAME),
                )
            }.toList()
        } ?: emptyList()
    } catch (e: RuntimeException) {
        TellypadLog.failure(e, "live: couldn't read channels")
        emptyList()
    }

    /**
     * Queries only programs overlapping [nowMillis] per live channel via
     * [TvContract.buildProgramsUriForChannel] and an explicit column projection, avoiding
     * materializing the full multi-day EPG.
     */
    private fun readCurrentPrograms(channelIds: List<Long>, nowMillis: Long): List<ProgramRow> {
        val current = ArrayList<ProgramRow>(channelIds.size)
        for (channelId in channelIds) {
            val uri = TvContract.buildProgramsUriForChannel(channelId, nowMillis, nowMillis)
            try {
                context.contentResolver.query(uri, PROGRAM_PROJECTION, null, null, null)?.use { rows ->
                    while (rows.moveToNext()) {
                        val start = rows.long(Programs.COLUMN_START_TIME_UTC_MILLIS) ?: continue
                        val end = rows.long(Programs.COLUMN_END_TIME_UTC_MILLIS) ?: continue
                        if (start <= nowMillis && nowMillis < end) {
                            val title = rows.string(Programs.COLUMN_TITLE)?.takeIf { it.isNotBlank() } ?: continue
                            current += ProgramRow(
                                channelId = rows.long(Programs.COLUMN_CHANNEL_ID) ?: channelId,
                                title = title,
                                startMillis = start,
                                endMillis = end,
                                poster = rows.string(Programs.COLUMN_POSTER_ART_URI),
                                thumbnail = rows.string(Programs.COLUMN_THUMBNAIL_URI),
                            )
                            break
                        }
                    }
                }
            } catch (e: RuntimeException) {
                TellypadLog.failure(e, "live: couldn't read current program for channel")
            }
        }
        return current
    }

    private fun Cursor.string(column: String): String? = getColumnIndex(column).takeIf { it >= 0 }?.let(::getString)

    private fun Cursor.long(column: String): Long? = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong)

    private companion object {
        val CHANNEL_PROJECTION = arrayOf(
            Channels._ID,
            Channels.COLUMN_DISPLAY_NUMBER,
            Channels.COLUMN_DISPLAY_NAME,
            Channels.COLUMN_BROWSABLE,
            Channels.COLUMN_TYPE,
            Channels.COLUMN_PACKAGE_NAME,
        )
        val PROGRAM_PROJECTION = arrayOf(
            Programs.COLUMN_CHANNEL_ID,
            Programs.COLUMN_TITLE,
            Programs.COLUMN_START_TIME_UTC_MILLIS,
            Programs.COLUMN_END_TIME_UTC_MILLIS,
            Programs.COLUMN_POSTER_ART_URI,
            Programs.COLUMN_THUMBNAIL_URI,
        )
    }
}
