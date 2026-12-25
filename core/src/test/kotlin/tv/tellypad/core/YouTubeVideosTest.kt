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
}
