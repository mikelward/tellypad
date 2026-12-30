package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvMazeTest {
    @Test
    fun `extracts show ID only from api tvmaze com show redirects`() {
        assertEquals(169, TvMaze.parseShowIdFromRedirect("https://api.tvmaze.com/shows/169"))
        assertEquals(169, TvMaze.parseShowIdFromRedirect("http://api.tvmaze.com/shows/169/"))
        assertNull(TvMaze.parseShowIdFromRedirect("https://evil.example/shows/169"))
        assertNull(TvMaze.parseShowIdFromRedirect("https://api.tvmaze.com:8443/shows/169"))
        assertNull(TvMaze.parseShowIdFromRedirect("https://api.tvmaze.com/shows/0"))
        assertNull(TvMaze.parseShowIdFromRedirect("https://api.tvmaze.com/people/169"))
        assertNull(TvMaze.parseShowIdFromRedirect("not a url"))
        assertNull(TvMaze.parseShowIdFromRedirect(null))
    }

    @Test
    fun `extracts show ID from JSON body`() {
        assertEquals(169, TvMaze.parseShowIdFromBody("""{"id":169,"name":"Breaking Bad"}"""))
        assertNull(TvMaze.parseShowIdFromBody("""{"id":0}"""))
        assertNull(TvMaze.parseShowIdFromBody("""{}"""))
    }

    @Test
    fun `parses embedded previous and next episodes and skips specials or bad dates`() {
        val body = """
            {
              "id": 169,
              "_embedded": {
                "previousepisode": {
                  "season": 2,
                  "number": 4,
                  "name": "Day One",
                  "airdate": "2026-12-22"
                },
                "nextepisode": {
                  "season": 2,
                  "number": 5,
                  "name": "Feel Her Love",
                  "airdate": "2026-12-29"
                }
              }
            }
        """.trimIndent()
        val episodes = TvMaze.parseEpisodes(body)
        assertEquals(EpisodeInfo(2, 4, "Day One", "2026-12-22"), episodes.lastEpisode)
        assertEquals(EpisodeInfo(2, 5, "Feel Her Love", "2026-12-29"), episodes.nextEpisode)

        val specialsAndBadDate = """
            {
              "id": 169,
              "_embedded": {
                "previousepisode": { "season": 2, "number": null, "name": "Special", "airdate": "2026-12-22" },
                "nextepisode": { "season": 2, "number": 6, "name": "Bad Date", "airdate": "TBD" }
              }
            }
        """.trimIndent()
        val skipped = TvMaze.parseEpisodes(specialsAndBadDate)
        assertNull(skipped.lastEpisode)
        assertNull(skipped.nextEpisode)
    }

    @Test
    fun `fillMissing populates only missing TMDB episode dates`() {
        val tmdbLast = EpisodeInfo(2, 4, "TMDB Last", "2026-12-22")
        val tvmazeLast = EpisodeInfo(2, 4, "TVmaze Last", "2026-12-21")
        val tvmazeNext = EpisodeInfo(2, 5, "TVmaze Next", "2026-12-29")

        val merged = TvMaze.fillMissing(
            TitleDetails(lastEpisode = tmdbLast, nextEpisode = null),
            TvMazeEpisodes(lastEpisode = tvmazeLast, nextEpisode = tvmazeNext),
        )
        assertEquals(tmdbLast, merged.lastEpisode)
        assertEquals(tvmazeNext, merged.nextEpisode)
    }
}
