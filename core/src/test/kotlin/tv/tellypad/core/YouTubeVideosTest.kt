package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeVideosTest {
    @Test
    fun `parse extracts videos, decodes HTML entities, prefers high HTTPS thumbnail, and deduplicates`() {
        val body = """
            {
              "items": [
                {
                  "id": { "videoId": "dQw4w9WgXcQ" },
                  "snippet": {
                    "title": "Tom &amp; Jerry &#39;Classic&#39; &quot;Clip&quot;",
                    "channelTitle": "WB &amp; Kids",
                    "thumbnails": {
                      "default": { "url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/default.jpg" },
                      "high": { "url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg" }
                    }
                  }
                },
                {
                  "id": { "videoId": "dQw4w9WgXcQ" },
                  "snippet": { "title": "Duplicate", "channelTitle": "Dup" }
                },
                {
                  "id": { "videoId": "abc_123-XYZ" },
                  "snippet": {
                    "title": "Hex &#x27;Quote&#x27;",
                    "channelTitle": "Channel Two",
                    "thumbnails": {
                      "high": { "url": "http://insecure.example/thumb.jpg" },
                      "medium": { "url": "https://i.ytimg.com/vi/abc_123-XYZ/mqdefault.jpg" }
                    }
                  }
                },
                {
                  "id": { "videoId": "../bad" },
                  "snippet": { "title": "Bad ID", "channelTitle": "Bad" }
                }
              ]
            }
        """.trimIndent()

        val parsed = YouTubeVideos.parse(body)
        assertEquals(2, parsed.size)
        assertEquals(
            YouTubeVideo(
                id = "dQw4w9WgXcQ",
                title = "Tom & Jerry 'Classic' \"Clip\"",
                channel = "WB & Kids",
                thumbnail = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            ),
            parsed[0],
        )
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", parsed[0].watchUrl)
        assertEquals(
            YouTubeVideo(
                id = "abc_123-XYZ",
                title = "Hex 'Quote'",
                channel = "Channel Two",
                thumbnail = "https://i.ytimg.com/vi/abc_123-XYZ/mqdefault.jpg",
            ),
            parsed[1],
        )
    }

    @Test
    fun `parseErrorReason reads first YouTube API error reason`() {
        val quota = """{"error":{"code":403,"errors":[{"reason":"quotaExceeded"}]}}"""
        assertEquals("quotaExceeded", YouTubeVideos.parseErrorReason(quota))
        assertNull(YouTubeVideos.parseErrorReason("not json"))
    }

    @Test
    fun `parseStatistics reads view and like counts and ignores invalid entries`() {
        val body = """
            {
              "items": [
                { "id": "vid1", "statistics": { "viewCount": "250000", "likeCount": "9500" } },
                { "id": "vid2", "statistics": { "viewCount": "420" } },
                { "id": "../bad", "statistics": { "viewCount": "999" } },
                { "id": "vid3", "statistics": { "viewCount": "not-a-number", "likeCount": "-5" } }
              ]
            }
        """.trimIndent()

        val stats = YouTubeVideos.parseStatistics(body)
        assertEquals(
            mapOf(
                "vid1" to YouTubeStatistics(viewCount = 250_000L, likeCount = 9_500L),
                "vid2" to YouTubeStatistics(viewCount = 420L, likeCount = null),
            ),
            stats,
        )
    }

    @Test
    fun `rank sorts by views and likes within label-match buckets and folds low-view videos under more`() {
        val videos = listOf(
            YouTubeVideo("v-other-viral", "Completely Different Clip", "Viral", null, viewCount = 5_000_000L, likeCount = 100_000L),
            YouTubeVideo("v-prefix-less", "Blue Planet Episode 1", "BBC", null, viewCount = 50_000L, likeCount = 2_000L),
            YouTubeVideo("v-prefix-more", "Blue Planet Official Trailer", "BBC Earth", null, viewCount = 800_000L, likeCount = 10_000L),
            YouTubeVideo("v-exact-lowlikes", "Blue Planet", "Channel A", null, viewCount = 100_000L, likeCount = 500L),
            YouTubeVideo("v-exact-highlikes", "Blue Planet", "Channel B", null, viewCount = 100_000L, likeCount = 4_000L),
            YouTubeVideo("v-spam", "Blue Planet", "Reupload", null, viewCount = 120L, likeCount = 1L),
        )

        val ranked = YouTubeVideos.rank("blue planet", videos)
        assertEquals(
            listOf("v-exact-highlikes", "v-exact-lowlikes", "v-prefix-more", "v-prefix-less", "v-other-viral"),
            ranked.visible.map { it.id },
        )
        assertEquals(listOf("v-spam"), ranked.more.map { it.id })
    }

    @Test
    fun `rank keeps low-view videos visible when no higher-view matches exist`() {
        val niche = listOf(
            YouTubeVideo("n1", "My Niche Demo", "Me", null, viewCount = 40L, likeCount = 2L),
            YouTubeVideo("n2", "My Niche Demo", "Me", null, viewCount = 250L, likeCount = 15L),
            YouTubeVideo("n3", "My Niche Demo", "Me", null, viewCount = null, likeCount = null),
        )

        val ranked = YouTubeVideos.rank("niche demo", niche)
        assertEquals(listOf("n2", "n1", "n3"), ranked.visible.map { it.id })
        assertEquals(emptyList<YouTubeVideo>(), ranked.more)
    }

    @Test
    fun `extracts YouTube video IDs and normalizes art URIs`() {
        assertEquals("dQw4w9WgXcQ", YouTubeVideos.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42"))
        assertEquals("dQw4w9WgXcQ", YouTubeVideos.extractVideoId("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeVideos.extractVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeVideos.extractVideoId("https://www.youtube.com/live/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeVideos.extractVideoId("vnd.youtube:dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeVideos.extractVideoId(mediaId = "dQw4w9WgXcQ"))
        assertEquals(null, YouTubeVideos.extractVideoId("https://example.com/watch?v=dQw4w9WgXcQ", "not-11"))

        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", YouTubeVideos.normalizeArtUri("http://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"))
        assertEquals("https://example.com/thumb.jpg", YouTubeVideos.normalizeArtUri("https://example.com/thumb.jpg"))
        assertEquals(null, YouTubeVideos.normalizeArtUri("http://example.com/insecure.jpg"))

        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
            Watching.mediaArt("com.google.android.youtube.tv", emptyList(), mediaId = "dQw4w9WgXcQ"),
        )
        assertEquals(
            null,
            Watching.mediaArt("com.example.other", emptyList(), mediaId = "dQw4w9WgXcQ"),
        )

        val initial = WatchItem("com.google.android.youtube.tv", "Demo", 120_000, 900_000, 10, art = "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg")
        val updated = Watching.record(listOf(initial), initial.copy(positionMillis = 180_000, at = 20, art = null))
        assertEquals(initial.art, updated.single().art)

        // Video ID can be extracted from i.ytimg.com thumbnails to derive a direct resume watch URL.
        assertEquals("dQw4w9WgXcQ", YouTubeVideos.extractVideoId("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg"))
        assertEquals("dQw4w9WgXcQ", YouTubeVideos.extractVideoId("https://i.ytimg.com/vi_webp/dQw4w9WgXcQ/hqdefault.webp"))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", Watching.resumeLink(initial))
        assertEquals(
            "https://www.youtube.com/watch?v=abcdefghijk",
            Watching.mediaLink("com.google.android.youtube.tv", listOf("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg")),
        )

        // pickThumbnail rejects unrelated results, trailers/reuploads, and accepts exact title matches.
        val unrelated = listOf(YouTubeVideo("abcdefghijk", "Top 10 Rabbits of 2026", "Pets", "https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg"))
        assertEquals(null, YouTubeVideos.pickThumbnail("Private Unlisted Clip", unrelated))
        assertEquals(null, YouTubeVideos.pickThumbnail("Live", listOf(YouTubeVideo("abcdefghijk", "Live Music 24/7", "Radio", null))))
        val reupload = listOf(YouTubeVideo("abcdefghijk", "Big Buck Bunny 4K (Official Trailer)", "Reuploads", null))
        assertEquals(null, YouTubeVideos.pickThumbnail("Big Buck Bunny 4K", reupload))
        val matched = listOf(YouTubeVideo("dQw4w9WgXcQ", "Big Buck Bunny 4K", "Blender", null))
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg", YouTubeVideos.pickThumbnail("Big Buck Bunny 4K", matched))
    }
}
