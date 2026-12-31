package tv.tellypad

import android.net.Uri
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.tellypad.apps.homeCountry
import tv.tellypad.apps.watchable
import tv.tellypad.core.TvApp
import tv.tellypad.core.Watchable
import tv.tellypad.data.KeyCheckResult
import tv.tellypad.data.KeyRefusedException
import tv.tellypad.data.TmdbSource
import tv.tellypad.data.readUpTo
import java.io.IOException
import java.io.InputStream
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class TmdbSourceTest {
    private val asked = java.util.Collections.synchronizedList(mutableListOf<Uri>())
    private val authorizations = java.util.Collections.synchronizedList(mutableListOf<String?>())
    private var answer = """{"results": [{"id": 1, "title": "Bears"}]}"""

    private fun source(key: String) = object : TmdbSource(key) {
        override fun fetch(address: String, authorization: String?): String {
            asked += Uri.parse(address)
            authorizations += authorization
            return answer
        }
    }

    @Test
    fun `asks for what was typed, with either kind of key`() = runTest {
        val found = source("short").search("bears & co?")
        assertEquals(listOf("movie/1", "tv/1"), found.map { it.id }.sorted())
        assertEquals(setOf("/3/search/movie", "/3/search/tv"), asked.map { it.path }.toSet())
        assertEquals(setOf("bears & co?"), asked.map { it.getQueryParameter("query") }.toSet())
        assertEquals(setOf("short"), asked.map { it.getQueryParameter("api_key") }.toSet())
        assertTrue(authorizations.all { it == null })

        asked.clear()
        authorizations.clear()
        val token = "a".repeat(200)
        source(token).search("bears")
        assertTrue(asked.all { it.getQueryParameter("api_key") == null })
        assertTrue(authorizations.all { it == "Bearer $token" })
    }

    @Test
    fun `a token with a character that can't be sent counts as refused`() = runTest {
        for (bad in listOf("…", "\u200B", "\n")) {
            val source = source("a".repeat(100) + bad + "a".repeat(100))
            assertEquals(KeyCheckResult.REFUSED, source.verify())
            assertThrows(KeyRefusedException::class.java) { kotlinx.coroutines.runBlocking { source.search("bears") } }
        }
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `looks up where a title is once`() = runTest {
        answer = """{"watch/providers": {"results": {"GB": {"flatrate": [{"provider_name": "Netflix"}]}}}}"""
        val source = source("k")
        assertEquals(listOf("Netflix"), source.details("tv/9").offers.map { it.provider })
        source.details("tv/9")
        assertEquals("/3/tv/9", asked.single().path)
        assertEquals("watch/providers,content_ratings,external_ids", asked.single().getQueryParameter("append_to_response"))
    }

    @Test
    fun `freshDetails bypasses the details cache and updates it`() = runTest {
        answer = """{"last_episode_to_air": {"season_number": 1, "episode_number": 2, "air_date": "2026-12-10"}}"""
        val source = source("k")
        assertEquals(2, source.details("tv/9").lastEpisode?.episode)

        answer = """{"last_episode_to_air": {"season_number": 1, "episode_number": 3, "air_date": "2026-12-17"}}"""
        assertEquals(3, source.freshDetails("tv/9").lastEpisode?.episode)
        assertEquals(2, asked.size)
        // Subsequent cached details() sees the updated entry without a third request.
        assertEquals(3, source.details("tv/9").lastEpisode?.episode)
        assertEquals(2, asked.size)
    }

    @Test
    fun `discovers films and shows for a service using cached watch providers`() = runTest {
        val requests = java.util.Collections.synchronizedList(mutableListOf<Uri>())
        val src = object : TmdbSource("short") {
            override fun fetch(address: String, authorization: String?): String {
                val uri = Uri.parse(address)
                requests += uri
                return when (uri.path) {
                    "/3/watch/providers/movie", "/3/watch/providers/tv" ->
                        """{"results": [{"provider_id": 591, "provider_name": "Now TV"}, {"provider_id": 39, "provider_name": "Now TV Cinema"}]}"""
                    "/3/discover/movie" ->
                        """{"results": [{"id": 10, "title": "Dune", "release_date": "2021-10-22", "vote_average": 8.0, "vote_count": 100}]}"""
                    "/3/discover/tv" ->
                        """{"results": [{"id": 20, "name": "Succession", "first_air_date": "2018-06-03", "vote_average": 8.7, "vote_count": 200}]}"""
                    else -> """{"results": []}"""
                }
            }
        }
        val first = src.discover("now", "GB")
        assertEquals(listOf("Dune"), first.films.map { it.name })
        assertEquals(listOf("Succession"), first.shows.map { it.name })
        val movieDiscover = requests.first { it.path == "/3/discover/movie" }
        assertEquals("GB", movieDiscover.getQueryParameter("watch_region"))
        assertEquals("39|591", movieDiscover.getQueryParameter("with_watch_providers"))

        requests.clear()
        src.discover("now", "GB", sort = tv.tellypad.core.CatalogSort.NEW)
        // Watch providers are cached per country, so only /discover endpoints are called again.
        assertEquals(setOf("/3/discover/movie", "/3/discover/tv"), requests.map { it.path }.toSet())

        requests.clear()
        val horror = src.discover(
            "now",
            "GB",
            sort = tv.tellypad.core.CatalogSort.TOP_RATED,
            genre = tv.tellypad.core.CatalogGenre.HORROR,
        )
        assertEquals(listOf("/3/discover/movie"), requests.map { it.path })
        assertEquals("vote_average.desc", requests.single().getQueryParameter("sort_by"))
        assertEquals("200", requests.single().getQueryParameter("vote_count.gte"))
        assertEquals("27", requests.single().getQueryParameter("with_genres"))
        assertEquals(listOf("Dune"), horror.films.map { it.name })
        assertTrue(horror.shows.isEmpty())
    }

    @Test
    fun `asks once for the well-rated titles on every service in a country, a page at a time`() = runTest {
        val requests = java.util.Collections.synchronizedList(mutableListOf<Uri>())
        val src = object : TmdbSource("short") {
            override fun fetch(address: String, authorization: String?): String {
                val uri = Uri.parse(address)
                requests += uri
                return if (uri.path!!.startsWith("/3/watch/providers")) {
                    """{"results": [{"provider_id": 8, "provider_name": "Netflix"}, {"provider_id": 591, "provider_name": "Now TV"}, {"provider_id": 9, "provider_name": "Amazon Prime Video"}, {"provider_id": 1794, "provider_name": "Starz Amazon Channel"}, {"provider_id": 196, "provider_name": "BritBox Amazon Channel"}]}"""
                } else {
                    """{"total_pages": 27, "results": [{"id": 10, "title": "Dune", "overview": "Sand."}]}"""
                }
            }
        }
        val page = src.wellRated(setOf("netflix", "now"), "GB", emptySet(), setOf("prime-starz"), isMovie = true, page = 3)
        assertEquals(27, page.pages)
        assertEquals(listOf("movie/10" to "Sand."), page.titles.map { it.id to it.overview })
        val asked = requests.last()
        assertEquals("/3/discover/movie", asked.path)
        assertEquals("8|591", asked.getQueryParameter("with_watch_providers"))
        assertEquals("GB", asked.getQueryParameter("watch_region"))
        assertEquals("7", asked.getQueryParameter("vote_average.gte"))
        assertEquals("200", asked.getQueryParameter("vote_count.gte"))
        assertEquals("3", asked.getQueryParameter("page"))

        // A channel bought inside a service is asked about along with it.
        src.wellRated(setOf("prime"), "GB", emptySet(), setOf("prime-starz"), isMovie = true, page = 1)
        assertEquals("9|1794", requests.last().getQueryParameter("with_watch_providers"))

        requests.clear()
        assertEquals(0, src.wellRated(setOf("hulu"), "GB", emptySet(), emptySet(), isMovie = true, page = 1).pages)
        assertEquals(emptyList<Uri>(), requests)
    }

    @Test
    fun `marks partialFailure when one of movie or tv discovery fails`() = runTest {
        val src = object : TmdbSource("short") {
            override fun fetch(address: String, authorization: String?): String {
                val uri = Uri.parse(address)
                return when (uri.path) {
                    "/3/watch/providers/movie", "/3/watch/providers/tv" ->
                        """{"results": [{"provider_id": 591, "provider_name": "Now TV"}]}"""
                    "/3/discover/movie" ->
                        """{"results": [{"id": 10, "title": "Dune", "release_date": "2021-10-22"}]}"""
                    "/3/discover/tv" -> throw IOException("tv endpoint down")
                    else -> """{"results": []}"""
                }
            }
        }
        val result = src.discover("now", "GB")
        assertEquals(listOf("Dune"), result.films.map { it.name })
        assertTrue(result.shows.isEmpty())
        assertTrue(result.partialFailure)
    }

    @Test
    fun `an unreadable answer fails without quoting it`() {
        answer = "<html>secret"
        val failure = assertThrows(IOException::class.java) { runTest { source("k").search("bears") } }
        assertFalse(failure.stackTraceToString().contains("secret"))
    }

    @Test
    fun `an answer that never ends is given up on`() {
        val endless = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int) = len
        }
        assertThrows(IOException::class.java) { endless.readUpTo(100_000) }
        assertEquals(3, byteArrayOf(1, 2, 3).inputStream().readUpTo(3).size)
    }

    @Test
    fun `services are the installed ones the user kept`() {
        val apps = listOf(TvApp("com.netflix.ninja", "Netflix"), TvApp("com.disney.disneyplus", "Disney+"), TvApp("com.plexapp.android", "Plex"))
        assertEquals(
            Watchable("GB", mapOf("netflix" to "com.netflix.ninja"), mapOf("com.netflix.ninja" to "Netflix"), appOrder = listOf("com.netflix.ninja")),
            watchable(apps, setOf("disney"), "GB"),
        )
    }

    @Test
    fun `the TV's country is where its clock is, or else its language's`() {
        assertEquals("GB", homeCountry("Europe/London", Locale.US))
        assertEquals("AU", homeCountry("Etc/UTC", Locale.forLanguageTag("en-AU")))
        assertEquals("US", homeCountry("nonsense", Locale.ENGLISH))
    }

    @Test
    fun `watchable includes sports-only apps like Kayo Sports and ESPN`() {
        val w = watchable(
            listOf(
                TvApp("au.com.kayosports.tv", "Kayo Sports"),
                TvApp("com.espn.score_center", "ESPN"),
            ),
            notMine = emptySet(),
            home = "AU",
        )
        assertEquals("au.com.kayosports.tv", w.packages["kayo"])
        assertEquals("com.espn.score_center", w.packages["espn"])
    }
}
