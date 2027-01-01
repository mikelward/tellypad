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
    val kind: ProgramKind? = null,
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
    /** What [nowPlaying] is, when the guide's categories say so. */
    val programKind: ProgramKind? = null,
) {
    /** One of a [ListedGuide]'s, which the TV knows nothing of. */
    val isFromListings: Boolean get() = id < 0

    val label: String get() = if (number.isNullOrBlank()) name else "$number $name"

    /** What the user's [ChannelChoices] identify this channel by. */
    val choiceKey: String get() = listOf(packageName, number, name).joinToString("/") { it.orEmpty() }
}

/** Pure-Kotlin builder and local search matcher for live TV channels and currently-airing programs. */
object LiveTv {
    const val MAX_RESULTS = 12
    const val MAX_HOME_LIVE = 12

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
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

    private val FOCUS_WORDS = setOf(
        "news",
        "newshour",
        "newsline",
        "newsroom",
        "newsday",
        "newsnight",
        "7news",
        "9news",
        "10news",
        "1news",
        "weather",
        "forecast",
        "accuweather",
        "weathernation",
        "stormwatch",
        "breakfast",
        "sunrise",
        "nachrichten",
        "wetter",
        "tagesschau",
        "tagesthemen",
        "nachtmagazin",
        "heute",
        "zib",
        "morgenmagazin",
        "frühstücksfernsehen",
        "aktuell",
        "meteo",
        "météo",
        "headlines",
        "bulletin",
    )

    private val FOCUS_PHRASES = listOf(
        "good morning",
        "morning show",
        "morning live",
        "morning joe",
        "morning news",
        "morning edition",
        "cbs mornings",
        "cbs this morning",
        "weekend today",
        "early today",
        "today show",
        "today extra",
        "today with",
        "guten morgen",
        "zeit im bild",
        "storm watch",
        "world report",
        "current affairs",
    )

    private val NEWS_CHANNEL_WORDS = setOf(
        "cnn",
        "msnbc",
        "cnbc",
        "bloomberg",
        "aljazeera",
        "france24",
        "euronews",
        "worldwatch",
        "tagesschau24",
        "ntv",
        "welt",
        "phoenix",
        "cspan",
        "newsmax",
        "newsnation",
        "cheddar",
    )

    private val NEWS_CHANNEL_PHRASES = listOf(
        "al jazeera",
        "france 24",
        "nhk world",
        "dw news",
        "n tv",
        "c span",
    )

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
                programKind = current?.let { it.kind ?: ProgramKind.of(it.genres) },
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

    /** [channels] without those added to the guide whose apps aren't among the [installed], as they'd only open Google Play. */
    fun onThisTv(channels: List<LiveChannel>, installed: Set<String>): List<LiveChannel> = channels.filter { channel ->
        val app = channel.packageName
        !channel.isFromListings || app == null || appsFor(app).any { it in installed }
    }

    /** Every app that can stand in for [packageName], which is one of them. */
    fun appsFor(packageName: String): List<String> =
        Services.forPackage(packageName)?.packages ?: LocalTunerKind.forPackage(packageName)?.packages ?: listOf(packageName)

    /**
     * Live TV channels to mix into Home's Sports and Live row, focused on news, weather, and
     * breakfast. Honors hidden channels and puts favorites first, then channels with a matching
     * current program ahead of dedicated news/weather channels with no current title.
     */
    fun homeChannels(
        channels: List<LiveChannel>,
        choices: ChannelChoices = ChannelChoices(),
        excludeChannelIds: Set<Long> = emptySet(),
        max: Int = MAX_HOME_LIVE,
        nowMillis: Long? = null,
    ): List<LiveChannel> {
        if (channels.isEmpty() || max <= 0) return emptyList()
        val favorites = choices.favorites.withIndex().associate { it.value to it.index }
        val seenIds = HashSet<Long>()
        return channels.withIndex().mapNotNull { (index, raw) ->
            if (raw.id in excludeChannelIds || raw.choiceKey in choices.hidden || !seenIds.add(raw.id)) {
                return@mapNotNull null
            }
            val channel = if (nowMillis != null && raw.programEndsAtMillis != null && raw.programEndsAtMillis <= nowMillis) {
                raw.copy(nowPlaying = null, art = null, programEndsAtMillis = null, programKind = null)
            } else {
                raw
            }
            if (channel.programKind == ProgramKind.FILM) return@mapNotNull null
            val programMatch = channel.programKind == ProgramKind.NEWS || matchesProgram(channel.nowPlaying)
            val channelMatch = matchesChannel(channel.name)
            if (!programMatch && !channelMatch) return@mapNotNull null
            Triple(channel, index, programMatch)
        }
            .sortedWith(
                compareBy<Triple<LiveChannel, Int, Boolean>> { favorites[it.first.choiceKey] ?: Int.MAX_VALUE }
                    .thenBy { it.first.nowPlaying.isNullOrBlank() }
                    .thenBy { !it.third }
                    .thenBy { it.second },
            )
            .take(max)
            .map { it.first }
    }

    /** Whether [channel] is currently airing or dedicated to news, weather, or breakfast. */
    fun isHomeFocused(channel: LiveChannel): Boolean {
        if (channel.programKind == ProgramKind.FILM) return false
        return channel.programKind == ProgramKind.NEWS || matchesProgram(channel.nowPlaying) || matchesChannel(channel.name)
    }

    private fun matchesProgram(title: String?): Boolean {
        val raw = title.orNull() ?: return false
        val normalized = normalizeText(raw)
        if (normalized == "today") return true
        val words = normalized.split(' ')
        return words.any { it in FOCUS_WORDS } || FOCUS_PHRASES.any { containsPhrase(normalized, it) }
    }

    private fun matchesChannel(name: String?): Boolean {
        val raw = name.orNull() ?: return false
        val normalized = normalizeText(raw)
        val words = normalized.split(' ')
        return words.any { it in FOCUS_WORDS || it in NEWS_CHANNEL_WORDS } ||
            FOCUS_PHRASES.any { containsPhrase(normalized, it) } ||
            NEWS_CHANNEL_PHRASES.any { containsPhrase(normalized, it) }
    }

    private fun normalizeText(text: String): String =
        text.lowercase(Locale.ROOT).replace(NOT_WORD, " ").trim()

    private fun containsPhrase(normalized: String, phrase: String): Boolean {
        val index = normalized.indexOf(phrase)
        if (index < 0) return false
        val beforeOk = index == 0 || normalized[index - 1] == ' '
        val afterIndex = index + phrase.length
        val afterOk = afterIndex == normalized.length || normalized[afterIndex] == ' '
        return beforeOk && afterOk
    }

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
