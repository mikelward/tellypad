package tv.tellypad.core

import java.util.Locale

/** Raw columns from Android TV's `TvContract.Channels` table for one channel. */
data class ChannelRow(
    val id: Long,
    val number: String?,
    val name: String?,
    val browsable: Long?,
    val type: String?,
    val packageName: String?,
    /** What the app that shares the channel says opens it. */
    val link: String? = null,
    /** The TV input service that provides this channel (`TvContract.Channels.COLUMN_INPUT_ID`). */
    val inputId: String? = null,
) {
    /** Package name from [inputId] (`<package>/<service>`), when present. */
    val inputPackage: String? get() = inputId?.substringBefore('/')?.orNull()

    /** From an app, rather than one the TV receives. */
    val isFromApp: Boolean get() = type == null || type == LiveTv.TYPE_OTHER

    /**
     * Only the TV can set [browsable], and an app's channels start without it. So it says what's
     * hidden only of the channels the TV receives.
     */
    val isHiddenByTv: Boolean get() = browsable == 0L && !isFromApp

    /** A row of films, which isn't a channel. [LiveTv.FILM_APPS] don't always say that theirs are. */
    val isRowOfFilms: Boolean
        get() = type == LiveTv.TYPE_PREVIEW ||
            packageName.orNull() in LiveTv.FILM_APPS ||
            inputPackage in LiveTv.FILM_APPS ||
            name.orNull()?.lowercase(Locale.ROOT)?.replace(LiveTv.WHITESPACE, " ") in LiveTv.FILM_CHANNEL_NAMES

    /** False for what the TV hides, rows of films that aren't channels, and channels with no name. */
    val isShown: Boolean get() = !isHiddenByTv && !isRowOfFilms && !name.isNullOrBlank()
}

/** Raw columns from Android TV's `TvContract.Programs` table for one EPG entry. */
data class ProgramRow(
    val channelId: Long,
    val title: String?,
    val startMillis: Long?,
    val endMillis: Long?,
    val poster: String? = null,
    val thumbnail: String? = null,
    val description: String? = null,
    val genres: List<String> = emptyList(),
) {
    val art: String? get() = thumbnail.orNull() ?: poster.orNull()
}

/** One live TV channel (from the TV's tuner or a TIF live-channel app) with what is currently airing. */
data class LiveChannel(
    val id: Long,
    val number: String? = null,
    val name: String,
    val packageName: String? = null,
    val nowPlaying: String? = null,
    val art: String? = null,
    /** UTC epoch millis when [nowPlaying] ends, used to refresh when a program rolls over. */
    val programEndsAtMillis: Long? = null,
    /** With a gap in the guide now, UTC epoch millis when the next program starts, if it's known. */
    val nextProgramStartsAtMillis: Long? = null,
    /** What [packageName] says opens the channel, if it does. */
    val link: String? = null,
) {
    /** One of a [ListedGuide]'s, which the TV knows nothing of. */
    val isFromListings: Boolean get() = id < 0

    val label: String get() = if (number.isNullOrBlank()) name else "$number $name"
}

/** Pure-Kotlin builder and local search matcher for live TV channels and currently-airing programs. */
object LiveTv {
    const val MAX_RESULTS = 12

    /** Matches `TvContract.Channels.TYPE_PREVIEW` (preview rows are not live TV channels). */
    const val TYPE_PREVIEW = "TYPE_PREVIEW"

    /** `TvContract.Channels.TYPE_OTHER`: a channel an app shares, rather than one the TV receives. */
    const val TYPE_OTHER = "TYPE_OTHER"

    /** Apps with nothing live, whatever they share: Google Play Movies & TV. */
    internal val FILM_APPS = setOf("com.google.android.videos")

    /**
     * Legacy non-live Play Movies channel names (such as the empty "1-1 Play Movies" channel)
     * that some TVs expose without `com.google.android.videos` in `COLUMN_PACKAGE_NAME`.
     */
    internal val FILM_CHANNEL_NAMES = setOf(
        "play movies",
        "play movies & tv",
        "play movies and tv",
        "google play movies",
        "google play movies & tv",
        "google play movies and tv",
    )

