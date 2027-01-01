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
    fun scrolledOffViewHidesOnlyOffScreenHideableItemsBeforeFocusedCard() {
        val pick = UpNext.Pick(HomeSection.VIDEOS)
        val l1 = later("saved111111")
        val v1 = upload("aaaaaaaaaaa")
        val badUpload = upload("bad/id")
        val r1 = rec("bbbbbbbbbbb")
        val v2 = upload("ccccccccccc")
        val v3 = upload("ddddddddddd")
        val cards = listOf(pick, l1, v1, badUpload, r1, v2, v3)
        val offScreen = setOf(pick.key, l1.key, v1.key, badUpload.key, r1.key, v2.key, v3.key)

        // Stops before focusedKey (v2), skips non-hideable (pick, l1) and invalid upload IDs.
        assertEquals(
            listOf(v1, r1),
            VideoScrolling.scrolledOffView(cards, focusedKey = v2.key) { it in offScreen },
        )
        // Focused on the first card hides nothing.
        assertEquals(
            emptyList<UpNext>(),
            VideoScrolling.scrolledOffView(cards, focusedKey = pick.key) { it in offScreen },
        )
        // Nothing off-screen hides nothing.
        assertEquals(
            emptyList<UpNext>(),
            VideoScrolling.scrolledOffView(cards, focusedKey = v3.key) { false },
        )
        // Empty cards hides nothing.
        assertEquals(
            emptyList<UpNext>(),
            VideoScrolling.scrolledOffView(emptyList(), focusedKey = null) { true },
        )
        // Focused outside cards considers all off-screen hideable cards.
        assertEquals(
            listOf(v1, r1, v2, v3),
            VideoScrolling.scrolledOffView(cards, focusedKey = "other-section") { it in offScreen },
        )
    }

    @Test
    fun verticalScrollCompensationMatchesRowsShiftedUp() {
        // Focused card moves from row 3 (index 18) to row 2 (index 12) in a 6-column grid.
        assertEquals(150, VideoScrolling.verticalScrollCompensationPx(18, 12, perLine = 6, rowStepPx = 150))
        // Partial row removal still shifts row 3 (index 18) to row 2 (index 13).
        assertEquals(150, VideoScrolling.verticalScrollCompensationPx(18, 13, perLine = 6, rowStepPx = 150))
        // Two rows removed.
        assertEquals(300, VideoScrolling.verticalScrollCompensationPx(18, 6, perLine = 6, rowStepPx = 150))
        // Invalid or non-shrinking inputs yield 0.
        assertEquals(0, VideoScrolling.verticalScrollCompensationPx(-1, 6, perLine = 6, rowStepPx = 150))
        assertEquals(0, VideoScrolling.verticalScrollCompensationPx(6, -1, perLine = 6, rowStepPx = 150))
        assertEquals(0, VideoScrolling.verticalScrollCompensationPx(6, 12, perLine = 6, rowStepPx = 150))
        assertEquals(0, VideoScrolling.verticalScrollCompensationPx(12, 6, perLine = 0, rowStepPx = 150))
        assertEquals(0, VideoScrolling.verticalScrollCompensationPx(12, 6, perLine = 6, rowStepPx = 0))
    }

    @Test
    fun horizontalScrollCompensationSumsRemovedWidthsAndGaps() {
        assertEquals(0, VideoScrolling.horizontalScrollCompensationPx(emptyList(), gapPx = 12))
        assertEquals(146, VideoScrolling.horizontalScrollCompensationPx(listOf(134), gapPx = 12))
        assertEquals(292, VideoScrolling.horizontalScrollCompensationPx(listOf(134, 134), gapPx = 12))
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
