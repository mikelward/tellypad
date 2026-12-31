package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Test

class UpNextTest {
    private fun episode(id: String, kind: FollowedUpdate.Kind) =
        FollowedUpdate(FollowedSeries("tv/$id", id), kind, EpisodeInfo(1, 2, "Two", "2026-12-25"))

    private fun films(count: Int) = (1..count).map { LaterItem("title:movie/$it", "Saved $it", tmdbId = "movie/$it") }

    private fun recommended(id: String) = RecommendedTitle(id, id, packageName = "app", serviceName = "App", tmdbId = id)

    private fun game(id: String, state: SportEvent.State, canWatch: Boolean = true) = FollowedGame(
        SportEvent(id, "soccer/eng.1", "Premier League", id, "", startMillis = 0, state = state),
        FollowedSport("soccer/eng.1", "Premier League"),
        watchOption = if (canWatch) WatchOption("Sky", "sky", "GB", included = true) else null,
    )

    @Test
    fun `each row has one kind of thing, with what's new, saved, coming and recommended in that order`() {
        val soon = episode("soon", FollowedUpdate.Kind.UPCOMING)
        val out = episode("out", FollowedUpdate.Kind.NEW)
        val upload = FollowedYouTubeUpdate(FollowedYouTubeChannel("c", "Channel"), YouTubeChannelVideo("v", "Video", 0))
        val clip = WatchLater.from(YouTubeVideo("abcdefghijk", "Clip", "Channel", null))
        val show = LaterItem("title:tv/1", "Show", tmdbId = "tv/1")
        val film = films(1).single()
        val game = game("g", SportEvent.State.UPCOMING)
        assertEquals(
            mapOf(
                HomeSection.VIDEOS to listOf(UpNext.Pick(HomeSection.VIDEOS), UpNext.Upload(upload), UpNext.Later(clip)),
                HomeSection.SHOWS to listOf(
                    UpNext.Pick(HomeSection.SHOWS),
                    UpNext.Episode(out),
                    UpNext.Later(show),
                    UpNext.Episode(soon),
                    UpNext.Recommendation(recommended("tv/9")),
                ),
                HomeSection.SPORTS to listOf(UpNext.Game(game)),
                HomeSection.MOVIES to listOf(UpNext.Pick(HomeSection.MOVIES), UpNext.Later(film), UpNext.Recommendation(recommended("movie/9"))),
            ),
            UpNext.rows(
                games = listOf(game),
                episodes = listOf(soon, out),
                uploads = listOf(upload),
                later = listOf(film, show, clip),
                recommendations = listOf(recommended("movie/9"), recommended("tv/9")),
            ),
        )
    }

    @Test
    fun `a row with nothing in it isn't there, and has a dice only when there's something to pick`() {
        assertEquals(emptyMap<HomeSection, List<UpNext>>(), UpNext.rows())
        assertEquals(setOf(HomeSection.SHOWS, HomeSection.MOVIES), UpNext.rows(searchesTitles = true).keys)
        // It isn't out yet, so it can't be picked.
        val soon = episode("soon", FollowedUpdate.Kind.UPCOMING)
        assertEquals(mapOf(HomeSection.SHOWS to listOf(UpNext.Episode(soon))), UpNext.rows(episodes = listOf(soon)))
    }

    @Test
    fun `something whose kind isn't known is in a row of its own until it is`() {
        val item = WatchLater.from(WatchItem("app", "Slow Horses"))
        assertEquals(mapOf(HomeSection.OTHER to listOf(UpNext.Later(item))), UpNext.rows(later = listOf(item)))
        val ids = mapOf(Recommendations.watchingSeedKey("Slow Horses") to "tv/1")
        assertEquals(setOf(HomeSection.SHOWS), UpNext.rows(later = listOf(item), watchingIds = ids).keys)
    }

    @Test
    fun `only the ten latest saved are in a row, with a way to the rest`() {
        fun row(count: Int) = UpNext.rows(later = films(count)).getValue(HomeSection.MOVIES).drop(1)
        assertEquals(films(10).map(UpNext::Later), row(10))
        assertEquals(films(10).map(UpNext::Later) + UpNext.SeeAll(HomeSection.MOVIES), row(11))
    }

    @Test
    fun `the games to pick from are on now, and something can open them`() {
        val live = game("live", SportEvent.State.LIVE)
        val nowhere = game("nowhere", SportEvent.State.LIVE, canWatch = false)
        val stopped = live.copy(event = live.event.copy(stumps = SportEvent.Stumps(1)))
        assertEquals(listOf(live), UpNext.gamesToPick(listOf(live, nowhere, stopped, game("later", SportEvent.State.UPCOMING))))
        assertEquals(UpNext.Pick(HomeSection.SPORTS), UpNext.rows(picksGames = true, games = listOf(live)).getValue(HomeSection.SPORTS).first())
    }
}
