package tv.tellypad.core

import kotlinx.serialization.Serializable

/** A program in the guide. */
@Serializable
data class GuideProgram(
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val description: String? = null,
    val art: String? = null,
    val kind: ProgramKind? = null,
    /** The show it's an episode of, where [title] has the episode's name too. */
    val show: String? = null,
) {
    /** What to look its show up by. Listings can put "New: " before the title. */
    val showName: String get() = show ?: title.removePrefix("New: ")

    fun isOn(at: Long): Boolean = at in startMillis until endMillis

    /** Rounded up, so the last minute isn't "0 min left". */
    fun minutesLeft(at: Long): Int = ((endMillis - at + MINUTE - 1) / MINUTE).toInt()

    private companion object {
        const val MINUTE = 60_000L
    }
}

/** A row of the guide. [programs] is null until they've been read, and empty when the TV has none. */
data class GuideChannel(val channel: LiveChannel, val programs: List<GuideProgram>?) {
    /**
     * What the user's choices about a channel are saved by. Not its ID, which changes when the TV
     * scans for channels again.
     */
    val key: String get() = listOf(channel.packageName, channel.number, channel.name).joinToString("/") { it.orEmpty() }
}

/** What the user chose about channels, each by its [GuideChannel.key]. */
data class ChannelChoices(
    /** First in the guide, in this order. */
    val favorites: List<String> = emptyList(),
    /** The order of all channels, or empty until one is moved. */
    val order: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
)

/**
 * [choices] made ready for the screen to ask about. There's a new one each time they change, so
 * it's enough to check that it's the same one: comparing choices takes longer the more there are.
 */
class ChannelArrangement(val choices: ChannelChoices = ChannelChoices()) {
    private val favorites = choices.favorites.toHashSet()

    fun isFavorite(channel: GuideChannel) = channel.key in favorites
}

/**
 * The channels in the order to show. Building it takes longer the more there are, but nothing asked
 * of it does. It isn't a List, as comparing two of those would.
 */
class OrderedChannels private constructor(
    private val channels: List<GuideChannel>,
    /** Where each is in [channels], by its ID. */
    private val rows: Map<Long, Int>,
    private val from: Int,
    private val to: Int,
) {
    constructor(channels: List<GuideChannel>) : this(channels, channels.withIndex().associate { it.value.channel.id to it.index }, 0, 0)

    val size get() = channels.size
    val lastIndex get() = channels.lastIndex

    /** These with the one at [from] at [to] instead. */
    fun moving(from: Int, to: Int) = OrderedChannels(channels, rows, from, to)

    operator fun get(row: Int): GuideChannel = channels[
        when (row) {
            to -> from
            in from until to -> row + 1
            in to + 1..from -> row - 1
            else -> row
        },
    ]

    fun getOrNull(row: Int): GuideChannel? = if (row in 0..lastIndex) get(row) else null

    fun rowOf(id: Long): Int? = when (val row = rows[id]) {
        null -> null
        from -> to
        in from + 1..to -> row - 1
        in to until from -> row + 1
        else -> row
    }

    fun toList(): List<GuideChannel> = (0..lastIndex).map(::get)
}

/** A box in the guide: a program, or a stretch with none listed. */
data class GuideCell(val startMillis: Long, val endMillis: Long, val program: GuideProgram?)

/** Where the guide is scrolled to: the first row and the earliest time drawn. */
data class GuideWindow(val firstRow: Int, val startMillis: Long)

/** The channels down, the time across. */
object Guide {
    const val HALF_HOUR = 30 * 60_000L

    /** How far ahead the guide goes. */
    const val LENGTH = 24 * HALF_HOUR

    /** How many rows fit whole. */
    const val ROWS = 7

    /** A gap shorter than this is left blank, since it's only the listings not quite meeting. */
    private const val SHORT_GAP = 5 * 60_000L

    /** What the guide starts at: the half hour that [now] is in. */
    fun startAt(now: Long): Long = Math.floorDiv(now, HALF_HOUR) * HALF_HOUR

    /** The TV's own channels first, then each app's, in the order of their numbers. */
    fun order(rows: List<ChannelRow>): List<ChannelRow> {
        val shown = rows.filter { it.isShown }.distinctBy { it.id }
        val sources = shown.map { it.packageName }.distinct().withIndex().associate { it.value to it.index }
        return shown.sortedWith(
            compareBy<ChannelRow> { it.isFromApp }
                .thenBy { sources[it.packageName] }
                .thenBy { numberParts(it.number).getOrElse(0) { Int.MAX_VALUE } }
                .thenBy { numberParts(it.number).getOrElse(1) { 0 } },
        )
    }

    /** "5.1" and "5-1" are both 5 then 1. */
    private fun numberParts(number: String?): List<Int> = number.orEmpty().split('.', '-').mapNotNull { it.trim().toIntOrNull() }

    /** [row] and its [programs], or null for [programs] that haven't been read yet. */
    fun channel(row: ChannelRow, programs: List<ProgramRow>?): GuideChannel =
        GuideChannel(LiveTv.channel(row), programs?.mapNotNull(::program)?.sortedBy { it.startMillis })

    private fun program(row: ProgramRow): GuideProgram? {
        val title = row.title.orNull() ?: return null
        val start = row.startMillis ?: return null
        val end = row.endMillis?.takeIf { it > start } ?: return null
        return GuideProgram(title, start, end, row.description.orNull(), row.art, ProgramKind.of(row.genres))
    }

