package tv.tellypad.core

import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseDatesTest {
    private val today = LocalDate.of(2026, 12, 25)

    @Test
    fun `parses ISO dates and YouTube timestamps while ignoring year-only and invalid dates`() {
        assertEquals("2026-11-14", ReleaseDates.normalizeIsoDate("2026-11-14"))
        assertEquals("2026-11-14", ReleaseDates.normalizeIsoDate("2026-11-14T18:30:00Z"))
        assertNull(ReleaseDates.normalizeIsoDate("2026"))
        assertNull(ReleaseDates.normalizeIsoDate("2026-02-30"))
        assertNull(ReleaseDates.normalizeIsoDate(""))
        assertNull(ReleaseDates.normalizeIsoDate(null))
    }

    @Test
    fun `formats items in the past 6 months as day and month and older or future items as year`() {
        val uk = { d: LocalDate -> ReleaseDates.formatRecent(d, Locale.UK) }
        val us = { d: LocalDate -> ReleaseDates.formatRecent(d, Locale.US) }

        assertEquals("25 Dec", ReleaseDates.format("2026-12-25", today = today, recentFormatter = uk))
        assertEquals("14 Nov", ReleaseDates.format("2026-11-14", today = today, recentFormatter = uk))
        assertEquals("Nov 14", ReleaseDates.format("2026-11-14T18:30:00Z", today = today, recentFormatter = us))
        // Exactly 6 months ago is still recent; 6 months + 1 day falls back to year.
        assertEquals("25 Jun", ReleaseDates.format("2026-06-25", today = today, recentFormatter = uk))
        assertEquals("2026", ReleaseDates.format("2026-06-24", today = today, recentFormatter = uk))
        // Future releases show year.
        assertEquals("2027", ReleaseDates.format("2027-01-10", today = today, recentFormatter = uk))
        // Year-only fallback when no full date is available.
        assertEquals("2000", ReleaseDates.format(null, yearFallback = "2000", today = today, recentFormatter = uk))
    }

    @Test
    fun `uses lastAirDate for ongoing TV series and premiere year for ended series`() {
        val uk = { d: LocalDate -> ReleaseDates.formatRecent(d, Locale.UK) }

        // Ongoing series that premiered in 2016 and aired an episode last month.
        assertEquals(
            "18 Nov",
            ReleaseDates.formatTitle(
                releaseDate = "2016-07-15",
                lastAirDate = "2026-11-18",
                year = "2016",
                today = today,
                recentFormatter = uk,
            ),
        )
        // Ended series whose last episode was over 6 months ago shows its premiere year, not its end year.
        assertEquals(
            "2008",
            ReleaseDates.formatTitle(
                releaseDate = "2008-01-20",
                lastAirDate = "2013-09-29",
                year = "2008",
                today = today,
                recentFormatter = uk,
            ),
        )
    }

    @Test
    fun `Tmdb, YouTubeVideos, and SharedCatalog preserve full ISO dates`() {
        val titles = Tmdb.search(
            """
            {
              "results": [
                {"media_type": "movie", "id": 10, "title": "Recent Film", "release_date": "2026-11-14"},
                {"media_type": "tv", "id": 20, "name": "Ongoing Show", "first_air_date": "2016-07-15"}
              ]
            }
            """.trimIndent(),
        )
        assertEquals("2026-11-14", titles[0].releaseDate)
        assertEquals("2026", titles[0].year)
        assertEquals("2016-07-15", titles[1].releaseDate)
        assertEquals("2016", titles[1].year)

        val details = Tmdb.details("""{"last_air_date": "2026-12-01"}""")
        assertEquals("2026-12-01", details.lastAirDate)

        val videos = YouTubeVideos.parse(
            """
            {
              "items": [
                {
                  "id": {"videoId": "abc12345678"},
                  "snippet": {
                    "title": "Match Highlights",
                    "channelTitle": "Sports Channel",
                    "publishedAt": "2026-12-20T21:00:00Z"
                  }
                }
              ]
            }
            """.trimIndent(),
        )
        assertEquals("2026-12-20", videos.single().publishedAt)

        val program = SharedCatalog.read(
            PreviewRow(
                packageName = "com.netflix.ninja",
                title = "Holiday Special",
                browsable = 1L,
                poster = null,
                thumbnail = null,
                link = "https://netflix.com/watch/1",
                releaseDate = "2026-12-10",
                type = SharedCatalog.TYPE_MOVIE,
            ),
        )!!
        assertEquals("2026-12-10", program.releaseDate)
        assertEquals("2026", program.year)
    }
}
