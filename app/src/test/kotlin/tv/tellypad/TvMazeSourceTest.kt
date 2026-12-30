package tv.tellypad

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.tellypad.core.EpisodeInfo
import tv.tellypad.data.TvMazeSource
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TvMazeSourceTest {
    @Test
    fun `follows api tvmaze com redirect and parses embedded episodes`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val requested = mutableListOf<String>()
        val source = object : TvMazeSource(dispatcher) {
            override fun fetch(url: String): HttpAnswer {
                requested += url
                return when {
                    url.contains("/lookup/shows") -> HttpAnswer(301, "", location = "https://api.tvmaze.com/shows/169")
                    url.contains("/shows/169") -> HttpAnswer(
                        200,
                        """
                        {
                          "id": 169,
                          "_embedded": {
                            "previousepisode": { "season": 2, "number": 4, "name": "Day One", "airdate": "2026-12-22" },
                            "nextepisode": { "season": 2, "number": 5, "name": "Feel Her Love", "airdate": "2026-12-29" }
                          }
                        }
                        """.trimIndent(),
                    )
                    else -> HttpAnswer(404, "")
                }
            }
        }

        val episodes = source.episodes("tt3581920")
        assertEquals(EpisodeInfo(2, 4, "Day One", "2026-12-22"), episodes?.lastEpisode)
        assertEquals(EpisodeInfo(2, 5, "Feel Her Love", "2026-12-29"), episodes?.nextEpisode)
        assertEquals(
            listOf(
                "https://api.tvmaze.com/lookup/shows?imdb=tt3581920",
                "https://api.tvmaze.com/shows/169?embed[]=previousepisode&embed[]=nextepisode",
            ),
            requested,
        )
    }

    @Test
    fun `rejects invalid IMDb IDs, foreign redirects, 404, 429, and IO errors`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var calls = 0
        val rejecting = object : TvMazeSource(dispatcher) {
            override fun fetch(url: String): HttpAnswer {
                calls++
                return HttpAnswer(301, "", location = "https://evil.example/shows/169")
            }
        }
        assertNull(rejecting.episodes("not-an-imdb-id"))
        assertEquals(0, calls)
        assertNull(rejecting.episodes("tt3581920"))
        assertEquals(1, calls)

        val rateLimited = object : TvMazeSource(dispatcher) {
            override fun fetch(url: String) = HttpAnswer(429, "")
        }
        assertNull(rateLimited.episodes("tt3581920"))

        val offline = object : TvMazeSource(dispatcher) {
            override fun fetch(url: String): HttpAnswer = throw IOException("offline")
        }
        assertNull(offline.episodes("tt3581920"))
    }
}
