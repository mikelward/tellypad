package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchLaterTest {
    private val installed = setOf("nf", "atv")
    private val slowHorses = WatchItem("atv", "Slow Horses", 10, 100, at = 500)
    private val severance = FollowedUpdate(
        FollowedSeries("tv/1", "Severance", packageName = "atv", serviceName = "Apple TV"),
        FollowedUpdate.Kind.NEW,
        EpisodeInfo(2, 4, airDate = "2026-12-20"),
    )
    private val dune = Title("movie/438631", "Dune")

    private fun waiting(items: List<LaterItem>, watching: List<WatchItem> = emptyList()) = WatchLater.waiting(items, watching, installed)

    @Test
    fun `what's saved stays until it's removed, the latest first`() {
        val items = WatchLater.save(WatchLater.save(emptyList(), WatchLater.from(slowHorses), 1000), WatchLater.from(dune, null), 2000)
        assertEquals(listOf("Dune", "Slow Horses"), waiting(items).map { it.title })
        assertEquals(listOf("Slow Horses"), waiting(WatchLater.remove(items, WatchLater.titleKey("movie/438631"))).map { it.title })

        // Saving it again moves it to the front.
        val again = WatchLater.save(items, WatchLater.from(slowHorses), 3000)
        assertEquals(listOf("Slow Horses", "Dune"), waiting(again).map { it.title })
    }

    @Test
    fun `Continue watching leaves out what's put off until it's watched again`() {
        val items = WatchLater.save(emptyList(), WatchLater.from(slowHorses), 1000)
        assertEquals(emptyList<WatchItem>(), WatchLater.withoutPutOff(listOf(slowHorses), items))
        val watched = slowHorses.copy(at = 1500)
        assertEquals(listOf(watched), WatchLater.withoutPutOff(listOf(watched), items))
        assertEquals(emptyList<LaterItem>(), waiting(items, listOf(watched)))
    }

    @Test
    fun `a report of it that's newer than the clock doesn't bring it back`() {
        val ahead = slowHorses.copy(at = 5000)
        val items = WatchLater.save(emptyList(), WatchLater.from(ahead), 1000)
        assertEquals(emptyList<WatchItem>(), WatchLater.withoutPutOff(listOf(ahead), items))
    }

    @Test
    fun `starting something takes it off the list for good`() {
        val items = WatchLater.save(emptyList(), WatchLater.from(dune, null), 1000)
        assertEquals(items, WatchLater.finishStarted(items, listOf(WatchItem("nf", "Dune", at = 900))))
        val started = WatchLater.finishStarted(items, listOf(WatchItem("nf", "Dune", at = 1100)))
        assertTrue(started.single().done)
        assertEquals(emptyList<LaterItem>(), waiting(started))
    }

    @Test
    fun `a video is matched by its ID, and by its title only without one`() {
        fun saved(id: String) = WatchLater.from(YouTubeVideo(id, "Highlights", "A Channel", null))
        val youTube = "com.google.android.youtube.tv"
        val items = listOf(saved("aaaaaaaaaaa"), saved("bbbbbbbbbbb"))
        fun left(played: WatchItem) = WatchLater.finishStarted(items, listOf(played)).filterNot { it.done }.map { it.youTubeId }

        val played = WatchItem(youTube, "Highlights", at = 1100)
        assertEquals(listOf("bbbbbbbbbbb"), left(played.copy(link = YouTubeVideos.watchUrl("aaaaaaaaaaa"))))
        assertEquals("another with that title", 2, left(played.copy(link = YouTubeVideos.watchUrl("ccccccccccc"))).size)
        assertEquals("its picture may have been found by its title", 0, left(played.copy(art = YouTubeVideos.thumbnailUrl("aaaaaaaaaaa"))).size)
        assertEquals(emptyList<String>(), left(played))

        // Put off from Continue watching, it's the same video too.
        val putOff = listOf(WatchLater.from(played.copy(link = YouTubeVideos.watchUrl("aaaaaaaaaaa"))))
        assertEquals(putOff, WatchLater.finishStarted(putOff, listOf(played.copy(link = YouTubeVideos.watchUrl("bbbbbbbbbbb")))))
    }

    @Test
    fun `a film and a video with the same name aren't mixed up`() {
        val youTube = "com.google.android.youtube.tv"
        val video = listOf(WatchLater.from(YouTubeVideo("aaaaaaaaaaa", "Dune", "A Channel", null)))
        assertEquals(video, WatchLater.finishStarted(video, listOf(WatchItem("nf", "Dune", at = 1100))))
        val film = listOf(WatchLater.from(dune, null).copy(packageName = "nf"))
        assertEquals(film, WatchLater.finishStarted(film, listOf(WatchItem(youTube, "Dune", at = 1100))))
        val noService = listOf(WatchLater.from(dune, null))
        assertEquals(noService, WatchLater.finishStarted(noService, listOf(WatchItem(youTube, "Dune", at = 1100))))
        // On another service, it's still the film.
        assertTrue(WatchLater.finishStarted(film, listOf(WatchItem("atv", "Dune", at = 1100))).single().done)
    }

    @Test
    fun `a new episode doesn't count as starting it, or bring it back early`() {
        val episode = slowHorses.copy(isNew = true, at = 1500)
        val items = WatchLater.save(emptyList(), WatchLater.from(slowHorses), 1000)
        assertEquals(items, WatchLater.finishStarted(items, listOf(episode)))
        assertEquals(listOf("Slow Horses"), waiting(items, listOf(episode)).map { it.title })
        assertEquals(emptyList<WatchItem>(), WatchLater.withoutPutOff(listOf(episode), items))

        // Once it's been started, a new episode is news again.
        val done = WatchLater.finishStarted(items, listOf(slowHorses.copy(at = 1200)))
        assertEquals(listOf(episode), WatchLater.withoutPutOff(listOf(episode), done))
    }

    @Test
    fun `what's been started is remembered, up to a limit`() {
        var many = emptyList<LaterItem>()
        repeat(WatchLater.MAX_DONE + 20) {
            val saved = WatchLater.save(many, WatchLater.from(Title("movie/$it", "Film $it"), null), it.toLong())
            many = WatchLater.finishStarted(saved, listOf(WatchItem("nf", "Film $it", at = it + 1L)))
        }
        assertEquals(WatchLater.MAX_DONE, many.size)
        assertEquals("Film ${WatchLater.MAX_DONE + 19}", many.first().title)
    }

    @Test
    fun `something whose app is gone isn't shown`() {
        val items = WatchLater.save(emptyList(), WatchLater.from(slowHorses.copy(packageName = "gone")), 1000)
        assertEquals(emptyList<LaterItem>(), waiting(items))
    }

    @Test
    fun `a recommendation and a search result for the same film are one item`() {
        val recommended = RecommendedTitle("rec/tmdb/movie/438631", "Dune", "nf", "Netflix", tmdbId = "movie/438631")
        assertEquals(WatchLater.key(recommended), WatchLater.from(dune, null).key)
    }

    @Test
    fun `another episode of a show isn't put off with it`() {
        val next = severance.copy(episode = EpisodeInfo(2, 5, airDate = "2026-12-27"))
        assertFalse(WatchLater.key(next) == WatchLater.key(severance))
    }

    @Test
    fun `a saved video opens as the same video`() {
        val video = YouTubeVideo("abcdefghijk", "Clip", "Tom Scott", "https://i.ytimg.com/x.jpg")
        assertEquals(video, WatchLater.from(video).toYouTubeVideo())
    }

    @Test
    fun `what's saved is split by kind, in the order it was in, without claiming what isn't known`() {
        fun title(id: String) = WatchLater.from(Title(id, id), null)
        val video = WatchLater.from(YouTubeVideo("abcdefghijk", "Clip", "Tom Scott", null))
        val film = WatchLater.from(WatchItem("app", "Film", isMovie = true))
        val unknown = WatchLater.from(WatchItem("app", "Unknown"))
        val items = listOf(unknown, title("movie/1"), title("tv/1"), video, film, title("tv/2"))
        assertEquals(
            listOf(
                PickKind.VIDEO to listOf(video),
                PickKind.SHOW to listOf(title("tv/1"), title("tv/2")),
                PickKind.MOVIE to listOf(title("movie/1"), film),
                null to listOf(unknown),
            ),
            WatchLater.byKind(items),
        )
        assertEquals(listOf(PickKind.VIDEO), WatchLater.byKind(listOf(video)).map { it.first })
    }

    @Test
    fun `a YouTube video put off stays off Continue watching under its other name until it's watched again`() {
        val shared = WatchItem("com.google.android.youtube.tv", "How bridges work", 300_000, 1_200_000, at = 10, link = "https://www.youtube.com/watch?v=aaaaaaaaaaa")
        val items = WatchLater.save(emptyList(), WatchLater.from(shared), nowMillis = 30)
        val renamed = shared.copy(title = "How Bridges Work (Full)", at = 20)
        assertEquals(emptyList<WatchItem>(), WatchLater.withoutPutOff(listOf(renamed), items))
        val again = renamed.copy(at = 31)
        assertEquals(listOf(again), WatchLater.withoutPutOff(listOf(again), items))
        val another = renamed.copy(link = "https://www.youtube.com/watch?v=bbbbbbbbbbb")
        assertEquals(listOf(another), WatchLater.withoutPutOff(listOf(another), items))
    }

    @Test
    fun `fromSharedWatchlist converts app watchlist rows while skipping part-watched and already-saved titles`() {
        val wlFresh = WatchItem("hulu", "Saved Film", at = 200, isMovie = true, isWatchlist = true)
        val wlWatching = WatchItem("hulu", "In Progress", at = 200, isMovie = false, isWatchlist = true)
        val wlAlreadySaved = WatchItem("hulu", "Already Saved", at = 200, isMovie = true, isWatchlist = true)
        val wlFinishedOld = WatchItem("hulu", "Finished Before", at = 100, isMovie = true, isWatchlist = true)
        val wlReadded = WatchItem("hulu", "Readded Later", at = 300, isMovie = true, isWatchlist = true)

        val existing = listOf(
            WatchLater.from(wlAlreadySaved).copy(savedAt = 150, done = false),
            WatchLater.from(wlFinishedOld).copy(savedAt = 150, done = true),
            WatchLater.from(wlReadded).copy(savedAt = 150, done = true),
        )
        val watching = listOf(WatchItem("hulu", "In Progress", positionMillis = 120_000, durationMillis = 1_200_000, at = 250))

        val result = WatchLater.fromSharedWatchlist(
            items = listOf(wlFresh, wlWatching, wlAlreadySaved, wlFinishedOld, wlReadded),
            existingLater = existing,
            watching = watching,
        )
        assertEquals(listOf("Saved Film", "Readded Later"), result.map { it.title })
        assertEquals(PickKind.MOVIE, WatchLater.kind(result[0], emptyMap()))

        // Starting a shared watchlist item hides the watchlist entry without hiding the active Continue watching entry.
        val inProgress = WatchItem("hulu", "Saved Film", positionMillis = 300_000, durationMillis = 1_200_000, at = 250)
        val hiddenWhileWatching = WatchLater.hideStartedWatchlist(emptyMap(), listOf(wlFresh), listOf(inProgress), nowMillis = 260)
        assertEquals(emptyList<WatchItem>(), Watching.watchlist(listOf(wlFresh), setOf("hulu"), hiddenWhileWatching))
        assertEquals(listOf("Saved Film"), Watching.row(listOf(inProgress), emptyList(), setOf("hulu"), hiddenWhileWatching).map { it.title })
        assertEquals(listOf("Saved Film"), Watching.watchlist(listOf(wlFresh.copy(at = 201)), setOf("hulu"), hiddenWhileWatching).map { it.title })

        // Finishing playback also hides the watchlist entry even if timestamps tie, until the app updates its row.
        val finished = inProgress.copy(positionMillis = 1_200_000, at = 200)
        val hiddenAfterFinish = WatchLater.hideStartedWatchlist(emptyMap(), listOf(wlFresh), listOf(finished), nowMillis = 260)
        assertEquals(emptyList<WatchItem>(), Watching.watchlist(listOf(wlFresh), setOf("hulu"), hiddenAfterFinish))
        val renewed = wlFresh.copy(at = 261)
        assertEquals(listOf("Saved Film"), Watching.watchlist(listOf(renewed), setOf("hulu"), hiddenAfterFinish).map { it.title })

        // An older completion report does not re-hide a renewed watchlist entry.
        val hiddenWithStaleFinish = WatchLater.hideStartedWatchlist(hiddenAfterFinish, listOf(renewed), listOf(finished), nowMillis = 300)
        assertEquals(hiddenAfterFinish, hiddenWithStaleFinish)
        assertEquals(listOf("Saved Film"), Watching.watchlist(listOf(renewed), setOf("hulu"), hiddenWithStaleFinish).map { it.title })

        // Watching.watchlist does not truncate at Continue watching's 20-item limit so See all keeps the full list.
        val many = (1..25).map { i -> WatchItem("hulu", "Item $i", at = i.toLong(), isWatchlist = true) }
        assertEquals(25, Watching.watchlist(many, setOf("hulu"), emptyMap()).size)
    }
}
