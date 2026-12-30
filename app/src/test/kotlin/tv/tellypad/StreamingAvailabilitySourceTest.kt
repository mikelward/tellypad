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
}
