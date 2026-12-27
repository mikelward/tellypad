package tv.tellypad

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.apps.SearchTarget
import tv.tellypad.core.ExternalRatings
import tv.tellypad.core.OmdbResult
import tv.tellypad.core.Title
import tv.tellypad.core.TitleDetails
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem
import tv.tellypad.core.WatchOption
import tv.tellypad.data.LocalArt
import tv.tellypad.data.OmdbSource
import tv.tellypad.data.RatingsSource
import tv.tellypad.ui.Listening
import tv.tellypad.ui.SearchActions
import tv.tellypad.ui.SearchScreen
import tv.tellypad.ui.TellypadTheme
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-television-xhdpi")
class OmdbRatingsAppTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `OmdbSource caches answers by IMDb ID and handles refused keys`() = runBlocking {
        var calls = 0
        val source = object : OmdbSource(key = "testkey", dispatcher = Dispatchers.Unconfined) {
            override fun fetch(address: String): String {
                calls++
                return when {
                    "tt1375666" in address -> """{"Response":"True","imdbRating":"8.8","Metascore":"74","Ratings":[{"Source":"Rotten Tomatoes","Value":"87%"}]}"""
                    "tt0000001" in address -> """{"Response":"False","Error":"Invalid API key!"}"""
                    else -> throw IOException("offline")
                }
            }
        }

        val first = source.ratings("tt1375666")
        val second = source.ratings("tt1375666")
        assertEquals(OmdbResult.Found(ExternalRatings("8.8", "87%", "74")), first)
        assertEquals(first, second)
        assertEquals(ExternalRatings("8.8", "87%", "74"), source.cached("tt1375666"))
        assertEquals(1, calls)

