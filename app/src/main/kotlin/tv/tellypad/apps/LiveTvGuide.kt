package tv.tellypad.apps

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.tv.TvContract
import android.media.tv.TvContract.Channels
import android.media.tv.TvContract.Programs
import androidx.annotation.WorkerThread
import com.mikelward.androidlog.safe
import tv.tellypad.core.ChannelChoices
import tv.tellypad.core.ChannelRow
import tv.tellypad.core.Guide
import tv.tellypad.core.GuideChannel
import tv.tellypad.core.LiveChannel
import tv.tellypad.core.LiveTv
import tv.tellypad.core.ProgramRow
import tv.tellypad.core.TellypadLog

/** What the guide has to show. */
sealed interface GuideState {
    data object Loading : GuideState

    /** Tellypad hasn't been allowed to read the TV's listings. */
    data object NotAllowed : GuideState

    /** The TV failed to say, which isn't the same as having no channels. */
    data object Unreadable : GuideState

    data class Channels(val channels: List<GuideChannel>) : GuideState

    /** This with [more] channels after the TV's own, if there are any. Nothing shows until the TV's are known, as they go first. */
    fun with(more: List<GuideChannel>): GuideState = when {
        more.isEmpty() || this == Loading -> this
        this is Channels -> Channels(channels + more)
        else -> Channels(more)
    }
}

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
        val channels = readChannels().orEmpty()
        if (channels.isEmpty()) return emptyList()
        val liveChannelIds = channels.filter { it.isShown }.map { it.id }.distinct()
        val programs = readPrograms(liveChannelIds, nowMillis)
        val built = LiveTv.build(channels, programs, nowMillis)
        TellypadLog.event("live: %s channels", safe(built.size))
        return built
    }

    /**
     * Every channel with what's on it from now, for as far as the guide goes. Each channel is asked
     * about in turn, in the user's order and those they hid last, so [onPart] gets the first
     * screenfuls while the rest are read. Until then, the rest have what was read [earlier].
     */
    @WorkerThread
    open fun loadGuide(
        choices: ChannelChoices = ChannelChoices(),
        earlier: List<GuideChannel> = emptyList(),
        onPart: (GuideState.Channels) -> Unit = {},
    ): GuideState {
        if (!isAllowed()) return GuideState.NotAllowed
        val rows = Guide.order(readChannels() ?: return GuideState.Unreadable)
        val start = Guide.startAt(now())
        val before = earlier.associate { it.channel.id to it.programs }
        val channels = rows.mapTo(ArrayList()) { Guide.channel(it, null).copy(programs = before[it.id]) }
        val places = rows.withIndex().associate { it.value.id to it.index }
        val inTurn = Guide.arrange(channels, choices) + channels.filter { it.key in choices.hidden }
        inTurn.forEachIndexed { turn, channel ->
            val place = places.getValue(channel.channel.id)
            channels[place] = Guide.channel(rows[place], readSchedule(channel.channel.id, start, start + Guide.LENGTH))
            if (turn == FIRST_PART - 1) onPart(GuideState.Channels(channels.toList()))
        }
        TellypadLog.event("guide: %s channels, %s with listings", safe(channels.size), safe(channels.count { !it.programs.isNullOrEmpty() }))
        return GuideState.Channels(channels)
    }

    /** Null if the TV failed to say. */
    private fun readSchedule(channelId: Long, from: Long, until: Long): List<ProgramRow>? = try {
        context.contentResolver.query(TvContract.buildProgramsUriForChannel(channelId, from, until), SCHEDULE_PROJECTION, null, null, null)?.use { rows ->
            generateSequence { if (rows.moveToNext()) rows else null }.map { it.program(channelId) }.toList()
        } ?: emptyList()
    } catch (e: RuntimeException) {
        TellypadLog.failure(e, "guide: couldn't read a channel's programs")
        null
    }

    /** Null if the TV failed to say. */
    private fun readChannels(): List<ChannelRow>? = try {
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
                    link = row.string(Channels.COLUMN_APP_LINK_INTENT_URI),
                    inputId = row.string(Channels.COLUMN_INPUT_ID),
                )
            }.toList().also { read ->
                // Why there are none to show, when there aren't.
                TellypadLog.event(
                    "live: read %s channels: %s to show, %s hidden by the TV, %s rows of films",
                    safe(read.size), safe(read.count { it.isShown }), safe(read.count { it.isHiddenByTv }), safe(read.count { it.isRowOfFilms }),
                )
            }
        } ?: emptyList()
    } catch (e: RuntimeException) {
        TellypadLog.failure(e, "live: couldn't read channels")
        null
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
                        val program = rows.program(channelId)
                        val start = program.startMillis ?: continue
                        if ((program.endMillis ?: continue) <= nowMillis || program.title.isNullOrBlank()) continue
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

    private fun Cursor.program(channelId: Long) = ProgramRow(
        channelId = long(Programs.COLUMN_CHANNEL_ID) ?: channelId,
        title = string(Programs.COLUMN_TITLE),
        startMillis = long(Programs.COLUMN_START_TIME_UTC_MILLIS),
        endMillis = long(Programs.COLUMN_END_TIME_UTC_MILLIS),
        poster = string(Programs.COLUMN_POSTER_ART_URI),
        thumbnail = string(Programs.COLUMN_THUMBNAIL_URI),
        description = string(Programs.COLUMN_SHORT_DESCRIPTION),
        genres = string(Programs.COLUMN_CANONICAL_GENRE)?.let(Programs.Genres::decode).orEmpty().toList(),
    )

    private fun Cursor.string(column: String): String? = getColumnIndex(column).takeIf { it >= 0 }?.let(::getString)

    private fun Cursor.long(column: String): Long? = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong)

    private companion object {
        /** How far ahead a program after a gap is looked for. */
        const val LOOK_AHEAD_MILLIS = 6 * 60 * 60 * 1000L

        /** A few screenfuls of the guide. */
        const val FIRST_PART = 3 * Guide.ROWS

        val CHANNEL_PROJECTION = arrayOf(
            Channels._ID,
            Channels.COLUMN_DISPLAY_NUMBER,
            Channels.COLUMN_DISPLAY_NAME,
            Channels.COLUMN_BROWSABLE,
            Channels.COLUMN_TYPE,
            Channels.COLUMN_PACKAGE_NAME,
            Channels.COLUMN_APP_LINK_INTENT_URI,
            Channels.COLUMN_INPUT_ID,
        )
        val PROGRAM_PROJECTION = arrayOf(
            Programs.COLUMN_CHANNEL_ID,
            Programs.COLUMN_TITLE,
            Programs.COLUMN_START_TIME_UTC_MILLIS,
            Programs.COLUMN_END_TIME_UTC_MILLIS,
            Programs.COLUMN_POSTER_ART_URI,
            Programs.COLUMN_THUMBNAIL_URI,
            Programs.COLUMN_CANONICAL_GENRE,
        )
        val SCHEDULE_PROJECTION = PROGRAM_PROJECTION + Programs.COLUMN_SHORT_DESCRIPTION
    }
}
