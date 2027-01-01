package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Test

class OpeningRowsTest {
    @Test
    fun `a row with only one card too many shows it, rather than have a page for it`() {
        assertEquals((1..7).toList() to emptyList<Int>(), OpeningRows.split((1..7).toList()))
        assertEquals((1..6).toList() to listOf(7, 8), OpeningRows.split((1..8).toList()))
        assertEquals((1..5).toList() to emptyList<Int>(), OpeningRows.split((1..5).toList(), atOnce = 5, allowOneExtra = false))
        assertEquals((1..5).toList() to listOf(6), OpeningRows.split((1..6).toList(), atOnce = 5, allowOneExtra = false))
    }

    @Test
    fun `a row that opens has more of what's saved, with a way to the rest`() {
        val saved = (1..31).map { LaterItem("title:movie/$it", "Movie $it", tmdbId = "movie/$it") }
        fun row(count: Int) = UpNext.rows(later = saved.take(count), maxLater = OpeningRows.MAX_LATER).getValue(HomeSection.MOVIES)
        assertEquals(saved.take(30).map(UpNext::Later), row(30).filter { it !is UpNext.Pick })
        assertEquals(UpNext.SeeAll(HomeSection.MOVIES), row(31).last())
    }
}
