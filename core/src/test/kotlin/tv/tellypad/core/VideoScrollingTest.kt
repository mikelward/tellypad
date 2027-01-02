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
    fun keepKeyPreservesFocusedCardWithoutStoppingScan() {
        val pick = UpNext.Pick(HomeSection.VIDEOS)
        val v1 = upload("aaaaaaaaaaa")
        val v2 = upload("bbbbbbbbbbb")
        val r1 = rec("ccccccccccc")
        val v3 = upload("ddddddddddd")
        val cards = listOf(pick, v1, v2, r1, v3)
        val trailingEdges = mapOf(
            pick.key to -400f,
            v1.key to -250f,
            v2.key to -100f,
            r1.key to -10f,
            v3.key to 120f,
        )

        // Keeping a non-hideable card ("Pick for me") does not stop subsequent cards from hiding.
        val keepingPick = VideoScrolling.scrolledOffScreen(cards, keepKey = pick.key) { trailingEdges[it.key] }
        assertEquals(listOf(v1, v2, r1), keepingPick.toHide)
        assertEquals(4, keepingPick.nextIndex)

        // Keeping a hideable focused card skips it without stopping subsequent off-screen cards.
        val keepingV1 = VideoScrolling.scrolledOffScreen(cards, keepKey = v1.key) { trailingEdges[it.key] }
        assertEquals(listOf(v2, r1), keepingV1.toHide)
        assertEquals(4, keepingV1.nextIndex)
    }

    @Test
    fun partiallyScrolledOffMarksOnlyHideablePartiallyClippedCardsAndStaysBounded() {
        val pick = UpNext.Pick(HomeSection.VIDEOS)
        val saved = later("saved111111")
        val v1 = upload("aaaaaaaaaaa")
        val v2 = upload("bbbbbbbbbbb")
        val r1 = rec("ccccccccccc")
        val v3 = upload("ddddddddddd")
        val cards = listOf(pick, saved, v1, v2, r1, v3)
        val bounds = mapOf(
            pick.key to (-400f to -240f),
            saved.key to (-220f to -60f),
            v1.key to (-180f to 0f), // fully off screen, not partial
            v2.key to (-40f to 120f), // partially off screen
            r1.key to (-40f to 120f), // partially off screen (same grid row)
            v3.key to (130f to 290f), // fully visible
        )

        val first = VideoScrolling.partiallyScrolledOff(cards) { bounds[it.key] }
        assertEquals(setOf(v2.key, r1.key), first.keys)
        assertEquals(3, first.nextHintIndex)

        // Resuming from nextHintIndex skips already-off-screen prefix (pick, saved) completely.
        val queried = mutableListOf<String>()
        val resumed = VideoScrolling.partiallyScrolledOff(cards, hintIndex = first.nextHintIndex) {
            queried += it.key
            bounds[it.key]
        }
        assertEquals(setOf(v2.key, r1.key), resumed.keys)
        assertEquals(3, resumed.nextHintIndex)
        assertFalse(pick.key in queried)
        assertFalse(saved.key in queried)

        // Scrolling back walks the hint backward so v1 becomes partially visible again.
        val scrolledBack = bounds + (v1.key to (-20f to 140f)) + (v2.key to (150f to 310f))
        val back = VideoScrolling.partiallyScrolledOff(cards, hintIndex = resumed.nextHintIndex) { scrolledBack[it.key] }
        assertEquals(setOf(v1.key), back.keys)
        assertEquals(2, back.nextHintIndex)

        assertEquals(setOf(r1.key), VideoScrolling.partiallyScrolledOff(cards, keepKey = v2.key) { bounds[it.key] }.keys)
        assertEquals(emptySet<String>(), VideoScrolling.partiallyScrolledOff(cards) { 0f to 160f }.keys)
        assertEquals(VideoScrolling.PartialScrollResult(emptySet(), 0), VideoScrolling.partiallyScrolledOff(emptyList()) { -10f to 10f })
    }

    @Test
    fun savedWatchLaterItemsAreNeverHideableOrPartiallyMarked() {
        val v1 = upload("aaaaaaaaaaa", "Saved Video")
        val v2 = upload("bbbbbbbbbbb", "Unsaved Video")
        val r1 = rec("ccccccccccc", "Saved Clip")
        val r2 = rec("ddddddddddd", "Unsaved Clip")
        val laterKeys = setOf(WatchLater.videoKey("aaaaaaaaaaa"), WatchLater.key(r1.title))

        assertFalse(VideoScrolling.isHideable(v1, laterKeys))
        assertTrue(VideoScrolling.isHideable(v2, laterKeys))
        assertFalse(VideoScrolling.isHideable(r1, laterKeys))
        assertTrue(VideoScrolling.isHideable(r2, laterKeys))

        val cards = listOf(v1, v2, r1, r2)
        val scrolled = VideoScrolling.scrolledOffScreen(cards, laterKeys = laterKeys) { -10f }
        assertEquals(listOf(v2, r2), scrolled.toHide)

        val partial = VideoScrolling.partiallyScrolledOff(cards, laterKeys = laterKeys) { -20f to 80f }
        assertEquals(setOf(v2.key, r2.key), partial.keys)
    }

    @Test
    fun hideScrolledModeCyclesAndReportsEnabled() {
        assertFalse(HideScrolledMode.OFF.isEnabled)
        assertTrue(HideScrolledMode.WHEN_YOU_LEAVE.isEnabled)
        assertTrue(HideScrolledMode.RIGHT_AWAY.isEnabled)
        assertEquals(HideScrolledMode.WHEN_YOU_LEAVE, HideScrolledMode.OFF.next())
        assertEquals(HideScrolledMode.RIGHT_AWAY, HideScrolledMode.WHEN_YOU_LEAVE.next())
        assertEquals(HideScrolledMode.OFF, HideScrolledMode.RIGHT_AWAY.next())
    }

    @Test
    fun gridRowsCollapsesKeptItemsAboveAnchorIntoSparseRowsWithoutShiftingTailColumns() {
        val items = listOf("kept1", "kept2", "a", "b", "c", "d", "e", "f", "g", "h")
        // Without anchor, packs densely 6 per row.
        assertEquals(
            listOf(listOf("kept1", "kept2", "a", "b", "c", "d"), listOf("e", "f", "g", "h")),
            VideoScrolling.gridRows(items, perLine = 6, anchorKey = null) { it },
        )
        // With anchor at "a", kept1..kept2 form a sparse row 0 and "a".."f" start cleanly at col 0 of row 1.
        assertEquals(
            listOf(listOf("kept1", "kept2"), listOf("a", "b", "c", "d", "e", "f"), listOf("g", "h")),
            VideoScrolling.gridRows(items, perLine = 6, anchorKey = "a") { it },
        )
        // gridRowStartKey returns the start of the row even for mid-row indices.
        assertEquals("kept1", VideoScrolling.gridRowStartKey(items, index = 1, perLine = 6, anchorKey = "a") { it })
        assertEquals("a", VideoScrolling.gridRowStartKey(items, index = 3, perLine = 6, anchorKey = "a") { it })
        assertEquals("g", VideoScrolling.gridRowStartKey(items, index = 9, perLine = 6, anchorKey = "a") { it })
        assertNull(VideoScrolling.gridRowStartKey(items, index = 10, perLine = 6, anchorKey = "a") { it })
        assertEquals(emptyList<List<String>>(), VideoScrolling.gridRows(emptyList<String>(), perLine = 6) { it })
    }

    @Test
    fun scrollTargetAnchorsByActualDisplacementIncludingReplacementsAndInterveningScroll() {
        // Full row removed (150px) or retained sparse row shrinking by 24px (e.g. WatchCard without subtitle).
        assertEquals(250, VideoScrolling.scrollTargetPx(scrollBefore = 400, scrollNow = 400, maxScrollNow = 800, anchorPosBefore = 600f, anchorPosAfter = 450f))
        assertEquals(376, VideoScrolling.scrollTargetPx(scrollBefore = 400, scrollNow = 400, maxScrollNow = 800, anchorPosBefore = 600f, anchorPosAfter = 576f))
        // Replacement upload keeps anchor at the same X -> scroll offset stays unchanged.
        assertEquals(400, VideoScrolling.scrollTargetPx(scrollBefore = 400, scrollNow = 400, maxScrollNow = 800, anchorPosBefore = 600f, anchorPosAfter = 600f))
        // Intervening user scroll forward (400 -> 520) is preserved when subtracting 150px displacement.
        assertEquals(370, VideoScrolling.scrollTargetPx(scrollBefore = 400, scrollNow = 520, maxScrollNow = 800, anchorPosBefore = 600f, anchorPosAfter = 450f))
        // Max-scroll clamping at end of list (scrollBefore=400, maxScrollNow=250) does not double-subtract.
        assertEquals(250, VideoScrolling.scrollTargetPx(scrollBefore = 400, scrollNow = 250, maxScrollNow = 250, anchorPosBefore = 600f, anchorPosAfter = 450f))
        // Clamps to 0 at start.
        assertEquals(0, VideoScrolling.scrollTargetPx(scrollBefore = 50, scrollNow = 50, maxScrollNow = 800, anchorPosBefore = 300f, anchorPosAfter = 100f))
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
