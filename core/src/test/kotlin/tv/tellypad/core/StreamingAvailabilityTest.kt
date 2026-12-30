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

    @Test
    fun `watchOptions and mergeWatchOptions fill missing services and upgrade rent-buy to included`() {
        val watchable = Watchable(
            home = "GB",
            packages = mapOf(
                "iplayer" to "bbc.iplayer.android",
                "prime" to "com.amazon.amazonvideo.livingroom",
                "paramount-us" to "com.cbs.ott",
            ),
            names = mapOf(
                "bbc.iplayer.android" to "BBC iPlayer",
                "com.amazon.amazonvideo.livingroom" to "Prime Video",
                "com.cbs.ott" to "Paramount+",
            ),
            appRegions = mapOf(
                "com.cbs.ott" to listOf(AppRegion("US", name = "US", profileId = "us-1")),
            ),
        )
        val links = listOf(
            StreamingLink("iplayer", "GB", "https://www.bbc.co.uk/iplayer/episodes/m001", included = true),
            StreamingLink("prime", "GB", "https://www.amazon.co.uk/dp/SUB1", included = true),
            StreamingLink("paramount-us", "US", "https://www.paramountplus.com/shows/foo", included = true),
            // Foreign offer for an app not mapped to US should be ignored.
            StreamingLink("prime", "US", "https://www.amazon.com/dp/US1", included = true),
        )
        val extra = StreamingAvailability.watchOptions(links, watchable)
        assertEquals(listOf("bbc.iplayer.android", "com.amazon.amazonvideo.livingroom", "com.cbs.ott"), extra.map { it.packageName })

        // Existing TMDB options only knew Prime Video (buy); merge adds BBC iPlayer and US Paramount+, and upgrades Prime Video to included.
        val existing = listOf(
            WatchOption("Prime Video", "com.amazon.amazonvideo.livingroom", "GB", included = false),
        )
        val merged = StreamingAvailability.mergeWatchOptions(existing, extra, watchable)
        assertEquals(3, merged.size)
        assertTrue(merged.first { it.packageName == "com.amazon.amazonvideo.livingroom" }.included)
        assertEquals("https://www.bbc.co.uk/iplayer/episodes/m001", merged.first { it.packageName == "bbc.iplayer.android" }.directLink)
        assertEquals("us-1", merged.first { it.packageName == "com.cbs.ott" }.profileId)

        // Subscription-only offers on plan-gated apps (like ITVX Premium) require the plan to be selected.
        val itvxWatchable = Watchable(
            home = "GB",
            packages = mapOf("itvx" to "air.ITVMobilePlayer"),
            names = mapOf("air.ITVMobilePlayer" to "ITVX"),
        )
        val itvxSub = listOf(StreamingLink("itvx", "GB", "https://www.itv.com/watch/show/1", included = true, requiresSubscription = true))
        val itvxFree = listOf(StreamingLink("itvx", "GB", "https://www.itv.com/watch/show/2", included = true, requiresSubscription = false))
        assertEquals(emptyList<WatchOption>(), StreamingAvailability.watchOptions(itvxSub, itvxWatchable))
        assertEquals(1, StreamingAvailability.watchOptions(itvxFree, itvxWatchable).size)
        assertEquals(1, StreamingAvailability.watchOptions(itvxSub, itvxWatchable.copy(plans = setOf("itvx-premium"))).size)
    }
}
