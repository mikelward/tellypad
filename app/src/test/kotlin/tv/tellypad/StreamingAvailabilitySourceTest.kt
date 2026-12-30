package tv.tellypad

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.tellypad.data.KeyCheckResult
import tv.tellypad.data.KeyRefusedException
import tv.tellypad.data.StreamingAvailabilitySource
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class StreamingAvailabilitySourceTest {
    @Test
    fun `fetches and caches deep links by TMDB ID and handles verification statuses`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val requested = mutableListOf<String>()
        var mode = "ok"
        val source = object : StreamingAvailabilitySource("valid-key", dispatcher) {
            override fun fetch(address: String): String? {
                requested += address
                return when (mode) {
                    "refused" -> throw KeyRefusedException()
                    "quota" -> throw QuotaExceededException()
                    "error" -> throw IOException("offline")
                    "404" -> null
                    else -> if (address.endsWith("/genres")) {
                        "[]"
                    } else {
                        """{"streamingOptions":{"gb":[{"service":{"id":"iplayer"},"type":"free","link":"https://www.bbc.co.uk/iplayer/episodes/m001"}]}}"""
                    }
                }
            }
        }

        // Key verification uses /genres without any user query.
        assertEquals(KeyCheckResult.WORKING, source.verify())
        assertEquals("https://api.movieofthenight.com/v4/genres", requested.last())

        mode = "refused"
        assertEquals(KeyCheckResult.REFUSED, source.verify())

        mode = "quota"
        assertEquals(KeyCheckResult.QUOTA_EXCEEDED, source.verify())

        mode = "error"
        assertEquals(KeyCheckResult.UNREACHABLE, source.verify())

        // Deep link lookup fetches once and caches by TMDB ID.
        mode = "ok"
        val before = requested.size
        assertEquals("https://www.bbc.co.uk/iplayer/episodes/m001", source.deepLink("tv/95396", "bbc.iplayer.android", "GB"))
        assertEquals(
            mapOf("bbc.iplayer.android" to "https://www.bbc.co.uk/iplayer/episodes/m001"),
            source.deepLinks("tv/95396", setOf("bbc.iplayer.android", "com.netflix.ninja"), "GB"),
        )
        assertEquals(before + 1, requested.size)
        assertEquals("https://api.movieofthenight.com/v4/shows/tv/95396?series_granularity=show", requested.last())

        // Invalid TMDB ID makes no network request.
        assertNull(source.deepLink("shared/foo", "bbc.iplayer.android", "GB"))
        assertEquals(before + 1, requested.size)
    }

    @Test
    fun `caches Browse catalog on disk for 24 hours, primes deep links, and falls back to stale cache on error`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cacheDir = kotlin.io.path.createTempDirectory("sa-catalog-test").toFile()
        try {
            var nowMillis = 1_700_000_000_000L
            val requested = mutableListOf<String>()
            var failNext = false
            val payload = """
                {
                  "shows": [
                    {
                      "tmdbId": "tv/95396",
                      "title": "Severance",
                      "firstAirYear": 2022,
                      "rating": 87,
                      "streamingOptions": {
                        "gb": [
                          { "service": { "id": "iplayer" }, "type": "free", "link": "https://www.bbc.co.uk/iplayer/episodes/m001" }
                        ]
                      }
                    }
                  ]
                }
            """.trimIndent()
            val source = object : StreamingAvailabilitySource("valid-key", dispatcher, cacheDir = cacheDir, now = { nowMillis }) {
                override fun fetch(address: String): String? {
                    requested += address
                    if (failNext) throw QuotaExceededException()
                    return payload
                }
            }

            // First call fetches movie and series pages separately with subscription+free filter and writes cache files.
            val first = source.catalog("iplayer", "GB")
            assertEquals(listOf("Severance"), first?.shows?.map { it.name })
            assertEquals(2, requested.size)
            assertEquals(
                listOf(
                    "https://api.movieofthenight.com/v4/shows/search/filters?country=gb&catalogs=iplayer.subscription%2Ciplayer.free&show_type=movie&order_by=popularity_1week&order_direction=desc&series_granularity=show",
                    "https://api.movieofthenight.com/v4/shows/search/filters?country=gb&catalogs=iplayer.subscription%2Ciplayer.free&show_type=series&order_by=popularity_1week&order_direction=desc&series_granularity=show",
                ),
                requested,
            )
            // Touch cache file timestamps to match fake clock.
            cacheDir.walkTopDown().filter { it.isFile && it.extension == "json" }.forEach { it.setLastModified(nowMillis) }

            // Deep link for a catalog show in the SAME country hits the country-scoped cache (0 extra requests).
            assertEquals("https://www.bbc.co.uk/iplayer/episodes/m001", source.deepLink("tv/95396", "bbc.iplayer.android", "GB"))
            assertEquals(2, requested.size)

            // Looking up the same show in ANOTHER country does NOT get blocked by the GB-only catalog cache.
            assertNull(source.deepLink("tv/95396", "com.netflix.ninja", "US"))
            assertEquals(3, requested.size)

            // Second call within 24 hours reads both pages from disk cache with 0 network requests.
            nowMillis += 12L * 60 * 60 * 1000L
            val cached = source.catalog("iplayer", "GB")
            assertEquals(listOf("Severance"), cached?.shows?.map { it.name })
            assertEquals(3, requested.size)

            // After 24 hours, refresh fails with quota exceeded -> returns stale cached catalog.
            nowMillis += 13L * 60 * 60 * 1000L
            failNext = true
            val staleFallback = source.catalog("iplayer", "GB")
            assertEquals(listOf("Severance"), staleFallback?.shows?.map { it.name })
            assertEquals(5, requested.size)
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
