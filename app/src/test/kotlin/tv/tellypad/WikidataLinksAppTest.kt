package tv.tellypad

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import tv.tellypad.apps.Opener
import tv.tellypad.core.Title
import tv.tellypad.core.TitleDetails
import tv.tellypad.core.WatchOption
import tv.tellypad.data.DirectLinkSource
import tv.tellypad.data.WikidataSource
import tv.tellypad.ui.SearchScreen
import tv.tellypad.ui.TellypadTheme
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class WikidataLinksAppTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val packages = shadowOf(context.packageManager)

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() {
        shadowOf(context).checkActivities(true)
    }

    @Test
    fun `WikidataSource fetches once, caches by QID, and returns null on network error`() = runBlocking {
        var calls = 0
        val source = object : WikidataSource() {
            override fun fetch(address: String, active: AtomicReference<HttpURLConnection?>): String {
                calls++
                if (address.contains("Q999")) throw IOException("timeout")
                return """
                    {
                      "entities": {
                        "Q25188": {
                          "claims": {
                            "P1874": [
                              { "rank": "normal", "mainsnak": { "datavalue": { "value": "70131314" } } }
                            ]
                          }
                        }
                      }
                    }
                """.trimIndent()
            }
        }

        assertEquals(
            "https://www.netflix.com/title/70131314",
            source.deepLink("Q25188", "com.netflix.ninja", isMovie = true),
        )
        // Second call hits the in-memory cache.
        assertEquals(
            "https://www.netflix.com/title/70131314",
            source.deepLink("Q25188", "com.netflix.ninja", isMovie = true),
        )
        assertEquals(1, calls)

        // Unsupported package doesn't touch the network at all.
        assertNull(source.deepLink("Q12345", "com.unknown.app", isMovie = true))
        assertEquals(1, calls)

        // Network errors return null cleanly so opening falls back to in-app search.
        assertNull(source.deepLink("Q999", "com.netflix.ninja", isMovie = true))
        assertEquals(2, calls)

        // Several apps are one question, with or without an answer.
        val apps = setOf("com.netflix.ninja", "com.disney.disneyplus", "com.unknown.app")
        assertEquals(mapOf("com.netflix.ninja" to "https://www.netflix.com/title/70131314"), source.deepLinks("Q25188", apps, isMovie = true))
        assertEquals(2, calls)
        assertEquals(emptyMap<String, String>(), source.deepLinks("Q999", apps, isMovie = true))
        assertEquals(3, calls)
    }

    @Test
    fun `WikidataSource enforces total deadline on a stalled HTTP response without waiting for socket timeout`() = runBlocking {
        val netflix = ComponentName("com.netflix.ninja", "com.netflix.ninja.Main")
        packages.addActivityIfNotPresent(netflix).exported = true
        packages.addIntentFilterForActivity(
            netflix,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
            },
        )
        val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val releaseServer = CountDownLatch(1)
        val serverThread = Thread {
            try {
                server.accept().use { client ->
                    val out = client.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n{".toByteArray())
                    out.flush()
                    // Hold the socket open without sleeps; only total deadline cancellation can break this read.
                    releaseServer.await(15, TimeUnit.SECONDS)
                }
            } catch (_: Exception) {
                // Expected when client disconnects on cancellation.
            }
        }.apply { isDaemon = true; start() }
        // Socket timeout is 10s while total lookup cap is 150ms, distinguishing the total deadline.
        val source = object : WikidataSource(
            dispatcher = Dispatchers.IO,
            timeoutMillis = 150L,
            socketTimeoutMillis = 10_000,
        ) {
            override fun endpointFor(qid: String): String = "http://127.0.0.1:${server.localPort}/$qid"
        }
        try {
            val started = System.nanoTime()
            val link = source.deepLink("Q25188", "com.netflix.ninja", isMovie = true)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000L
            assertNull(link)
            assertTrue("Expected total deadline well before 10s socket timeout, took ${elapsedMs}ms", elapsedMs < 3_000L)
            assertTrue(Opener(context).openTitle("com.netflix.ninja", "Inception", link))
            assertEquals("https://www.netflix.com/search?q=Inception", shadowOf(context).nextStartedActivity.dataString)
        } finally {
            releaseServer.countDown()
            server.close()
            serverThread.interrupt()
        }
    }

    @Test
    fun `Opener openTitle opens direct deep-link when handled and falls back to searchIn otherwise`() = runTest {
        val netflix = ComponentName("com.netflix.ninja", "com.netflix.ninja.Main")
        packages.addActivityIfNotPresent(netflix).exported = true
        packages.addIntentFilterForActivity(
            netflix,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
            },
        )

        val opener = Opener(context)
        assertTrue(opener.openTitle("com.netflix.ninja", "Inception", "https://www.netflix.com/title/70131314"))
        assertEquals("https://www.netflix.com/title/70131314", shadowOf(context).nextStartedActivity.dataString)

        // When no direct link is available, falls back to Netflix search.
        assertTrue(opener.openTitle("com.netflix.ninja", "Inception", deepLinkUri = null))
        assertEquals("https://www.netflix.com/search?q=Inception", shadowOf(context).nextStartedActivity.dataString)
    }

    @Test
    fun `a link the app doesn't take isn't counted as one, or sent to it`() = runTest {
        // As BBC iPlayer's TV app is, with links of its own and not the website's.
        val iplayer = ComponentName("bbc.iplayer.android", "bbc.iplayer.android.Main")
        packages.addActivityIfNotPresent(iplayer).exported = true
        packages.addIntentFilterForActivity(
            iplayer,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("bbc")
            },
        )
        packages.addIntentFilterForActivity(iplayer, IntentFilter(Intent.ACTION_SEARCH).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        val website = "https://www.bbc.co.uk/iplayer/episodes/b006m86d"

        val opener = Opener(context)
        assertEquals(false, opener.takesLink(iplayer.packageName, website))
        assertEquals(true, opener.takesLink(iplayer.packageName, "bbc://iplayer/browse"))
        assertTrue(opener.openTitle(iplayer.packageName, "EastEnders", website))
        assertEquals(Intent.ACTION_SEARCH, shadowOf(context).nextStartedActivity.action)

        // The film's menu agrees, also about links the app shared itself.
        val activity = Robolectric.buildActivity(SearchActivity::class.java).setup().get()
        fun option(link: String) = WatchOption("BBC iPlayer", iplayer.packageName, "GB", included = true, directLink = link)
        val works = option("bbc://iplayer/browse")
        assertEquals(setOf(works), activity.opensDirectly(Title("tv/1", "EastEnders"), listOf(option(website), works)))
    }

    @Test
    fun `a film with no direct link is searched for in Apple TV, which only takes links`() = runTest {
        val apple = ComponentName("com.apple.atve.androidtv.appletv", "com.apple.atve.androidtv.appletv.Main")
        packages.addActivityIfNotPresent(apple).exported = true
        packages.addIntentFilterForActivity(
            apple,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
                addDataAuthority("tv.apple.com", null)
            },
        )

        assertTrue(Opener(context).openTitle(apple.packageName, "Paddington & Co", deepLinkUri = null))
        shadowOf(context).nextStartedActivity.run {
            assertEquals("https://tv.apple.com/search?term=Paddington%20%26%20Co", dataString)
            assertEquals(apple.packageName, `package`)
        }
    }

    @Test
    fun `repeated OK remote presses on a title while its direct link is loading only open the app once`() {
        val netflix = ComponentName("com.netflix.ninja", "com.netflix.ninja.Main")
        packages.addActivityIfNotPresent(netflix).exported = true
        packages.addIntentFilterForActivity(
            netflix,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
            },
        )
        val gate = CompletableDeferred<String?>()
        var lookups = 0
        val app = ApplicationProvider.getApplicationContext<TellypadApp>()
        val original = app.directLinks
        val field = TellypadApp::class.java.getDeclaredField("directLinks\$delegate").apply { isAccessible = true }
        field.set(app, lazyOf(object : DirectLinkSource {
            override suspend fun deepLink(wikidataId: String, packageName: String, isMovie: Boolean): String? {
                lookups++
                return gate.await()
            }
        }))
        try {
            val activity = Robolectric.buildActivity(SearchActivity::class.java).setup().get()
            val title = Title("movie/27205", "Inception", details = TitleDetails(wikidataId = "Q25188"))
            val option = WatchOption("Netflix", "com.netflix.ninja", "GB", included = true)
            val found = FoundTitle(title, age = "12", options = listOf(option))
            val results = SearchResults(
                query = "Inception",
                titles = listOf(found),
                exact = resultKey(found),
                best = resultKey(found),
            )
            compose.setContent {
                TellypadTheme {
                    androidx.compose.runtime.CompositionLocalProvider(tv.tellypad.data.LocalArt provides app.art) {
                        SearchScreen(
                            query = "Inception",
                            results = results,
                            listening = tv.tellypad.ui.Listening.NO,
                            searchesTitles = true,
                            settingNames = emptyMap(),
                            appNames = mapOf("com.netflix.ninja" to "Netflix"),
                            actions = activity,
                        )
                    }
                }
            }
            compose.waitForIdle()
            // Move focus from keyboard up to the Inception title card and press OK twice.
            compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
            compose.onNodeWithContentDescription("Inception", substring = true).assertIsFocused()
            compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
            compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
            ShadowLooper.idleMainLooper()
            assertEquals(1, lookups)

            gate.complete("https://www.netflix.com/title/70131314")
            val job = activity.openingTitle!!
            while (job.isActive) {
                ShadowLooper.idleMainLooper()
                Thread.yield()
            }
            assertEquals("https://www.netflix.com/title/70131314", shadowOf(app).nextStartedActivity.dataString)
            assertNull(shadowOf(app).nextStartedActivity)
        } finally {
            field.set(app, lazyOf(original))
        }
    }
}
