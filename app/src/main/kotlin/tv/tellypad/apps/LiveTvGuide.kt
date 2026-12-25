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
        val programs = readPrograms(liveChannelIds, nowMillis)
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
     * Reads what's on now per live channel or, in a gap, what's on next, via
     * [TvContract.buildProgramsUriForChannel] and an explicit column projection. Looks only
     * [LOOK_AHEAD_MILLIS] ahead, avoiding the full multi-day EPG.
     */
    private fun readPrograms(channelIds: List<Long>, nowMillis: Long): List<ProgramRow> {
        val programs = ArrayList<ProgramRow>(channelIds.size)
        for (channelId in channelIds) {
            val uri = TvContract.buildProgramsUriForChannel(channelId, nowMillis, nowMillis + LOOK_AHEAD_MILLIS)
            try {
                context.contentResolver.query(uri, PROGRAM_PROJECTION, null, null, null)?.use { rows ->
                    var next: ProgramRow? = null
                    while (rows.moveToNext()) {
                        val start = rows.long(Programs.COLUMN_START_TIME_UTC_MILLIS) ?: continue
                        val end = rows.long(Programs.COLUMN_END_TIME_UTC_MILLIS) ?: continue
                        if (end <= nowMillis) continue
                        val title = rows.string(Programs.COLUMN_TITLE)?.takeIf { it.isNotBlank() } ?: continue
                        val program = ProgramRow(
                            channelId = rows.long(Programs.COLUMN_CHANNEL_ID) ?: channelId,
                            title = title,
                            startMillis = start,
                            endMillis = end,
                            poster = rows.string(Programs.COLUMN_POSTER_ART_URI),
                            thumbnail = rows.string(Programs.COLUMN_THUMBNAIL_URI),
                        )
                        if (next == null || start < (next.startMillis ?: Long.MAX_VALUE)) next = program
                        // It's on now, so what follows doesn't matter yet.
                        if (start <= nowMillis) break
                    }
                    next?.let { programs += it }
                }
            } catch (e: RuntimeException) {
                TellypadLog.failure(e, "live: couldn't read a channel's programs")
            }
        }
        return programs
    }

    private fun Cursor.string(column: String): String? = getColumnIndex(column).takeIf { it >= 0 }?.let(::getString)

    private fun Cursor.long(column: String): Long? = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong)

    private companion object {
        /** How far ahead a program after a gap is looked for. */
        const val LOOK_AHEAD_MILLIS = 6 * 60 * 60 * 1000L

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
