package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PicksTest {
    private val youtube = "com.google.android.youtube.tv"
    private val netflix = Watchable(
        home = "GB",
        packages = mapOf("netflix" to "com.netflix.ninja"),
        names = mapOf("com.netflix.ninja" to "Netflix"),
    )

    private fun own(
        watching: List<WatchItem> = emptyList(),
        following: List<FollowedUpdate> = emptyList(),
        videos: List<FollowedYouTubeUpdate> = emptyList(),
        recommendations: List<RecommendedTitle> = emptyList(),
        later: List<LaterItem> = emptyList(),
        ids: Map<String, String> = emptyMap(),
    ) = Picks.own(watching, following, videos, recommendations, later, ids)

    /** Moved to Watch later from Continue watching. */
    private fun saved(item: WatchItem) = WatchLater.from(item)

    private fun update(name: String) =
        FollowedUpdate(FollowedSeries("tv/1", name, packageName = "app"), FollowedUpdate.Kind.NEW, EpisodeInfo(1, 2, airDate = "2026-12-01"))

    @Test
    fun `picks come from every list, and say which`() {
        val video = FollowedYouTubeUpdate(FollowedYouTubeChannel("c", "Channel"), YouTubeChannelVideo("aqz-KE-bpKQ", "Bunny", 1, null))
        val found = own(
            following = listOf(update("Severance")),
            videos = listOf(video),
            recommendations = listOf(RecommendedTitle("k", "Dune", "app", "App", year = "2021", tmdbId = "movie/2")),
            later = listOf(WatchLater.from(Title("tv/9", "Dark"), null)),
        )
        assertEquals(
            listOf(
                Triple("Severance", PickSource.UP_NEXT, PickKind.SHOW),
                Triple("Bunny", PickSource.UP_NEXT, PickKind.VIDEO),
                Triple("Dune", PickSource.UP_NEXT, PickKind.MOVIE),
                Triple("Dark", PickSource.WATCH_LATER, PickKind.SHOW),
            ),
            found.map { Triple(it.item.title, it.source, it.kind) },
        )
        assertEquals("2021", found.first { it.item.title == "Dune" }.year)
    }

    @Test
    fun `the same thing in two lists is picked once, but not a video that shares its name`() {
        val found = own(
            following = listOf(update("severance")),
            later = listOf(
                WatchLater.from(Title("tv/1", "Severance"), null),
                WatchLater.from(YouTubeVideo("aqz-KE-bpKQ", "Severance", "Channel", null)),
            ),
        )
        assertEquals(listOf(PickSource.UP_NEXT, PickSource.WATCH_LATER), found.map { it.source })
    }

    @Test
    fun `what's in Continue watching isn't picked, from whichever list`() {
        val found = own(
            watching = listOf(WatchItem("app", "Severance"), WatchItem("app", "Fargo", isMovie = true)),
            following = listOf(update("Severance"), update("Fargo")),
            recommendations = listOf(RecommendedTitle("k", "Fargo", "app", "App", tmdbId = "movie/2")),
        )
        assertEquals(listOf("Fargo" to PickKind.SHOW), found.map { it.item.title to it.kind })
    }

    @Test
    fun `an episode that isn't out yet isn't picked`() =
        assertEquals(emptyList<Pick>(), own(following = listOf(update("Severance").copy(kind = FollowedUpdate.Kind.UPCOMING))))

    @Test
    fun `what one list doesn't say about something, another can`() {
        val pick = own(
            later = listOf(saved(WatchItem("app", "Severance", positionMillis = 60_000, durationMillis = 120_000)), WatchLater.from(Title("tv/1", "Severance"), null)),
        ).single()
        assertEquals("app", pick.item.packageName)
        assertEquals(PickKind.SHOW, pick.kind)
        assertEquals("tv/1", pick.tmdbId)
        assertEquals(1, pick.minutes)
    }

    @Test
    fun `a film and a show can share a name, and so can two films`() {
        val fargo = own(
            following = listOf(update("Fargo")),
            later = listOf(saved(WatchItem("app", "Fargo", isMovie = true)), saved(WatchItem("other", "Fargo"))),
        )
        assertEquals(listOf(PickKind.SHOW, PickKind.MOVIE, null), fargo.map { it.kind })
        assertEquals(listOf("tv/1", null, null), fargo.map { it.tmdbId })

        val dune = own(later = listOf("movie/1", "movie/2", "movie/1").map { WatchLater.from(Title(it, "Dune"), null) })
        assertEquals(listOf("movie/1", "movie/2"), dune.map { it.tmdbId })
    }

    @Test
    fun `what kind of thing it is comes from the app, YouTube or TMDB, and otherwise isn't known`() {
        val found = own(
            later = listOf(
                saved(WatchItem("app", "A film", isMovie = true)),
                saved(WatchItem("app", "A series", isMovie = false)),
                saved(WatchItem("app", "New episode", isNew = true)),
                saved(WatchItem(youtube, "A video", isMovie = true)),
                saved(WatchItem("app", "Looked up")),
                saved(WatchItem("app", "No idea")),
            ),
            ids = mapOf("looked up" to "movie/7"),
        )
        assertEquals(listOf(PickKind.MOVIE, PickKind.SHOW, PickKind.SHOW, PickKind.VIDEO, PickKind.MOVIE, null), found.map { it.kind })
        assertEquals("movie/7", found[4].tmdbId)
        assertTrue(found.all { it.isKind(PickKind.ANYTHING) })
        assertFalse(found.last().isKind(PickKind.MOVIE))
    }

    @Test
    fun `how long it takes is what's left of it, or all of it, or not known`() {
        val found = own(
            later = listOf(
                saved(WatchItem("app", "Half way", positionMillis = 30 * 60_000, durationMillis = 90 * 60_000)),
                saved(WatchItem("app", "Not started", durationMillis = 45 * 60_000)),
                saved(WatchItem("app", "Doesn't say")),
            ),
        )
        assertEquals(listOf(60 to true, 45 to false, null to false), found.map { it.minutes to it.isTimeLeft })
        assertTrue(found[1].isShorterThan(60))
        assertFalse(found[0].isShorterThan(60))
        assertFalse(found[2].isShorterThan(60))
        assertTrue(found[2].isShorterThan(null))
    }

    @Test
    fun `a title's details say how long it is and which service opens it`() {
        val pick = Picks.fromServices(Title("movie/1", "Dune", year = "2021", overview = "Sand."))
        assertTrue(pick.needsService)
        val details = TitleDetails(listOf(Offer("Netflix", "GB", included = true)), wikidataId = "Q1", runtimeMinutes = 155, overview = "More sand.")
        val found = Picks.withDetails(pick, details, netflix)!!
        assertFalse(found.needsService)
        assertEquals("com.netflix.ninja", found.item.packageName)
        assertEquals(155, found.minutes)
        assertEquals("Sand.", found.overview)
        assertEquals(PickSource.SERVICES, found.source)

        assertNull(Picks.withDetails(pick, details.copy(offers = listOf(Offer("Hulu", "US", included = true))), netflix))
        assertNull(Picks.withDetails(pick, details.copy(offers = listOf(Offer("Netflix", "GB", included = false))), netflix))
    }

    @Test
    fun `details don't change the app something is already in, or what's left of it`() {
        val pick = own(later = listOf(saved(WatchItem("app", "Dune", positionMillis = 60_000, durationMillis = 120_000))), ids = mapOf("dune" to "movie/1")).single()
        val found = Picks.withDetails(pick, TitleDetails(runtimeMinutes = 155, overview = "Sand."), netflix)!!
        assertEquals("app", found.item.packageName)
        assertEquals(1, found.minutes)
        assertEquals("Sand.", found.overview)
    }

    @Test
    fun `leaves out titles the user has already dealt with`() {
        val titles = listOf("Listed", "Watching", "Saved", "Hidden", "Followed", "New").mapIndexed { i, name -> Title("tv/$i", name) }
        val unseen = Picks.unseen(
            titles,
            own = own(later = listOf(saved(WatchItem("app", "listed")))),
            watching = listOf(WatchItem("app", "watching")),
            saved = listOf(WatchLater.from(titles[2], null).copy(done = true)),
            hiddenIds = setOf("tv/3"),
            followedIds = setOf("tv/4"),
        )
        assertEquals(listOf("New"), unseen.map { it.name })
    }

    @Test
    fun `services are asked about in the countries they open in, or the TV's own`() {
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("netflix" to "n", "hulu" to "h", "itvx" to "i"),
            appRegions = mapOf("n" to listOf(AppRegion("GB"), AppRegion("US")), "h" to listOf(AppRegion("US"))),
        )
        assertEquals(mapOf("GB" to setOf("netflix", "itvx"), "US" to setOf("netflix", "hulu")), Picks.servicesByCountry(watchable))
    }

    @Test
    fun `an app's own word for a film or a show is kept`() {
        fun read(type: Long?) = Watching.read(SharedRow("hulu", "The Kitchen", programType = type))!!.isMovie
        assertEquals(true, read(SharedCatalog.TYPE_MOVIE))
        assertEquals(false, read(SharedCatalog.TYPE_TV_EPISODE))
        assertNull(read(null))
        assertNull(read(4))
    }
}
