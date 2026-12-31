package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubePlaylistsTest {

    @Test
    fun `parse extracts valid playlist IDs from URLs and bare IDs and rejects built-in WL`() {
        val id = "PL1234567890abcdef"
        assertEquals(YouTubePlaylists.ParseResult.Valid(id), YouTubePlaylists.parse(id))
        assertEquals(
            YouTubePlaylists.ParseResult.Valid(id),
            YouTubePlaylists.parse("https://www.youtube.com/playlist?list=$id"),
        )
        assertEquals(
            YouTubePlaylists.ParseResult.Valid(id),
            YouTubePlaylists.parse("https://youtu.be/abcdefghijk?si=xyz&list=$id"),
        )
        assertEquals(
            YouTubePlaylists.ParseResult.Valid(id),
            YouTubePlaylists.parse("youtube.com/watch?v=abcdefghijk&list=$id"),
        )
        assertEquals(
            YouTubePlaylists.ParseResult.BuiltInWatchLater,
            YouTubePlaylists.parse("https://www.youtube.com/playlist?list=WL"),
        )
        assertEquals(
            YouTubePlaylists.ParseResult.BuiltInWatchLater,
            YouTubePlaylists.parse("wl"),
        )
        assertEquals(
            YouTubePlaylists.ParseResult.Invalid,
            YouTubePlaylists.parse("https://example.com/playlist?list=$id"),
        )
        assertEquals(YouTubePlaylists.ParseResult.Invalid, YouTubePlaylists.parse("short"))
        assertEquals(YouTubePlaylists.ParseResult.Invalid, YouTubePlaylists.parse("https://www.youtube.com/playlist?list=bad id"))
        assertEquals(YouTubePlaylists.ParseResult.Invalid, YouTubePlaylists.parse("   "))
    }

    @Test
    fun `feedUrl and needsRefresh validate IDs and enforce refresh cadence`() {
        val id = "PL1234567890abcdef"
        assertEquals("https://www.youtube.com/feeds/videos.xml?playlist_id=$id", YouTubePlaylists.feedUrl(id))
        assertTrue(YouTubePlaylists.needsRefresh(0L, 10_000L))
        assertFalse(YouTubePlaylists.needsRefresh(10_000L, 10_000L + 60_000L))
        assertTrue(YouTubePlaylists.needsRefresh(10_000L, 10_000L + YouTubePlaylists.REFRESH_INTERVAL_MILLIS))
    }

    @Test
    fun `completedVideoIds matches finished playlist videos by ID or title`() {
        val v1 = YouTubeChannelVideo("aaaaaaaaaaa", "Finished Clip", publishedAtMillis = 5000L)
        val finishedById = WatchItem(
            packageName = "com.google.android.youtube.tv",
            title = "Different Title",
            positionMillis = 59_000L,
            durationMillis = 60_000L,
            link = "https://www.youtube.com/watch?v=aaaaaaaaaaa",
        )
        assertEquals(setOf("aaaaaaaaaaa"), YouTubePlaylists.completedVideoIds(finishedById, listOf(v1)))

        val finishedByTitle = WatchItem(
            packageName = "com.google.android.youtube.tv",
            title = "Finished Clip",
            positionMillis = 60_000L,
            durationMillis = 60_000L,
        )
        assertEquals(setOf("aaaaaaaaaaa"), YouTubePlaylists.completedVideoIds(finishedByTitle, listOf(v1)))

        val unfinished = finishedByTitle.copy(positionMillis = 10_000L)
        assertTrue(YouTubePlaylists.completedVideoIds(unfinished, listOf(v1)).isEmpty())
    }

    @Test
    fun `toLaterItems projects playlist videos and skips hidden, existing, and watching items`() {
        val v1 = YouTubeChannelVideo("aaaaaaaaaaa", "Keep Me", publishedAtMillis = 5000L)
        val v2 = YouTubeChannelVideo("bbbbbbbbbbb", "Hidden Video", publishedAtMillis = 4000L)
        val v3 = YouTubeChannelVideo("ccccccccccc", "Already Saved", publishedAtMillis = 3000L)
        val v4 = YouTubeChannelVideo("ddddddddddd", "Already Watching", publishedAtMillis = 2000L)

        val existingLater = listOf(WatchLater.from(YouTubeVideo("ccccccccccc", "Already Saved", "YouTube", thumbnail = null)))
        val watching = listOf(
            WatchItem(
                packageName = "com.google.android.youtube.tv",
                title = "Already Watching",
                positionMillis = 10_000L,
                durationMillis = 60_000L,
                link = "https://www.youtube.com/watch?v=ddddddddddd",
            ),
        )
        val items = YouTubePlaylists.toLaterItems(
            videos = listOf(v1, v2, v3, v4),
            playlistName = "Weekend Queue",
            existingLater = existingLater,
            watching = watching,
            hiddenVideoIds = setOf("bbbbbbbbbbb"),
        )
        assertEquals(listOf("aaaaaaaaaaa"), items.map { it.youTubeId })
        assertEquals("Keep Me", items.single().title)
        assertEquals("Weekend Queue", items.single().detail)
        assertEquals(5000L, items.single().savedAt)
    }
}