        assertEquals(OmdbResult.KeyRefused, source.ratings("tt0000001"))
        assertEquals(OmdbResult.NotFound, source.ratings("tt9999999"))
        assertEquals(OmdbResult.NotFound, source.ratings("not-valid"))
    }

    @Test
    fun `OmdbSource does not follow HTTP redirects so the API key never leaves OMDb`() = runBlocking {
        val targetHits = AtomicInteger(0)
        val targetServer = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val redirectServer = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val targetThread = Thread {
            try {
                targetServer.accept().use { socket ->
                    targetHits.incrementAndGet()
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".toByteArray())
                }
            } catch (_: IOException) {
            }
        }.apply { start() }
        val redirectThread = Thread {
            try {
                redirectServer.accept().use { socket ->
                    val location = "http://127.0.0.1:${targetServer.localPort}/steal"
                    val response = "HTTP/1.1 302 Found\r\nLocation: $location\r\nContent-Length: 0\r\n\r\n"
                    socket.getOutputStream().write(response.toByteArray())
                }
            } catch (_: IOException) {
            }
        }.apply { start() }

        try {
            val source = OmdbSource(
                key = "secret-omdb-key",
                dispatcher = Dispatchers.IO,
                baseUrl = "http://127.0.0.1:${redirectServer.localPort}/",
            )
            assertEquals(OmdbResult.NotFound, source.ratings("tt1375666"))
            assertEquals(0, targetHits.get())
        } finally {
            redirectServer.close()
            targetServer.close()
            redirectThread.join(1_000)
            targetThread.join(1_000)
        }
    }

    @Test
    fun `OmdbSource tells a used-up key from a wrong one, though both are a 401`() = runBlocking {
        suspend fun answer(body: String): OmdbResult {
            val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                val bytes = body.encodeToByteArray()
                exchange.sendResponseHeaders(401, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            return try {
                OmdbSource(key = "k", baseUrl = "http://127.0.0.1:${server.address.port}/").ratings("tt1375666")
            } finally {
                server.stop(0)
            }
        }
        assertEquals(OmdbResult.LimitReached, answer("""{"Response":"False","Error":"Request limit reached!"}"""))
        assertEquals(OmdbResult.KeyRefused, answer("""{"Response":"False","Error":"Invalid API key!"}"""))
        assertEquals(OmdbResult.KeyRefused, answer("<html>"))
    }

    @Test
    fun `SearchScreen lazily loads and displays OMDb ratings when a title card is focused`() {
        val requested = mutableListOf<String>()
        val source = object : RatingsSource {
            override suspend fun ratings(imdbId: String): OmdbResult {
                requested += imdbId
                return OmdbResult.Found(ExternalRatings(imdb = "8.8", rottenTomatoes = "87%", metacritic = "74"))
            }
        }
        val app = ApplicationProvider.getApplicationContext<TellypadApp>()
        val inception = FoundTitle(
            Title("movie/27205", "Inception", year = "2010", score = 8.4, details = TitleDetails(imdbId = "tt1375666")),
            age = "12A",
            options = listOf(WatchOption("Netflix", "com.netflix.ninja", "GB", included = true)),
        )
        val results = SearchResults(
            query = "Inception",
            titles = listOf(inception),
            exact = resultKey(inception),
            best = resultKey(inception),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalArt provides app.art) {
                    SearchScreen(
                        query = "Inception",
                        results = results,
                        listening = Listening.NO,
                        searchesTitles = true,
                        settingNames = emptyMap(),
                        appNames = mapOf("com.netflix.ninja" to "Netflix"),
                        actions = NoOpSearchActions,
                        ratingsSource = source,
                    )
                }
            }
        }
        compose.waitForIdle()
        // Before focusing the title card, OMDb is not queried.
        assertEquals(emptyList<String>(), requested)

        // Move focus from keyboard up to the Inception title card.
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.onNodeWithContentDescription("Inception", substring = true).assertIsFocused()
        compose.onNodeWithText("IMDb 8.8 · Rotten Tomatoes 87% · Metacritic 74").assertIsDisplayed()
        assertEquals(listOf("tt1375666"), requested)
        compose.captureNow("search-omdb-ratings")
    }

    @Test
    fun `SearchScreen surfaces OMDb key refused message when key is rejected`() {
        showRefusal(OmdbResult.KeyRefused)
        compose.onNodeWithText("OMDb didn't accept your key").assertIsDisplayed()
    }

    @Test
    fun `SearchScreen says when OMDb's daily limit is reached`() {
        showRefusal(OmdbResult.LimitReached)
        compose.onNodeWithText("OMDb's daily limit was reached").assertIsDisplayed()
        compose.captureNow("search-omdb-limit")
    }

    private fun showRefusal(result: OmdbResult) {
        val source = object : RatingsSource {
            override suspend fun ratings(imdbId: String): OmdbResult = result
        }
        val app = ApplicationProvider.getApplicationContext<TellypadApp>()
        val inception = FoundTitle(
            Title("movie/27205", "Inception", details = TitleDetails(imdbId = "tt1375666")),
            age = "12A",
            options = listOf(WatchOption("Netflix", "com.netflix.ninja", "GB", included = true)),
        )
        val results = SearchResults(
            query = "Inception",
            titles = listOf(inception),
            exact = resultKey(inception),
            best = resultKey(inception),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalArt provides app.art) {
                    SearchScreen(
                        query = "Inception",
                        results = results,
                        listening = Listening.NO,
                        searchesTitles = true,
                        settingNames = emptyMap(),
                        appNames = mapOf("com.netflix.ninja" to "Netflix"),
                        actions = NoOpSearchActions,
                        ratingsSource = source,
                    )
                }
            }
        }
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
    }

    @Test
    fun `SearchScreen clears previous title ratings while the next title lookup is pending`() {
        val gate = kotlinx.coroutines.CompletableDeferred<OmdbResult>()
        val source = object : RatingsSource {
            override suspend fun ratings(imdbId: String): OmdbResult = when (imdbId) {
                "tt1375666" -> OmdbResult.Found(ExternalRatings(imdb = "8.8", rottenTomatoes = "87%"))
                else -> gate.await()
            }
        }
        val app = ApplicationProvider.getApplicationContext<TellypadApp>()
        val first = FoundTitle(
            Title("movie/27205", "Inception", details = TitleDetails(imdbId = "tt1375666")),
            age = "12A",
            options = listOf(WatchOption("Netflix", "com.netflix.ninja", "GB", included = true)),
        )
        val second = FoundTitle(
            Title("movie/157336", "Interstellar", details = TitleDetails(imdbId = "tt0816692")),
            age = "12A",
            options = listOf(WatchOption("Netflix", "com.netflix.ninja", "GB", included = true)),
        )
        val results = SearchResults(
            query = "In",
            titles = listOf(first, second),
            exact = resultKey(first),
            best = resultKey(first),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalArt provides app.art) {
                    SearchScreen(
                        query = "In",
                        results = results,
                        listening = Listening.NO,
                        searchesTitles = true,
                        settingNames = emptyMap(),
                        appNames = mapOf("com.netflix.ninja" to "Netflix"),
                        actions = NoOpSearchActions,
                        ratingsSource = source,
                    )
                }
            }
        }
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.onNodeWithText("IMDb 8.8 · Rotten Tomatoes 87%").assertIsDisplayed()

        // Move focus to Interstellar while its lookup is still suspended: Inception's scores must disappear immediately.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithContentDescription("Interstellar", substring = true).assertIsFocused()
        compose.onNodeWithText("IMDb 8.8 · Rotten Tomatoes 87%").assertDoesNotExist()

        // Once Interstellar's lookup completes, its scores appear.
        gate.complete(OmdbResult.Found(ExternalRatings(imdb = "8.7", metacritic = "74")))
        compose.waitForIdle()
        compose.onNodeWithText("IMDb 8.7 · Metacritic 74").assertIsDisplayed()
    }

    private object NoOpSearchActions : SearchActions {
        override fun type(text: String) {}
        override fun delete() {}
        override fun listen() {}
        override fun stopListening() {}
        override fun open(app: TvApp) {}
        override fun open(setting: TvSetting) {}
        override fun resume(item: WatchItem) {}
        override fun watch(title: Title, option: WatchOption) {}
        override fun searchIn(target: SearchTarget, title: Title?) {}
        override fun close() {}
    }
}
