package tv.tellypad.core

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeSubscriptionsTest {
    private val ch1 = "UC0intLFzLaudFG-xAvUEO-A"
    private val ch2 = "UCBcRF18a7Qf58cCRy5xuWwQ"
    private val ch3 = "UC_x5XG1OV2P6uZZ5FSM9Ttw"

    @Test
    fun `parsePage extracts valid channels, decodes HTML entities, deduplicates, and reads nextPageToken`() {
        val json = """
            {
              "nextPageToken": "PAGE_2",
              "items": [
                {"snippet": {"title": "Blender &amp; Friends", "resourceId": {"channelId": "$ch1"}}},
                {"snippet": {"title": "Duplicate Blender", "resourceId": {"channelId": "$ch1"}}},
                {"snippet": {"title": "Invalid ID", "resourceId": {"channelId": "not-a-channel"}}},
                {"snippet": {"title": "   ", "resourceId": {"channelId": "$ch2"}}},
                {"snippet": {"title": "Google Developers", "resourceId": {"channelId": "$ch3"}}}
              ]
            }
        """.trimIndent()

        val page = YouTubeSubscriptions.parsePage(json)
        assertEquals("PAGE_2", page.nextPageToken)
        assertEquals(
            listOf(
                YouTubeChannelRef(ch1, "Blender & Friends"),
                YouTubeChannelRef(ch3, "Google Developers"),
            ),
            page.channels,
        )
    }

    @Test
    fun `parsePage handles missing nextPageToken and rejects non-object JSON`() {
        val empty = YouTubeSubscriptions.parsePage("""{"items":[]}""")
        assertEquals(emptyList<YouTubeChannelRef>(), empty.channels)
        assertNull(empty.nextPageToken)

        var threw = false
        try {
            YouTubeSubscriptions.parsePage("[]")
        } catch (_: SerializationException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun `needsRefresh requires a linked account and respects daily interval`() {
        val now = 10_000_000_000L
        assertFalse(YouTubeSubscriptions.needsRefresh(null, 0L, now))
        assertFalse(YouTubeSubscriptions.needsRefresh("   ", 0L, now))
        assertTrue(YouTubeSubscriptions.needsRefresh("user@example.invalid", 0L, now))
        assertFalse(
            YouTubeSubscriptions.needsRefresh(
                "user@example.invalid",
                now - YouTubeSubscriptions.REFRESH_INTERVAL_MILLIS + 1_000L,
                now,
            ),
        )
        assertTrue(
            YouTubeSubscriptions.needsRefresh(
                "user@example.invalid",
                now - YouTubeSubscriptions.REFRESH_INTERVAL_MILLIS,
                now,
            ),
        )
    }

    @Test
    fun `merge preserves existing channels and cached videos, updates renamed channels, and appends new subscriptions`() {
        val cachedVideo = YouTubeChannelVideo("aqz-KE-bpKQ", "Big Buck Bunny", 5_000L)
        val existing = listOf(
            FollowedYouTubeChannel(ch1, "Old Name", latestVideos = listOf(cachedVideo), checkedAtMillis = 9_000L),
            FollowedYouTubeChannel(ch2, "Manually Followed"),
        )
        val imported = listOf(
            YouTubeChannelRef(ch1, "New Name"),
            YouTubeChannelRef(ch3, "Google Developers"),
            YouTubeChannelRef("bad-id", "Ignored"),
        )

        val merged = YouTubeSubscriptions.merge(existing, imported)
        assertEquals(listOf(ch1, ch2, ch3), merged.map { it.channelId })
        assertEquals("New Name", merged[0].name)
        assertEquals(listOf(cachedVideo), merged[0].latestVideos)
        assertEquals(9_000L, merged[0].checkedAtMillis)
        assertEquals("Manually Followed", merged[1].name)
        assertEquals("Google Developers", merged[2].name)
    }
}
