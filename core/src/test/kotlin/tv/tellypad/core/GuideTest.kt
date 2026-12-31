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
    fun `Play Movies' rows aren't channels, whatever it calls them`() {
        val rows = listOf(
            row(1, null, "Play Movies", "TYPE_OTHER", "com.google.android.videos"),
            row(2, null, "Play Movies", type = null, app = "com.google.android.videos"),
            row(3, "1", "Films", "TYPE_OTHER", "pluto"),
            row(4, "1-1", "Play Movies", "TYPE_ATSC_T", "com.tv.tuner"),
            row(5, "1-1", "Play Movies & TV", "TYPE_OTHER", null),
            row(6, "1-1", "Google Play Movies", "TYPE_OTHER", "com.google.android.tv"),
            row(7, "1-1", "CBS", "TYPE_ATSC_T", "com.tv.tuner"),
            row(8, "1-1", "Google Play Films", "TYPE_OTHER", "com.google.android.tv")
                .copy(inputId = "com.google.android.videos/.tv.usecase.tvinput.playback.TvInputService"),
        )
        assertEquals(listOf(7L, 3L), Guide.order(rows).map { it.id })
        assertEquals(listOf(3L, 7L), LiveTv.build(rows, emptyList(), start).map { it.id })
    }

    @Test
    fun `an app that isn't here is stood for by its service's other one`() {
        val apps = Services.installedFor(setOf("uk.co.freeview.uktv", "pluto"))
        assertEquals("uk.co.freeview.uktv", apps["uk.co.uktv.dave"])
        assertEquals("pluto", apps["pluto"])
        assertNull(apps["bbc.iplayer.android"])
    }

    @Test
    fun `an app's channels are shown though it can't say they're to be browsed`() {
        val rows = listOf(
            row(1, "1", "Films", "TYPE_OTHER", "pluto", browsable = 0),
            row(2, "2", "Skipped in the scan", browsable = 0),
            row(3, "3", "A row of films", LiveTv.TYPE_PREVIEW, "pluto", browsable = 0),
        )
        assertEquals(listOf(1L), Guide.order(rows).map { it.id })
        assertEquals(listOf(1L), LiveTv.build(rows, emptyList(), start).map { it.id })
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

    private fun channels(vararg names: String) =
        names.map { Guide.channel(row(it.hashCode().toLong(), it, it), null) }

    private fun arranged(channels: List<GuideChannel>, choices: ChannelChoices) =
        Guide.arrange(channels, choices).joinToString("") { it.channel.name }

    private fun ChannelChoices.move(channels: List<GuideChannel>, name: String, beside: String, after: Boolean): ChannelChoices {
        fun key(of: String) = channels.first { it.channel.name == of }.key
        return Guide.move(this, channels, key(name), key(beside), after)
    }

    @Test
    fun `favorites go first in their order, and hidden ones go`() {
        val channels = channels("a", "b", "c", "d")
        val (a, _, c, d) = channels.map { it.key }
        assertEquals("dcb", arranged(channels, ChannelChoices(favorites = listOf(d, "gone", c), hidden = setOf(a))))
        // A scan for channels gives them new IDs.
        assertEquals(a, Guide.channel(row(99, "a", "a"), null).key)
    }

    @Test
    fun `a channel moves to before or after another`() {
        val channels = channels("a", "b", "c", "d")
        assertEquals("bcad", arranged(channels, ChannelChoices().move(channels, "a", "c", after = true)))
        assertEquals("adbc", arranged(channels, ChannelChoices().move(channels, "d", "b", after = false)))
        val twice = ChannelChoices().move(channels, "d", "a", after = false).move(channels, "b", "c", after = true)
        assertEquals("dacb", arranged(channels, twice))
        // One that's gone is nowhere to put it.
        assertEquals("abcd", arranged(channels, Guide.move(ChannelChoices(), channels, channels[0].key, "gone", true)))
    }

    @Test
    fun `a favorite moves among the favorites, and goes back to its own place`() {
        val channels = channels("a", "b", "c", "d")
        val (_, b, c, _) = channels.map { it.key }
        val choices = ChannelChoices(favorites = listOf(b, c)).move(channels, "c", "b", after = false)
        assertEquals("cbad", arranged(channels, choices))
        assertEquals("bacd", arranged(channels, choices.copy(favorites = listOf(b))))
    }

    @Test
    fun `new channels go where the TV has them, and those that come back are where they were`() {
        val before = channels("b", "c", "d")
        val choices = ChannelChoices().move(before, "d", "b", after = false)
        assertEquals("dbc", arranged(before, choices))
        assertEquals("adbxc", arranged(channels("a", "b", "x", "c", "d"), choices))
        assertEquals("db", arranged(channels("b", "d"), choices))
        // Moving another while one is gone doesn't lose its place.
        val without = channels("b", "d")
        assertEquals("bdc", arranged(before, choices.move(without, "b", "d", after = false)))
    }

    @Test
    fun `a moved channel shows in its new place, and the rest close up`() {
        val channels = channels("a", "b", "c", "d")
        for (from in 0..3) for (to in 0..3) {
            val expected = channels.toMutableList().apply { add(to, removeAt(from)) }
            val moving = OrderedChannels(channels).moving(from, to)
            assertEquals(expected, moving.toList())
            assertEquals((0..3).toList(), expected.map { moving.rowOf(it.channel.id) })
            assertNull(moving.getOrNull(4))
            assertNull(moving.rowOf(-1))
        }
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
        // Shorter viewports (e.g. phones) scroll once focus passes the last whole visible row.
        assertEquals(top, Guide.show(top, 4, start, start, visibleRows = 5))
        assertEquals(GuideWindow(1, start), Guide.show(top, 5, start, start, visibleRows = 5))
    }

    @Test
    fun `time left is rounded up`() {
        val program = program("One", 0, 30)
        assertEquals(30, program.minutesLeft(start))
        assertEquals(1, program.minutesLeft(start + 30 * min - 1))
        assertTrue(program.isOn(start))
        assertFalse(program.isOn(start + 30 * min))
    }

    private val hour = 60 * 60_000L

    private fun showing(id: Long, name: String, vararg programs: GuideProgram) = GuideChannel(LiveChannel(id, null, name, "tuner"), programs.toList())

    private fun film(from: Long, until: Long) = GuideProgram("Film", from * hour, until * hour, kind = ProgramKind.FILM)

    @Test
    fun `films are in the order they start, those already on in the user's order`() {
        val channels = listOf(
            showing(1, "Later", film(3, 5)),
            showing(2, "None", GuideProgram("News", 0, 9 * hour)),
            showing(3, "Over", film(0, 1)),
            showing(4, "On", film(1, 3)),
            showing(5, "On longer", film(0, 4)),
            showing(6, "Tomorrow", film(20, 22)),
            GuideChannel(LiveChannel(7, null, "Unread", "tuner"), null),
        )
        val nobody = ChannelArrangement()
        assertEquals(listOf("On", "On longer", "Later"), Guide.filter(channels, nobody, GuideFilter.FILMS, 2 * hour).map { it.channel.name })
        assertEquals(emptyList<GuideChannel>(), Guide.filter(channels, nobody, GuideFilter.SPORT, 2 * hour))
        assertEquals(channels, Guide.filter(channels, nobody, GuideFilter.ALL, 2 * hour))
        val favorite = ChannelArrangement(ChannelChoices(favorites = listOf(channels[1].key)))
        assertEquals(listOf("None"), Guide.filter(channels, favorite, GuideFilter.FAVORITES, 2 * hour).map { it.channel.name })
    }

    @Test
    fun `coming to a channel selects the next film, or the last one`() {
        val cells = Guide.cells(listOf(GuideProgram("News", 0, 2 * hour), film(2, 4), film(5, 7)), 0, 12 * hour)
        fun landing(at: Long, now: Long = 0) = Guide.landing(cells, ProgramKind.FILM, at, now)
        assertEquals(2 * hour, landing(hour))
        assertEquals(3 * hour, landing(3 * hour))
        assertEquals(5 * hour, landing(9 * hour))
        assertEquals("what's on is selected at now", 3 * hour, landing(hour, now = 3 * hour))
        assertEquals("nothing moves without a filter", hour, Guide.landing(cells, null, hour, 0))
    }

    @Test
    fun `a show is looked up without what the listings add`() {
        assertEquals("The Smurfs", GuideProgram("New: The Smurfs", 0, 1).showName)
        assertEquals("Severance", GuideProgram("Severance: Cold Harbor", 0, 1, show = "Severance").showName)
    }
}
