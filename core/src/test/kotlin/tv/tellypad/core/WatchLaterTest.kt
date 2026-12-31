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
    fun `Watch later goes above the dock, also where the order was saved before it existed`() {
        val old = HomeLayout(listOf(HomeSection.APPS, HomeSection.DOCK, HomeSection.CONTINUE_WATCHING, HomeSection.FOLLOWING))
        assertEquals(
            listOf(HomeSection.APPS, HomeSection.WATCH_LATER, HomeSection.DOCK, HomeSection.CONTINUE_WATCHING, HomeSection.FOLLOWING),
            old.normalizedOrder,
        )
    }

    @Test
    fun `settings from another TV leave Watch later as it is here, and never name it`() {
        val here = HomeLayout(hidden = setOf(HomeSection.WATCH_LATER)).move(HomeSection.WATCH_LATER, 1)
        val synced = here.withSynced(
            listOf(HomeSection.DOCK, HomeSection.FOLLOWING, HomeSection.CONTINUE_WATCHING, HomeSection.APPS),
            setOf(HomeSection.DOCK),
        )
        assertEquals(
            listOf(HomeSection.DOCK, HomeSection.FOLLOWING, HomeSection.CONTINUE_WATCHING, HomeSection.WATCH_LATER, HomeSection.APPS),
            synced.normalizedOrder,
        )
        assertEquals(setOf(HomeSection.DOCK, HomeSection.WATCH_LATER), synced.hidden)
        assertEquals(here.normalizedOrder, here.withSynced(null, null).normalizedOrder)

        // Above the dock is still above it, wherever the dock went, and last is still last.
        val moved = listOf(HomeSection.DOCK, HomeSection.APPS, HomeSection.FOLLOWING, HomeSection.CONTINUE_WATCHING)
        assertEquals(HomeSection.WATCH_LATER, HomeLayout().withSynced(moved, null).normalizedOrder.first())
        assertEquals(HomeSection.WATCH_LATER, HomeLayout().move(HomeSection.WATCH_LATER, 2).withSynced(moved, null).normalizedOrder.last())

        val sent = SettingsBundle.encodeCompact(SettingsBundle(homeOrder = here.normalizedOrder, hiddenSections = here.hidden).normalized())
        assertFalse("WATCH_LATER" in sent)
    }
}
