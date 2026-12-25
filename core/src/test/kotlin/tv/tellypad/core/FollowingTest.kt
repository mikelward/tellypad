package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowingTest {

    @Test
    fun `parses last_episode_to_air and next_episode_to_air from TMDB details`() {
        val json = """
            {
              "last_episode_to_air": {
                "season_number": 2,
                "episode_number": 4,
                "name": "Day One",
                "air_date": "2026-12-22"
              },
              "next_episode_to_air": {
                "season_number": 2,
                "episode_number": 5,
                "name": "Feel Her Love",
                "air_date": "2026-12-29"
              }
            }
        """.trimIndent()
        val details = Tmdb.details(json)
        assertEquals(EpisodeInfo(2, 4, "Day One", "2026-12-22"), details.lastEpisode)
        assertEquals(EpisodeInfo(2, 5, "Feel Her Love", "2026-12-29"), details.nextEpisode)
        assertEquals("S2 E4", details.lastEpisode?.code)
    }

    @Test
    fun `ignores specials (season 0) or undated episodes in TMDB details`() {
        val json = """
            {
              "last_episode_to_air": {"season_number": 0, "episode_number": 1, "air_date": "2026-12-20"},
              "next_episode_to_air": {"season_number": 3, "episode_number": 1, "air_date": ""}
            }
        """.trimIndent()
        val details = Tmdb.details(json)
        assertNull(details.lastEpisode)
        assertNull(details.nextEpisode)
    }

    @Test
    fun `surfaces new episodes first (most recent) then upcoming episodes (soonest), filtering outside 14-day window`() {
        val recentNew = FollowedSeries(
            tmdbId = "tv/1",
            name = "The Last of Us",
            lastEpisode = EpisodeInfo(2, 4, "Day One", "2026-12-24"),
        )
        val olderNew = FollowedSeries(
            tmdbId = "tv/2",
            name = "Severance",
            lastEpisode = EpisodeInfo(2, 9, "The After Hours", "2026-12-15"),
        )
        val upcomingSoon = FollowedSeries(
            tmdbId = "tv/3",
            name = "Andor",
            nextEpisode = EpisodeInfo(2, 1, "One Year Later", "2026-12-28"),
        )
        val upcomingLater = FollowedSeries(
            tmdbId = "tv/4",
            name = "Silo",
            nextEpisode = EpisodeInfo(3, 1, "Premiere", "2027-01-05"),
        )
        val stale = FollowedSeries(
            tmdbId = "tv/5",
            name = "Finished Show",
            lastEpisode = EpisodeInfo(4, 10, "Finale", "2026-11-01"),
            nextEpisode = EpisodeInfo(5, 1, "Far Away", "2027-03-01"),
        )

        val updates = Following.updates(
            listOf(stale, upcomingLater, olderNew, upcomingSoon, recentNew),
            todayIso = "2026-12-25",
        )
        assertEquals(
            listOf(
                "The Last of Us" to FollowedUpdate.Kind.NEW,
                "Severance" to FollowedUpdate.Kind.NEW,
                "Andor" to FollowedUpdate.Kind.UPCOMING,
                "Silo" to FollowedUpdate.Kind.UPCOMING,
            ),
            updates.map { it.series.name to it.kind },
        )
    }

    @Test
    fun `toggles, unfollows, and checks refresh interval`() {
        val show = FollowedSeries("tv/10", "Slow Horses", checkedAtMillis = 1_000L)
        assertTrue(Following.canFollow("tv/10"))
        assertFalse(Following.canFollow("movie/10"))

        val added = Following.toggle(emptyList(), show)
        assertTrue(Following.isFollowed(added, "tv/10"))
        assertTrue(Following.toggle(added, show).isEmpty())
        assertTrue(Following.unfollow(added, "tv/10").isEmpty())

        assertFalse(Following.needsRefresh(show, nowMillis = 1_000L + Following.REFRESH_INTERVAL_MILLIS - 1))
        assertTrue(Following.needsRefresh(show, nowMillis = 1_000L + Following.REFRESH_INTERVAL_MILLIS))
        assertTrue(Following.needsRefresh(show.copy(checkedAtMillis = 0L), nowMillis = 1_000L))
    }

    @Test
    fun `prefers today's next episode over last week's episode`() {
        val weekly = FollowedSeries(
            tmdbId = "tv/42",
            name = "Weekly Show",
            lastEpisode = EpisodeInfo(1, 3, airDate = "2026-12-18"),
            nextEpisode = EpisodeInfo(1, 4, airDate = "2026-12-25"),
        )
        val updates = Following.updates(listOf(weekly), todayIso = "2026-12-25")
        assertEquals(1, updates.size)
        assertEquals(FollowedUpdate.Kind.NEW, updates.single().kind)
        assertEquals("S1 E4", updates.single().episode.code)
        assertEquals("2026-12-25", updates.single().episode.airDate)
    }
}
