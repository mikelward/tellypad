package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingAvailabilityTest {
    @Test
    fun `validates TMDB IDs`() {
        assertTrue(StreamingAvailability.isValidTmdbId("movie/238"))
        assertTrue(StreamingAvailability.isValidTmdbId("tv/95396"))
        assertFalse(StreamingAvailability.isValidTmdbId("tt0068646"))
        assertFalse(StreamingAvailability.isValidTmdbId("tv/95396/extra"))
        assertFalse(StreamingAvailability.isValidTmdbId(""))
    }

    @Test
    fun `parses streamingOptions across countries, rejects unsafe URLs, and prefers country plus included offers`() {
        val body = """
            {
              "tmdbId": "tv/95396",
              "streamingOptions": {
                "gb": [
                  {
                    "service": { "id": "iplayer", "name": "BBC iPlayer" },
                    "type": "free",
                    "link": "https://www.bbc.co.uk/iplayer/episodes/m001"
                  },
                  {
                    "service": { "id": "prime", "name": "Prime Video" },
                    "type": "buy",
                    "link": "https://www.amazon.co.uk/dp/BUY1"
                  },
                  {
                    "service": { "id": "prime", "name": "Prime Video" },
                    "type": "subscription",
                    "link": "https://www.amazon.co.uk/dp/SUB1"
                  },
                  {
                    "service": { "id": "netflix", "name": "Netflix" },
                    "type": "subscription",
                    "link": "javascript:alert(1)"
                  },
                  {
                    "service": { "id": "itvx", "name": "ITVX" },
                    "type": "free",
                    "videoLink": "https://www.itv.com/watch/show/123"
                  }
                ],
                "us": [
                  {
                    "service": { "id": "prime", "name": "Prime Video" },
                    "type": "subscription",
                    "link": "https://www.amazon.com/dp/US1"
                  },
                  {
                    "service": { "id": "paramount", "name": "Paramount+" },
                    "type": "subscription",
                    "link": "https://www.paramountplus.com/shows/foo"
                  }
                ],
                "au": [
                  {
                    "service": { "id": "iview", "name": "ABC iview" },
                    "type": "free",
                    "link": "https://iview.abc.net.au/show/bar"
                  }
                ]
              }
            }
        """.trimIndent()

        val links = StreamingAvailability.parseLinks(body)
        // Unsafe javascript: URL is rejected.
        assertNull(StreamingAvailability.bestLinkFor(links, "com.netflix.ninja", "GB"))

        // BBC iPlayer, ITVX (videoLink fallback), ABC iview, and Paramount+ (US) resolve cleanly.
        assertEquals("https://www.bbc.co.uk/iplayer/episodes/m001", StreamingAvailability.bestLinkFor(links, "bbc.iplayer.android", "GB"))
        assertEquals("https://www.itv.com/watch/show/123", StreamingAvailability.bestLinkFor(links, "air.ITVMobilePlayer", "GB"))
        assertEquals("https://iview.abc.net.au/show/bar", StreamingAvailability.bestLinkFor(links, "au.net.abc.iview", "AU"))
        assertEquals("https://www.paramountplus.com/shows/foo", StreamingAvailability.bestLinkFor(links, "com.cbs.ott", "US"))

        // Prime Video prefers matching country and included (subscription) over buy.
        assertEquals("https://www.amazon.co.uk/dp/SUB1", StreamingAvailability.bestLinkFor(links, "com.amazon.amazonvideo.livingroom", "GB"))
        assertEquals("https://www.amazon.com/dp/US1", StreamingAvailability.bestLinkFor(links, "com.amazon.amazonvideo.livingroom", "US"))

        // When a country is specified and has no offer for that service, return null rather than a foreign link.
        assertNull(StreamingAvailability.bestLinkFor(links, "com.amazon.amazonvideo.livingroom", "AU"))
        assertNull(StreamingAvailability.bestLinkFor(links, "com.cbs.ott", "GB"))
    }
}