    internal val WHITESPACE = Regex("\\s+")

    /**
     * Combines [channels] with currently-airing [programs] at [nowMillis], dropping those
     * the TV hides, preview (`TYPE_PREVIEW`), and unnamed channels.
     */
    fun build(
        channels: List<ChannelRow>,
        programs: List<ProgramRow>,
        nowMillis: Long,
    ): List<LiveChannel> {
        val currentByChannel = HashMap<Long, ProgramRow>()
        val nextStartByChannel = HashMap<Long, Long>()
        for (program in programs) {
            val start = program.startMillis ?: continue
            val end = program.endMillis ?: continue
            if (program.title.isNullOrBlank()) continue
            if (start <= nowMillis && nowMillis < end) {
                currentByChannel.putIfAbsent(program.channelId, program)
            } else if (start > nowMillis) {
                nextStartByChannel.merge(program.channelId, start, ::minOf)
            }
        }
        val seenIds = HashSet<Long>()
        return channels.mapNotNull { row ->
            if (!row.isShown || !seenIds.add(row.id)) return@mapNotNull null
            val current = currentByChannel[row.id]
            val nowPlaying = current?.title.orNull()
            channel(row).copy(
                nowPlaying = nowPlaying,
                art = current?.art,
                programEndsAtMillis = if (nowPlaying != null) current?.endMillis else null,
                nextProgramStartsAtMillis = if (nowPlaying == null) nextStartByChannel[row.id] else null,
            )
        }
    }

    internal fun channel(row: ChannelRow) = LiveChannel(
        id = row.id,
        number = row.number.orNull(),
        name = row.name.orEmpty().trim(),
        packageName = row.packageName.orNull(),
        link = row.link.orNull(),
    )

    /**
     * Earliest UTC timestamp strictly after [nowMillis] when what's on changes: a program ends, or one
     * starts after a gap. Null if none is known.
     */
    fun nextBoundaryMillis(channels: List<LiveChannel>, nowMillis: Long): Long? =
        channels.mapNotNull { it.programEndsAtMillis ?: it.nextProgramStartsAtMillis }.filter { it > nowMillis }.minOrNull()

    /** Best [Search.match] across a live channel's name, number, and currently-airing program, or null if none does. */
    fun match(query: String, channel: LiveChannel): Match? = listOfNotNull(
        Search.match(query, channel.name),
        channel.number?.let { Search.match(query, it) },
        channel.nowPlaying?.let { Search.match(query, it) },
    ).minByOrNull { it.ordinal }

    /**
     * [found], where the channels already [shown] for the same search keep their place while they're still in
     * [channels], even once the program that matched has ended. What's new goes after them.
     */
    fun holdStill(shown: List<LiveChannel>, found: List<LiveChannel>, channels: List<LiveChannel>): List<LiveChannel> {
        val byId = channels.associateBy { it.id }
        val held = shown.mapNotNull { byId[it.id] }
        val heldIds = held.mapTo(HashSet()) { it.id }
        return (held + found.filter { it.id !in heldIds }).take(MAX_RESULTS)
    }

    /**
     * Matches [channels] against [query] by channel name, channel number, or currently-airing
     * program, ranked best-first and capped at [MAX_RESULTS].
     */
    fun find(query: String, channels: List<LiveChannel>): List<LiveChannel> {
        if (query.isBlank() || channels.isEmpty()) return emptyList()
        return channels.mapNotNull { channel ->
            val bestRank = listOfNotNull(
                Search.rank(query, channel.name),
                channel.number?.let { Search.rank(query, it) },
                channel.nowPlaying?.let { Search.rank(query, it) },
            ).minOrNull() ?: return@mapNotNull null
            channel to bestRank
        }
            .sortedBy { it.second }
            .take(MAX_RESULTS)
            .map { it.first }
    }
}

internal fun String?.orNull(): String? = this?.trim()?.ifEmpty { null }
