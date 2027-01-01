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
    fun movingRightOnSameRowNeverHidesItems() {
        val v1 = upload("aaaaaaaaaaa")
        val v2 = upload("bbbbbbbbbbb")
        val cards = listOf(UpNext.Pick(HomeSection.VIDEOS), v1, v2)

        assertEquals(emptyList<UpNext>(), VideoScrolling.scrolledPast(cards, cards.size, cards[0].key, v1.key))
        assertEquals(emptyList<UpNext>(), VideoScrolling.scrolledPast(cards, cards.size, v1.key, v2.key))
    }

    @Test
    fun movingLeftOrUpNeverHidesVideos() {
        val cards = listOf(
            upload("aaaaaaaaaaa"),
            upload("bbbbbbbbbbb"),
            upload("ccccccccccc"),
            upload("ddddddddddd"),
        )

        assertEquals(emptyList<UpNext>(), VideoScrolling.scrolledPast(cards, 2, cards[1].key, cards[0].key))
        assertEquals(emptyList<UpNext>(), VideoScrolling.scrolledPast(cards, 2, cards[2].key, cards[0].key))
        assertEquals(emptyList<UpNext>(), VideoScrolling.scrolledPast(cards, 2, cards[0].key, cards[0].key))
    }

    @Test
    fun movingDownARowHidesAllHideableVideosOnPreviousRow() {
        val l1 = later("saved111111")
        val v1 = upload("aaaaaaaaaaa")
        val r1 = rec("bbbbbbbbbbb")
        val v2 = upload("ccccccccccc")
        val v3 = upload("ddddddddddd")
        val cards = listOf(l1, v1, r1, v2, v3)

        // 3 per row: row 0 = [l1, v1, r1], row 1 = [v2, v3]. Moving down from l1 to v2 hides v1 and r1, keeping l1.
        assertEquals(listOf(v1, r1), VideoScrolling.scrolledPast(cards, 3, l1.key, v2.key))
        // Moving down from r1 to v3 also hides all hideable videos on row 0 (v1 and r1).
        assertEquals(listOf(v1, r1), VideoScrolling.scrolledPast(cards, 3, r1.key, v3.key))
    }

    @Test
    fun movingToOrFromOutsideCardsHidesNothing() {
        val v1 = upload("aaaaaaaaaaa")
        val v2 = upload("bbbbbbbbbbb")
        val cards = listOf(v1, v2)

        assertEquals(emptyList<UpNext>(), VideoScrolling.scrolledPast(cards, 2, "other-section", v1.key))
        assertEquals(emptyList<UpNext>(), VideoScrolling.scrolledPast(cards, 2, v1.key, "other-section"))
        assertEquals(emptyList<UpNext>(), VideoScrolling.scrolledPast(cards, 2, null, v1.key))
        assertEquals(emptyList<UpNext>(), VideoScrolling.scrolledPast(cards, 0, v1.key, v2.key))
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
