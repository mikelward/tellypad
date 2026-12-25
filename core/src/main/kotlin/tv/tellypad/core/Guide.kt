package tv.tellypad.core

/** A program in the guide. */
data class GuideProgram(
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val description: String? = null,
    val art: String? = null,
) {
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
            compareBy<ChannelRow> { it.type == null || it.type == TYPE_OTHER }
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
        return GuideProgram(title, start, end, row.description.orNull(), row.art)
    }

    /** [channels] with those in [top] first, in that order, and without those [hidden]. */
    fun arrange(channels: List<GuideChannel>, top: List<String>, hidden: Set<String>): List<GuideChannel> {
        val places = top.withIndex().associate { it.value to it.index }
        return channels.filter { it.key !in hidden }.sortedBy { places[it.key] ?: Int.MAX_VALUE }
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
    fun show(window: GuideWindow, row: Int, at: Long, start: Long): GuideWindow = GuideWindow(
        firstRow = window.firstRow.coerceIn((row - ROWS + 1).coerceAtLeast(0), row.coerceAtLeast(0)),
        startMillis = when {
            at < window.startMillis -> startAt(at)
            // Going later keeps what came before in sight.
            at >= window.startMillis + 2 * HALF_HOUR -> startAt(at) - HALF_HOUR
            else -> window.startMillis
        }.coerceAtLeast(start),
    )

    /** `TvContract.Channels.TYPE_OTHER`: a channel an app shares, rather than one the TV receives. */
    private const val TYPE_OTHER = "TYPE_OTHER"
}
