package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoScrollingTest {
    private val channel = FollowedYouTubeChannel("UC1234567890123456789012", "Tech Talk")

    private fun upload(id: String, title: String = "Video $id"): UpNext.Upload = UpNext.Upload(
        FollowedYouTubeUpdate(
            channel = channel,
            video = YouTubeChannelVideo(id = id, title = title, publishedAtMillis = 1_000L),
        ),
    )

    private fun rec(id: String, title: String = "Clip $id"): UpNext.Recommendation = UpNext.Recommendation(
        RecommendedTitle(
            key = "rec/shared/video/com.google.android.youtube.tv/$id",
            title = title,
            packageName = "com.google.android.youtube.tv",
            serviceName = "YouTube",
            directLink = "https://www.youtube.com/watch?v=$id",
        ),
    )

    private fun later(id: String): UpNext.Later = UpNext.Later(
        LaterItem(
            key = "yt:$id",
            title = "Saved $id",
            savedAt = 1_000L,
            youTubeId = id,
        ),
    )

    @Test
    fun visibleAndPartiallyVisibleCardsAreNotHiddenAndStopScanEarly() {
        val v1 = upload("aaaaaaaaaaa")
        val v2 = upload("bbbbbbbbbbb")
        val r1 = rec("ccccccccccc")
        val cards = listOf(UpNext.Pick(HomeSection.VIDEOS), v1, v2, r1)
        val trailingEdges = mapOf(
            cards[0].key to -20f,
            v1.key to 1f,
            v2.key to 150f,
            r1.key to 300f,
        )
        val queried = mutableListOf<String>()

        val result = VideoScrolling.scrolledOffScreen(cards) {
            queried += it.key
            trailingEdges[it.key]
        }

        assertEquals(emptyList<UpNext>(), result.toHide)
        assertEquals(1, result.nextIndex)
        // Stopped immediately at v1 (first visible card) without querying v2 or r1.
        assertEquals(listOf(cards[0].key, v1.key), queried)
    }

    @Test
    fun fullyScrolledOffCardsAreHiddenExcludingNonHideableAndAlreadyHidden() {
        val l1 = later("saved111111")
        val v1 = upload("aaaaaaaaaaa")
        val r1 = rec("bbbbbbbbbbb")
        val v2 = upload("ccccccccccc")
        val v3 = upload("ddddddddddd")
        val cards = listOf(UpNext.Pick(HomeSection.VIDEOS), l1, v1, r1, v2, v3)
        val trailingEdges = mapOf(
            cards[0].key to -300f,
            l1.key to -150f,
            v1.key to -10f,
            r1.key to 0f,
            v2.key to 0.5f,
            v3.key to 140f,
        )

        val first = VideoScrolling.scrolledOffScreen(cards) { trailingEdges[it.key] }
        assertEquals(listOf(v1, r1), first.toHide)
        assertEquals(4, first.nextIndex)

        val withAlreadyHidden = VideoScrolling.scrolledOffScreen(cards, alreadyHidden = setOf(v1.key)) { trailingEdges[it.key] }
        assertEquals(listOf(r1), withAlreadyHidden.toHide)
        assertEquals(4, withAlreadyHidden.nextIndex)

        // Resuming from nextIndex only checks from v2 onward.
        val queried = mutableListOf<String>()
        val next = VideoScrolling.scrolledOffScreen(cards, startIndex = first.nextIndex) {
            queried += it.key
            trailingEdges[it.key]
        }
        assertEquals(emptyList<UpNext>(), next.toHide)
        assertEquals(4, next.nextIndex)
        assertEquals(listOf(v2.key), queried)
    }

    @Test
    fun unplacedCardsAreIgnored() {
        val v1 = upload("aaaaaaaaaaa")
        val v2 = upload("bbbbbbbbbbb")
        val cards = listOf(v1, v2)

        assertEquals(VideoScrolling.ScrolledOffResult(emptyList(), 0), VideoScrolling.scrolledOffScreen(cards) { null })
        assertEquals(VideoScrolling.ScrolledOffResult(emptyList(), 0), VideoScrolling.scrolledOffScreen(emptyList()) { -10f })
    }

    @Test
    fun openedVideoMatchesUploadsRecommendationsAndWatchItems() {
        val up = upload("aaaaaaaaaaa", "Cool Video")
        val opened = OpenedVideo.fromUpload(up.update)
        assertTrue(opened.matchesUpload("aaaaaaaaaaa"))
        assertFalse(opened.matchesUpload("bbbbbbbbbbb"))
        assertTrue(opened.matchesRecommendation(rec("aaaaaaaaaaa").title))
        assertTrue(
            opened.matchesWatchItem(
                WatchItem("com.google.android.youtube.tv", "Renamed", link = "https://www.youtube.com/watch?v=aaaaaaaaaaa"),
            ),
        )
        assertTrue(
            opened.matchesWatchItem(
                WatchItem("com.google.android.youtube.tv", "Cool Video"),
            ),
        )
        assertFalse(
            opened.matchesWatchItem(
                WatchItem("com.google.android.youtube.tv", "Other Video"),
            ),
        )
        assertTrue(opened.matchesHidden(listOf("aaaaaaaaaaa"), emptyList()))
        assertFalse(opened.matchesHidden(listOf("bbbbbbbbbbb"), emptyList()))
    }

    @Test
    fun openedVideoFromRecommendationMatchesMoviesShowsAndClips() {
        val movie = RecommendedTitle(
            key = "rec/tmdb/movie/123",
            title = "Some Movie",
            packageName = "com.netflix.ninja",
            serviceName = "Netflix",
            tmdbId = "movie/123",
        )
        val openedMovie = OpenedVideo.fromRecommendation(movie)
        assertTrue(openedMovie.matchesRecommendation(movie))
        assertTrue(openedMovie.matchesWatchItem(WatchItem("com.netflix.ninja", "Some Movie")))
        assertFalse(openedMovie.matchesWatchItem(WatchItem("com.netflix.ninja", "Other Movie")))
        assertTrue(openedMovie.matchesHidden(emptyList(), listOf(movie)))

        val clip = RecommendedTitle(
            key = "rec/shared/video/tv.nebula.app/clip1",
            title = "Nebula Essay",
            packageName = "tv.nebula.app",
            serviceName = "Nebula",
        )
        val opened = OpenedVideo.fromRecommendation(clip)
        assertTrue(opened.matchesRecommendation(clip))
        assertTrue(opened.matchesWatchItem(WatchItem("tv.nebula.app", "Nebula Essay")))
        assertFalse(opened.matchesWatchItem(WatchItem("tv.nebula.app", "Different Essay")))
        assertTrue(opened.matchesHidden(emptyList(), listOf(clip)))
    }
}