    /** [channels] in the user's order: favorites, then the rest, without those hidden. */
    fun arrange(channels: List<GuideChannel>, choices: ChannelChoices): List<GuideChannel> {
        val favorites = choices.favorites.places()
        val rest = withNew(choices.order, channels).places()
        return channels.filter { it.key !in choices.hidden }
            .sortedWith(compareBy({ favorites[it.key] ?: Int.MAX_VALUE }, { rest[it.key] }))
    }

    /**
     * The [channels] to show for [filter] when the guide comes up at [now]. Films and sport are in the
     * order they start, what's already on first, and otherwise the order stays as it is.
     */
    fun filter(channels: List<GuideChannel>, arrangement: ChannelArrangement, filter: GuideFilter, now: Long): List<GuideChannel> {
        if (filter == GuideFilter.FAVORITES) return channels.filter(arrangement::isFavorite)
        val kind = filter.kind ?: return channels
        val end = startAt(now) + LENGTH
        return channels
            .mapNotNull { channel ->
                channel.programs?.firstOrNull { it.kind == kind && it.endMillis > now && it.startMillis < end }?.let { channel to maxOf(it.startMillis, now) }
            }
            .sortedBy { it.second }
            .map { it.first }
    }

    /**
     * The time to select in [cells] on coming to their channel at [at]: that, or when showing only [kind], the
     * next of those, or the last if there are no more.
     */
    fun landing(cells: List<GuideCell>, kind: ProgramKind?, at: Long, now: Long): Long {
        if (kind == null) return at
        val wanted = cells.filter { it.program?.kind == kind && it.endMillis > now }
        val cell = wanted.firstOrNull { it.endMillis > at } ?: wanted.lastOrNull() ?: return at
        return if (at in cell.startMillis until cell.endMillis) at else timeIn(cell, now)
    }

    private fun List<String>.places() = withIndex().associate { it.value to it.index }

    /**
     * [choices] with the channel [key] put just before [beside], or [after] it. It moves among the
     * favorites if it's one of them, and among the rest otherwise.
     */
    fun move(choices: ChannelChoices, channels: List<GuideChannel>, key: String, beside: String, after: Boolean): ChannelChoices =
        if (key in choices.favorites) {
            choices.copy(favorites = move(choices.favorites, key, beside, after))
        } else {
            choices.copy(order = move(withNew(choices.order, channels), key, beside, after))
        }

    private fun move(keys: List<String>, key: String, beside: String, after: Boolean): List<String> {
        val others = keys - key
        val place = others.indexOf(beside)
        if (place < 0) return keys
        return others.toMutableList().apply { add(if (after) place + 1 else place, key) }
    }

    /**
     * [order] with the channels it doesn't have, each after the one it follows in [channels]. Those
     * that are gone keep their place, for when they're back.
     */
    private fun withNew(order: List<String>, channels: List<GuideChannel>): List<String> {
        val known = order.toHashSet()
        val following = HashMap<String?, MutableList<String>>()
        var last: String? = null
        for (key in channels.map { it.key }.distinct()) {
            if (key in known) last = key else following.getOrPut(last) { mutableListOf() } += key
        }
        return following[null].orEmpty() + order.flatMap { listOf(it) + following[it].orEmpty() }
    }

    /**
     * [channels] as read earlier, for showing at [now]. Where everything listed is over, what's on
     * isn't known until it's read again, which isn't the same as nothing being listed.
     */
    fun stillKnown(channels: List<GuideChannel>, now: Long): List<GuideChannel> = channels.map { channel ->
        val programs = channel.programs
        if (programs.isNullOrEmpty() || programs.any { it.endMillis > now }) channel else channel.copy(programs = null)
    }

    /**
     * [programs] as boxes that fill [start] to [end], never overlapping. Where nothing's listed there's
     * a box saying so, so every channel always has something to select.
     */
    fun cells(programs: List<GuideProgram>?, start: Long, end: Long): List<GuideCell> = buildList {
        var filled = start
        for (program in programs.orEmpty()) {
            val from = maxOf(program.startMillis, filled)
            val until = minOf(program.endMillis, end)
            if (from >= until) continue
            if (from - filled >= SHORT_GAP) add(GuideCell(filled, from, null))
            add(GuideCell(from, until, program))
            filled = until
        }
        if (end - filled >= SHORT_GAP || isEmpty()) add(GuideCell(filled, end, null))
    }

    /** The place in [cells] of the one at [at], or the next after it. */
    fun indexAt(cells: List<GuideCell>, at: Long): Int = cells.indexOfFirst { it.endMillis > at }.let { if (it < 0) cells.lastIndex else it }

    /** The time to select [cell] at: now if it's on, so that up and down stay on what's on now. */
    fun timeIn(cell: GuideCell, now: Long): Long = if (now in cell.startMillis until cell.endMillis) now else cell.startMillis

    /** [window] moved no further than it must be to show [row] and [at], and never before [start]. */
    fun show(window: GuideWindow, row: Int, at: Long, start: Long, visibleRows: Int = ROWS): GuideWindow {
        val rows = visibleRows.coerceAtLeast(1)
        return GuideWindow(
            firstRow = window.firstRow.coerceIn((row - rows + 1).coerceAtLeast(0), row.coerceAtLeast(0)),
            startMillis = when {
                at < window.startMillis -> startAt(at)
                // Going later keeps what came before in sight.
                at >= window.startMillis + 2 * HALF_HOUR -> startAt(at) - HALF_HOUR
                else -> window.startMillis
            }.coerceAtLeast(start),
        )
    }
}
