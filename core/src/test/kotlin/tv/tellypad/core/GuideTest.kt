package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTest {
    @Test
    fun `listings that are all over aren't known any more, and an empty one still is`() {
        fun channel(id: Long, vararg ends: Long) =
            GuideChannel(LiveChannel(id, name = "Channel $id"), ends.map { GuideProgram("Show", it - 10, it) })
        val on = channel(1, 90, 110)
        val none = channel(2)
        assertEquals(listOf(on, none, channel(3).copy(programs = null)), Guide.stillKnown(listOf(on, none, channel(3, 90, 100)), now = 100))
    }

    private val min = 60_000L
    private val start = 100 * Guide.HALF_HOUR
    private val end = start + Guide.LENGTH

    private fun row(id: Long, number: String?, name: String?, type: String? = "TYPE_DVB_T", app: String? = "tuner", browsable: Long? = 1) =
        ChannelRow(id, number, name, browsable, type, app)

    private fun program(title: String, from: Long, until: Long) = GuideProgram(title, start + from * min, start + until * min)

    @Test
    fun `the guide starts at the half hour`() {
        assertEquals(start, Guide.startAt(start))
        assertEquals(start, Guide.startAt(start + 29 * min))
        assertEquals(start + Guide.HALF_HOUR, Guide.startAt(start + 30 * min))
    }

    @Test
    fun `the TV's own channels come first, each source in the order of its numbers`() {
        val rows = listOf(
            row(1, null, "Movies", "TYPE_OTHER", "pluto"),
            row(2, "103", "ITV1"),
            row(3, "5-2", "Five Two"),
            row(4, "5.1", "Five One"),
            row(5, "20", "News", "TYPE_OTHER", "pluto"),
            row(6, "1", "Hidden", browsable = 0),
            row(7, "2", " "),
            row(8, "3", "A row of films", LiveTv.TYPE_PREVIEW),
            row(2, "103", "ITV1"),
        )
        assertEquals(listOf(4L, 3L, 2L, 5L, 1L), Guide.order(rows).map { it.id })
    }

    @Test
    fun `programs that can't be placed are left out, and the rest put in order`() {
        val channel = Guide.channel(
            row(1, "101", " BBC One ").copy(link = "intent:#Intent;end"),
            listOf(
                ProgramRow(1, "Later", 20, 30),
                ProgramRow(1, " On now ", 10, 20, poster = "poster", description = " About it "),
                ProgramRow(1, " ", 30, 40),
                ProgramRow(1, "No start", null, 40),
                ProgramRow(1, "No end", 30, null),
                ProgramRow(1, "Backwards", 40, 30),
            ),
        )
        assertEquals(LiveChannel(1, "101", "BBC One", "tuner", link = "intent:#Intent;end"), channel.channel)
        assertEquals(listOf(GuideProgram("On now", 10, 20, "About it", "poster"), GuideProgram("Later", 20, 30)), channel.programs)
        assertNull(Guide.channel(row(1, null, "One"), null).programs)
    }

    @Test
    fun `the user's channels go to the top in their order, and hidden ones go`() {
        val channels = (1L..4L).map { Guide.channel(row(it, "$it", "Channel $it"), null) }
        fun key(id: Int) = channels[id - 1].key
        val arranged = Guide.arrange(channels, listOf(key(4), "gone", key(3)), setOf(key(1)))
        assertEquals(listOf(4L, 3L, 2L), arranged.map { it.channel.id })
        // A scan for channels gives them new IDs.
        assertEquals(key(1), Guide.channel(row(99, "1", "Channel 1"), null).key)
    }

    @Test
    fun `cells fill the guide without overlapping`() {
        val cells = Guide.cells(
            listOf(program("Early", -20, 10), program("Overlaps", 5, 30), program("After a moment", 32, 60), program("After a gap", 90, 120)),
            start,
            end,
        )
        assertEquals(listOf("Early", "Overlaps", "After a moment", null, "After a gap", null), cells.map { it.program?.title })
        assertEquals(listOf(0L, 10L, 32L, 60L, 90L, 120L), cells.map { (it.startMillis - start) / min })
        assertEquals(end, cells.last().endMillis)
    }

    @Test
    fun `a channel with nothing listed still has something to select`() {
        assertEquals(listOf(GuideCell(start, end, null)), Guide.cells(emptyList(), start, end))
        assertEquals(listOf(GuideCell(start, end, null)), Guide.cells(null, start, end))
        assertEquals(listOf(GuideCell(start, end, null)), Guide.cells(listOf(program("Over", -60, -30)), start, end))
    }

    @Test
    fun `the cell at a time, or the next after it in a short gap`() {
        val cells = Guide.cells(listOf(program("One", 0, 28), program("Two", 30, 60)), start, end)
        assertEquals(0, Guide.indexAt(cells, start))
        assertEquals(1, Guide.indexAt(cells, start + 29 * min))
        assertEquals(1, Guide.indexAt(cells, start + 30 * min))
        assertEquals(0, Guide.indexAt(cells, start - min))
        assertEquals(cells.lastIndex, Guide.indexAt(cells, end))
    }

    @Test
    fun `what's on is selected at now, and anything else at its start`() {
        val cell = GuideCell(start, start + 30 * min, null)
        assertEquals(start + 5 * min, Guide.timeIn(cell, start + 5 * min))
        assertEquals(start, Guide.timeIn(cell, start + 30 * min))
    }

    @Test
    fun `the guide scrolls no further than it must`() {
        val top = GuideWindow(0, start)
        assertEquals(top, Guide.show(top, 6, start + 59 * min, start))
        assertEquals(GuideWindow(1, start), Guide.show(top, 7, start, start))
        assertEquals(GuideWindow(3, start), Guide.show(GuideWindow(5, start), 3, start, start))
        val later = Guide.show(top, 0, start + 75 * min, start)
        assertEquals(GuideWindow(0, start + 30 * min), later)
        assertEquals(top, Guide.show(later, 0, start + 10 * min, start))
        // What's on may have begun before the guide does.
        assertEquals(top, Guide.show(top, 0, start - 10 * min, start))
    }

    @Test
    fun `time left is rounded up`() {
        val program = program("One", 0, 30)
        assertEquals(30, program.minutesLeft(start))
        assertEquals(1, program.minutesLeft(start + 30 * min - 1))
        assertTrue(program.isOn(start))
        assertFalse(program.isOn(start + 30 * min))
    }
}
