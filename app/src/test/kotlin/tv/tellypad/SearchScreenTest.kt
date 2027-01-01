package tv.tellypad

import android.graphics.Color
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.apps.SearchTarget
import tv.tellypad.core.Title
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem
import tv.tellypad.core.WatchOption
import tv.tellypad.data.ArtLoader
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.AppArt
import tv.tellypad.ui.AppArtLoader
import tv.tellypad.ui.Listening
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.SearchActions
import tv.tellypad.ui.SearchScreen
import tv.tellypad.ui.TellypadTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val found = SearchResults(
        "pa",
        listOf(TvApp("p1", "Paramount+"), TvApp("p2", "Pandora")),
        listOf(TvSetting.PAIR),
        listOf(WatchItem("p1", "Paper Boats", 600_000, 6_000_000)),
        searchIn = listOf("Play Store", "YouTube", "Netflix", "Google TV").map { SearchTarget(it, it) },
    )
    private var query by mutableStateOf("pa")
    private var results by mutableStateOf(found)
    private var listening by mutableStateOf(Listening.NO)
    private val did = mutableListOf<String>()

    private val actions = object : SearchActions {
        override fun type(text: String) { did += text }
        override fun delete() { did += "delete" }
        override fun edit(text: String) {
            did += "edit $text"
            query = text
        }
        override fun listen() { did += "listen" }
        override fun stopListening() {
            did += "stop"
            listening = Listening.NO
        }
        override fun open(app: TvApp) { did += app.label }
        override fun open(setting: TvSetting) { did += setting.name }
        override fun resume(item: WatchItem) { did += item.title }
        override fun watch(title: Title, option: WatchOption) { did += "${title.name} on ${option.serviceName}" }
        override fun searchIn(target: SearchTarget, title: Title?) { did += "in ${target.label}" + title?.let { " for ${it.name}" }.orEmpty() }
        override fun close() { did += "close" }
        override suspend fun opensDirectly(title: Title, options: List<WatchOption>) = directly(options)
    }
    private var directly: suspend (List<WatchOption>) -> Set<WatchOption> = { emptySet() }

    private fun show(fontScale: Float = 1f) {
        val art = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(packageName: String) = AppArt(banner(if (packageName == "p1") 210f else 20f), isBanner = packageName == "p1")
        }
        val pictures = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(address: String) = banner(address.toFloat())
        }
        compose.setContent {
            TellypadTheme {
                val density = androidx.compose.ui.unit.Density(LocalDensity.current.density, fontScale)
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures, LocalDensity provides density) {
                    SearchScreen(query, results, listening, true, mapOf(TvSetting.PAIR to "Pair new headphones"), mapOf("p1" to "Paramount+"), actions)
                }
            }
        }
    }

    private fun banner(hue: Float) = createBitmap(320, 180).apply { eraseColor(Color.HSVToColor(floatArrayOf(hue, 0.7f, 0.5f))) }.asImageBitmap()

    private fun title(id: Int, name: String, vararg options: WatchOption) = FoundTitle(Title("movie/$id", name, "2019", art = "${id * 50}", score = 8.2), "15", options.toList())
    private val hulu = WatchOption("Hulu", "hulu", "US", true)
    private val prime = WatchOption("Prime Video", "prime", "GB", false)
    private val films = found.copy(
        apps = emptyList(),
        settings = emptyList(),
        watching = emptyList(),
        titles = listOf(title(1, "The Kitchen", hulu, prime), title(2, "Kitchen Bears", prime), title(3, "Not Here")),
    )

    private fun assertKey(label: String) = compose.onNodeWithText(label).assertIsFocused()
    private fun assertResult(label: String) = compose.onNodeWithContentDescription(label).assertIsFocused()

    private val searchText get() = compose.onNode(hasSetTextAction())
    private fun isSelected(label: String) = compose.onAllNodes(hasText(label) and isFocused()).fetchSemanticsNodes().isNotEmpty()
    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun keyboardShown(): Boolean {
        compose.waitForIdle()
        return shadowOf(compose.activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible
    }

    /** Tells the page that the phone's keyboard has come or gone, which only a real one does. */
    private fun phoneKeyboard(shown: Boolean) {
        compose.waitForIdle()
        compose.runOnUiThread {
            val ime = WindowInsetsCompat.Type.ime()
            val insets = WindowInsetsCompat.Builder().setInsets(ime, Insets.of(0, 0, 0, if (shown) 500 else 0)).setVisible(ime, shown).build()
            compose.activity.window.decorView.dispatchApplyWindowInsets(insets.toWindowInsets())
        }
        compose.waitForIdle()
    }

    @Test
    fun screenshotTyping() {
        show()
        compose.captureNow("search-typing")
    }

    @Test
    fun screenshotVoice() {
        listening = Listening.HEARD
        show()
        compose.captureNow("search-voice")
    }

    @Test
    fun `types with the remote`() {
        show()
        assertKey("g")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("g", "h", " "), did)
        assertKey("Space")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a phone types with its own keyboard, which swiping the results puts away`() {
        show()
        compose.captureNow("phone-search")
        compose.onNodeWithText("Space").assertDoesNotExist()
        searchText.assertIsFocused()
        assertTrue(keyboardShown())
        searchText.performTextInput("r")
        compose.waitForIdle()
        assertEquals(listOf("edit par"), did)
        compose.onNodeWithContentDescription("Pandora").performTouchInput { swipeUp() }
        compose.waitForIdle()
        searchText.assertIsNotFocused()
        assertFalse(keyboardShown())
        compose.onNodeWithText("Search in").assertExists()
        searchText.performClick()
        searchText.assertIsFocused()
        assertTrue(keyboardShown())
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `on a phone, Back hides the keyboard, then leaves`() {
        show()
        phoneKeyboard(shown = true)
        compose.onNodeWithText("Search in").assertDoesNotExist()
        phoneKeyboard(shown = false)
        compose.onNodeWithText("Search in").assertExists()
        back()
        assertEquals(listOf("close"), did)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `on a phone, the mic listens, and what's heard replaces what was typed`() {
        show()
        compose.onNodeWithContentDescription("Search by voice").performClick()
        assertEquals(listOf("listen"), did)
        query = ""
        listening = Listening.YES
        compose.waitForIdle()
        searchText.assertIsNotFocused()
        query = "pandora"
        compose.waitForIdle()
        searchText.assertTextEquals("pandora")
        back()
        assertEquals(listOf("listen", "stop"), did)
        searchText.assertIsFocused()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `results on their way don't undo what's being typed`() {
        show()
        searchText.performTextInput("r")
        // An earlier search, turning up late.
        query = "pa"
        compose.waitForIdle()
        searchText.assertTextEquals("par")
        assertEquals(listOf("edit par"), did)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `the phone keyboard's search button goes to the best result`() {
        show()
        searchText.performImeAction()
        assertResult("Paramount+")
    }

    @Test
    fun `the TV's own keyboard can be used instead, and Back returns to Tellypad's`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertKey("Use TV keyboard")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Space").assertDoesNotExist()
        searchText.assertIsFocused()
        assertTrue(keyboardShown())
        compose.captureNow("search-tv-keyboard")
        searchText.performTextInput("é")
        compose.waitForIdle()
        assertEquals(listOf("edit paé"), did)
        back()
        assertKey("g")
        compose.onNodeWithText("paé").assertExists()
        back()
        assertEquals(listOf("edit paé", "close"), did)
    }

    @Test
    fun `down from the TV's keyboard goes to the results, and Back returns to it`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Search in").assertExists()
        searchText.assertDoesNotExist()
        back()
        searchText.assertIsFocused()
    }

    @Test
    fun `holding Delete clears the search`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        while (!isSelected("Delete")) compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("delete", "edit "), did)
        assertKey("Delete")
    }

    @Test
    fun `Left and Right go around the ends of every row`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        for ((first, last) in listOf("q" to "p", "a" to "l", "z" to "Delete", "123" to "Use TV keyboard")) {
            while (!isSelected(first)) compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
            compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
            assertKey(last)
            compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
            assertKey(first)
            compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        assertKey("123")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        for ((first, last) in listOf("/" to "Delete", "-" to "+", "1" to "0")) {
            compose.press(KeyEvent.KEYCODE_DPAD_UP)
            while (!isSelected(first)) compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
            compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
            assertKey(last)
            compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
            assertKey(first)
        }
    }

    @Test
    fun `switches to numbers and back, staying on the switch`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertKey("123")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertKey("abc")
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("2", did.single())
    }

    @Test
    fun `the best result is up from anywhere on the top row, and Back brings the keyboard back`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 4)
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        assertResult("Paramount+")
        compose.onNodeWithText("Space").assertDoesNotExist()
        compose.onNodeWithText("Search in").assertExists()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Space").assertExists()
        compose.press(KeyEvent.KEYCODE_BACK)
        assertEquals(listOf("close"), did)
    }

    @Test
    fun `something said goes straight to the best result, once its results are in`() {
        listening = Listening.YES
        query = ""
        results = SearchResults()
        show()
        compose.onNodeWithText("Space").assertDoesNotExist()
        query = "pa"
        listening = Listening.HEARD
        compose.waitForIdle()
        results = found
        compose.waitForIdle()
        assertResult("Paramount+")
        // Later results don't take the selection back.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        results = found.copy(settings = emptyList())
        compose.waitForIdle()
        assertResult("Pandora")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("Pandora"), did)
    }

    private val hulk = SearchResults(
        "hulk",
        listOf(TvApp("p2", "Hulu")),
        titles = listOf(title(1, "The Incredible Hulk"), title(2, "Hulk", prime)),
        exact = "movie/2",
        best = "movie/2",
    )
    private val hulkLabel = "Hulk, Prime Video, 2019, 15, rated 8.2 out of 10"

    @Test
    fun `something said waits for films, then goes to the exact match in any section`() {
        query = "hulk"
        listening = Listening.HEARD
        results = hulk.copy(titles = emptyList(), searching = true, exact = null, best = "p2")
        show()
        compose.onNodeWithContentDescription("Hulu").assertIsNotFocused()
        results = hulk
        compose.waitForIdle()
        assertResult(hulkLabel)
    }

    @Test
    fun `an exact match doesn't wait for films`() {
        listening = Listening.HEARD
        results = found.copy(searching = true, exact = "p2", best = "p2")
        show()
        assertResult("Pandora")
    }

    @Test
    fun `slow films don't hold up something said for long, or take the selection back`() {
        query = "hulk"
        listening = Listening.HEARD
        results = hulk.copy(titles = emptyList(), searching = true, exact = null, best = "p2")
        show()
        compose.mainClock.advanceTimeBy(2_500)
        compose.waitForIdle()
        assertResult("Hulu")
        results = hulk
        compose.waitForIdle()
        assertResult("Hulu")
    }

    @Test
    fun `moving into the results while films are looked for keeps the selection`() {
        query = "hulk"
        listening = Listening.YES
        results = hulk.copy(titles = emptyList(), searching = true, exact = null, best = "p2")
        show()
        listening = Listening.HEARD
        compose.waitForIdle()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertResult("Hulu")
        results = hulk
        compose.waitForIdle()
        assertResult("Hulu")
    }

    @Test
    fun `Back while films are looked for keeps the keyboard`() {
        query = "hulk"
        listening = Listening.YES
        results = hulk.copy(titles = emptyList(), searching = true, exact = null, best = "p2")
        show()
        listening = Listening.HEARD
        compose.waitForIdle()
        compose.press(KeyEvent.KEYCODE_BACK)
        assertKey("g")
        results = hulk
        compose.mainClock.advanceTimeBy(2_500)
        compose.waitForIdle()
        assertKey("g")
    }

    @Test
    fun `up from the keyboard goes to the exact match`() {
        query = "hulk"
        results = hulk
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        assertResult(hulkLabel)
    }

    @Test
    fun screenshotExactFilm() {
        query = "hulk"
        results = hulk
        listening = Listening.HEARD
        show()
        compose.captureNow("search-exact-film")
    }

    @Test
    fun `Back while listening stops it and goes back to typing`() {
        listening = Listening.YES
        show()
        compose.press(KeyEvent.KEYCODE_BACK)
        assertEquals(listOf("stop"), did)
        assertKey("g")
    }

    @Test
    fun `a menu opened early fills in once it's known where to watch`() {
        val early = title(1, "The Kitchen").copy(locating = true)
        results = films.copy(titles = listOf(early))
        listening = Listening.HEARD
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Finding where to watch…").assertIsFocused()
        results = films
        compose.waitForIdle()
        compose.onNodeWithText("Finding where to watch…").assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("The Kitchen on Hulu"), did)
    }

    @Test
    fun `nothing heard goes back to typing`() {
        listening = Listening.YES
        query = ""
        results = SearchResults()
        show()
        compose.onNodeWithText("Listening…").assertExists()
        listening = Listening.NOTHING_HEARD
        compose.waitForIdle()
        compose.onNodeWithText("Didn't catch that").assertExists()
        assertKey("g")
    }

    @Test
    fun `with nothing found, offers other apps above the keyboard`() {
        results = SearchResults("pa", searchIn = found.searchIn)
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("in Play Store"), did)
    }

    @Test
    fun `the search box listens`() {
        results = SearchResults()
        query = ""
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("listen"), did)
    }

    @Test
    fun `losing the selected result selects the first one left`() {
        listening = Listening.HEARD
        show()
        listening = Listening.NO
        compose.waitForIdle()
        results = SearchResults("pa", listOf(TvApp("p2", "Pandora")))
        compose.waitForIdle()
        assertResult("Pandora")
    }

    @Test
    fun screenshotTitles() {
        query = "kitchen"
        results = films.copy(query = "kitchen")
        listening = Listening.HEARD
        show()
        compose.captureNow("search-films")
    }

    @Test
    fun `says what the selected title is about and how long it is, holding still what's below`() {
        fun about(found: FoundTitle, overview: String?, minutes: Int?) =
            found.copy(title = found.title.copy(overview = overview, details = tv.tellypad.core.TitleDetails(runtimeMinutes = minutes)))
        val kitchen = "Over one long night in a restaurant kitchen, a new cook, a waiter with a secret and an owner about to lose everything find out what they would do for each other."
        val show = title(2, "Kitchen Bears", prime).let { it.copy(title = it.title.copy(id = "tv/2")) }
        results = films.copy(
            query = "kitchen",
            titles = listOf(about(films.titles[0], kitchen, 135), about(show, "Bears learn to cook.", 60), title(3, "Not Here")),
        )
        query = "kitchen"
        show()
        compose.onNodeWithText(kitchen).assertDoesNotExist()

        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.onNodeWithText(kitchen).assertIsDisplayed()
        compose.onNodeWithText("2 hr 15 min").assertIsDisplayed()
        val below = compose.onNodeWithText("Netflix").getBoundsInRoot()
        compose.captureNow("search-about")

        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Bears learn to cook.").assertIsDisplayed()
        compose.onNodeWithText("1 hr per episode").assertIsDisplayed()
        compose.onNodeWithText(kitchen).assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Bears learn to cook.").assertDoesNotExist()
        assertEquals(below, compose.onNodeWithText("Netflix").getBoundsInRoot())
    }

    @Test
    fun `with larger text, what's below what a title is about still holds still`() {
        val long = "A cook, a waiter and an owner find out what they would do for each other. ".repeat(6).trim()
        val about = films.titles[0].let { it.copy(title = it.title.copy(overview = long, details = tv.tellypad.core.TitleDetails(runtimeMinutes = 135))) }
        results = films.copy(query = "kitchen", titles = listOf(about, title(3, "Not Here")))
        query = "kitchen"
        show(fontScale = 1.3f)
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.onNodeWithText(long).assertIsDisplayed()
        val below = compose.onNodeWithText("Netflix").getBoundsInRoot()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText(long).assertDoesNotExist()
        assertEquals(below, compose.onNodeWithText("Netflix").getBoundsInRoot())
    }

    @Test
    fun screenshotTitleMenu() {
        results = films
        listening = Listening.HEARD
        show()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.captureNow("search-film-menu")
    }

    @Test
    fun `OK opens the best service, and holding it offers the others`() {
        results = films
        listening = Listening.HEARD
        show()
        assertResult("The Kitchen, Hulu, 2019, 15, rated 8.2 out of 10")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Rent or buy on Prime Video").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("The Kitchen on Hulu", "The Kitchen on Prime Video"), did)
        assertResult("The Kitchen, Hulu, 2019, 15, rated 8.2 out of 10")
    }

    @Test
    fun `the menu puts services that open the film itself before ones that search for it`() {
        val links = CompletableDeferred<Set<WatchOption>>()
        directly = { links.await() }
        val mubi = WatchOption("MUBI", "mubi", "GB", true)
        results = films.copy(titles = listOf(title(1, "The Kitchen").copy(locating = true)))
        listening = Listening.HEARD
        show()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        results = films.copy(titles = listOf(title(1, "The Kitchen", hulu, mubi, prime)))
        compose.waitForIdle()
        // Nothing to pick until each is in its place.
        compose.onNodeWithText("Finding where to watch…").assertIsFocused()
        compose.onNodeWithText("MUBI").assertDoesNotExist()
        links.complete(setOf(mubi))
        compose.waitForIdle()
        compose.onNodeWithText("Opens it directly").assertIsDisplayed()
        compose.onNodeWithText("Searches for it").assertIsDisplayed()
        compose.onNodeWithText("MUBI").assertIsFocused()
        compose.captureNow("search-film-menu-links")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("The Kitchen on Hulu"), did)
    }

    private val rentals = films.copy(titles = listOf(title(1, "The Kitchen", prime, WatchOption("Apple TV", "apple", "GB", false)), title(2, "Kitchen Bears", prime)))

    @Test
    fun screenshotRentOrBuy() {
        results = rentals
        listening = Listening.HEARD
        show()
        compose.captureNow("search-rent-or-buy")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.captureNow("search-rent-or-buy-menu")
    }

    @Test
    fun `OK asks where to rent or buy when several services only do that, and opens the only one straight away`() {
        results = rentals
        listening = Listening.HEARD
        show()
        assertResult("The Kitchen, Rent or buy, 2019, 15, rated 8.2 out of 10")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(emptyList<String>(), did)
        compose.onNodeWithText("Rent or buy on Prime Video").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("The Kitchen on Apple TV"), did)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertResult("Kitchen Bears, Prime Video, 2019, 15, rated 8.2 out of 10")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Kitchen Bears on Prime Video", did.last())
    }

    @Test
    fun `OK opens the best region when only one service rents it, in more than one`() {
        val home = prime.copy(regionName = "London")
        results = films.copy(titles = listOf(title(1, "The Kitchen", home, prime.copy(country = "US", regionName = "Boston"))))
        listening = Listening.HEARD
        show()
        assertResult("The Kitchen, Prime Video · London, 2019, 15, rated 8.2 out of 10")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("The Kitchen on Prime Video"), did)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Boston", substring = true).assertIsFocused()
    }

    @Test
    fun `title card shows service and year together and keeps year visible when service is long`() {
        val longService = WatchOption("Paramount+ with Showtime", "com.cbs.ott", "US", true, regionName = "San Francisco")
        val withServiceAndYear = FoundTitle(
            Title("movie/1", "How the Grinch Stole Christmas", "2000", null, 6.8),
            age = null,
            options = listOf(longService),
        )
        val yearOnly = FoundTitle(
            Title("movie/2", "Halloween Is Grinch Night", "1977", null, 6.5),
            age = null,
            options = emptyList(),
        )
        val serviceOnly = FoundTitle(
            Title("movie/3", "Mystery Special", null, null, null),
            age = null,
            options = listOf(WatchOption("Netflix", "com.netflix.ninja", "GB", true)),
        )
        results = found.copy(
            apps = emptyList(),
            settings = emptyList(),
            watching = emptyList(),
            searchIn = emptyList(),
            titles = listOf(withServiceAndYear, yearOnly, serviceOnly),
        )
        listening = Listening.HEARD
        show()

        compose.onNodeWithText("Paramount+ with Showtime · 🇺🇸").assertIsDisplayed()
        compose.onNodeWithText(" · 2000").assertIsDisplayed()
        compose.onNodeWithText("1977").assertIsDisplayed()
        compose.onNodeWithText("Netflix").assertIsDisplayed()
        assertResult("How the Grinch Stole Christmas, Paramount+ with Showtime · San Francisco, 2000, rated 6.8 out of 10")
    }

    @Test
    fun `recent films, ongoing shows, and YouTube videos show day and month instead of year`() {
        val today = java.time.LocalDate.of(2026, 12, 25)
        val recentFilmDate = java.time.LocalDate.of(2026, 12, 15)
        val recentEpisodeDate = java.time.LocalDate.of(2026, 11, 18)
        val recentVideoDate = java.time.LocalDate.of(2026, 12, 23)
        val locale = java.util.Locale.getDefault()
        val expectedFilmDate = tv.tellypad.ui.formatRecentDate(recentFilmDate, locale)
        val expectedEpisodeDate = tv.tellypad.ui.formatRecentDate(recentEpisodeDate, locale)
        val expectedVideoDate = tv.tellypad.ui.formatRecentDate(recentVideoDate, locale)

        val recentFilm = FoundTitle(
            Title("movie/1", "New Release", "2026", art = "50", releaseDate = recentFilmDate.toString()),
            age = null,
            options = listOf(WatchOption("Netflix", "com.netflix.ninja", "GB", true)),
        )
        val ongoingShow = FoundTitle(
            Title(
                id = "tv/2",
                name = "Weekly Series",
                year = "2016",
                art = "120",
                releaseDate = "2016-07-15",
                details = tv.tellypad.core.TitleDetails(lastAirDate = recentEpisodeDate.toString()),
            ),
            age = null,
            options = listOf(WatchOption("Apple TV", "com.apple.atve.androidtv.appletv", "GB", true)),
        )
        val recentVideo = tv.tellypad.core.YouTubeVideo(
            id = "vid12345678",
            title = "Match Highlights",
            channel = "Premier League",
            thumbnail = "210",
            publishedAt = recentVideoDate.toString(),
        )
        results = found.copy(
            apps = emptyList(),
            settings = emptyList(),
            watching = emptyList(),
            searchIn = emptyList(),
            titles = listOf(recentFilm, ongoingShow),
            youtubeVideos = listOf(recentVideo),
        )
        listening = Listening.HEARD
        val openedVideos = mutableListOf<String>()
        val art = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(packageName: String) = AppArt(banner(210f), isBanner = true)
        }
        val pictures = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(address: String) = banner(address.toFloat())
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(
                    LocalAppArt provides art,
                    LocalArt provides pictures,
                    tv.tellypad.ui.LocalToday provides { today },
                ) {
                    SearchScreen(
                        query,
                        results,
                        listening,
                        true,
                        emptyMap(),
                        emptyMap(),
                        object : SearchActions by actions {
                            override fun open(video: tv.tellypad.core.YouTubeVideo) {
                                openedVideos += video.id
                            }
                        },
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(" · $expectedFilmDate").assertIsDisplayed()
        compose.onNodeWithText(" · $expectedEpisodeDate").assertIsDisplayed()
        compose.onNodeWithText(" · $expectedVideoDate").assertIsDisplayed()
        compose.captureNow("search-recent-dates")

        assertResult("New Release, Netflix, $expectedFilmDate")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertResult("Weekly Series, Apple TV, $expectedEpisodeDate")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertResult("Match Highlights, Premier League, $expectedVideoDate")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("Weekly Series on Apple TV"), did)
        assertEquals(listOf("vid12345678"), openedVideos)
    }

    @Test
    fun `a film that's nowhere offers to look for it in other apps`() {
        results = films
        listening = Listening.HEARD
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        assertResult("Not Here, 2019, 15, rated 8.2 out of 10")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("in YouTube for Not Here"), did)
    }

    @Test
    fun `waits for films and shows before offering other apps`() {
        listening = Listening.HEARD
        results = SearchResults("pa", searching = true, searchIn = found.searchIn)
        show()
        compose.onNodeWithText("Search in").assertDoesNotExist()
        results = films
        compose.waitForIdle()
        assertResult("The Kitchen, Hulu, 2019, 15, rated 8.2 out of 10")
        compose.onNodeWithText("Search in").assertExists()
    }

    @Test
    fun `says when films and shows can't be reached`() {
        results = found.copy(problem = TitleProblem.UNREACHABLE)
        show()
        compose.onNodeWithText("Can't reach TMDB right now").assertExists()
    }

    @Test
    fun `holding OK on a multi-region film lets you choose a region and forwards its profileId`() {
        val picked = mutableListOf<WatchOption>()
        val london = WatchOption("Netflix", "com.netflix.ninja", "GB", true, regionName = "London", profileId = "ldn")
        val newYork = WatchOption("Netflix", "com.netflix.ninja", "US", true, regionName = "New York", profileId = "ny")
        results = found.copy(
            apps = emptyList(),
            settings = emptyList(),
            watching = emptyList(),
            titles = listOf(title(1, "Global Film", london, newYork)),
        )
        listening = Listening.HEARD
        val art = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(packageName: String) = AppArt(banner(210f), isBanner = true)
        }
        val pictures = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(address: String) = banner(address.toFloat())
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    SearchScreen(
                        query,
                        results,
                        listening,
                        true,
                        emptyMap(),
                        emptyMap(),
                        object : SearchActions by actions {
                            override fun watch(title: Title, option: WatchOption) { picked += option }
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNode(androidx.compose.ui.test.hasText("Netflix · 🇬🇧 London") and androidx.compose.ui.test.hasClickAction()).assertIsFocused()
        compose.onNodeWithText("Netflix · 🇺🇸 New York").assertExists()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Netflix · 🇺🇸 New York").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("ny"), picked.map { it.profileId })
    }

    @Test
    fun `says when personal media server refuses the token`() {
        results = found.copy(libraryProblem = LibraryProblem.TOKEN_REFUSED)
        show()
        compose.onNodeWithText("Your media server didn't accept your token. Check Plex, Jellyfin or Emby in Tellypad settings.").assertExists()
    }

    @Test
    fun `library-first card keeps focus and open menu when TMDB enriches it`() {
        val installed = mapOf(tv.tellypad.core.MediaServerKind.JELLYFIN.packageName to "Jellyfin")
        val jellyfinItem = tv.tellypad.core.LibraryItem("abc", "Dune", "2021", tv.tellypad.core.MediaServerKind.JELLYFIN)
        val shown = tv.tellypad.core.PersonalLibrary.merge(listOf(jellyfinItem), emptyList(), installed)
        val initial = shown.map { FoundTitle(it.title, it.age, it.options, it.locating) }
        query = "dune"
        listening = Listening.HEARD
        results = SearchResults(query = "dune", titles = initial, best = initial.first().title.id)
        show()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Dune", substring = true).assertIsFocused()

        // Open the service-choice menu before TMDB arrives.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNode(androidx.compose.ui.test.hasText("Jellyfin") and androidx.compose.ui.test.hasClickAction()).assertIsFocused()

        // TMDB arrives later and enriches the same card while keeping its jellyfin/abc identity.
        val tmdbDune = tv.tellypad.core.PersonalLibrary.MergedTitle(
            Title("movie/438631", "Dune", "2021"),
            age = "12A",
            options = listOf(WatchOption("HBO Max", "com.wbd.stream", "US", true)),
            locating = false,
        )
        val merged = tv.tellypad.core.PersonalLibrary.merge(listOf(jellyfinItem), listOf(tmdbDune), installed)
        val enriched = tv.tellypad.core.PersonalLibrary.holdStill(shown, merged, keepOrder = true)
            .map { FoundTitle(it.title, it.age, it.options, it.locating) }
        results = SearchResults(query = "dune", titles = enriched, best = enriched.first().title.id)
        compose.waitForIdle()
        // The already-open menu finds the enriched result under its original jellyfin/abc ID.
        compose.onNodeWithText("HBO Max").assertExists()

        // Closing the menu returns focus to the card, and another enrichment keeps focus on it.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithContentDescription("Dune", substring = true).assertIsFocused()
        results = SearchResults(
            query = "dune",
            titles = enriched.map { it.copy(age = "PG-13") },
            best = enriched.first().title.id,
        )
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Dune", substring = true).assertIsFocused()
    }

    @Test
    fun `something part-watched says which app it opens in`() {
        listening = Listening.HEARD
        show()
        compose.onNodeWithText("Paramount+ · 1 hr 30 min left").assertExists()
    }

    @Test
    fun `Hold OK on a TV show offers Follow and Unfollow, not on a movie`() {
        val showTitle = FoundTitle(Title("tv/100088", "The Last of Us", "2023", art = "155", score = 8.6), "15", listOf(hulu))
        val movieTitle = title(1, "The Kitchen", hulu)
        var followed by mutableStateOf(emptySet<String>())
        val toggled = mutableListOf<String>()
        val customActions = object : SearchActions {
            override fun type(text: String) {}
            override fun delete() {}
            override fun listen() {}
            override fun stopListening() {}
            override fun open(app: TvApp) {}
            override fun open(setting: TvSetting) {}
            override fun resume(item: WatchItem) {}
            override fun watch(title: Title, option: WatchOption) {}
            override fun toggleFollow(found: FoundTitle) {
                toggled += found.title.id
                followed = if (found.title.id in followed) followed - found.title.id else followed + found.title.id
            }
            override fun searchIn(target: SearchTarget, title: Title?) {}
            override fun close() {}
        }
        val art = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(packageName: String) = AppArt(banner(210f), isBanner = true)
        }
        val pictures = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(address: String) = banner(address.toFloat())
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    SearchScreen(
                        query = "last",
                        results = SearchResults(query = "last", titles = listOf(showTitle, movieTitle), best = showTitle.title.id),
                        listening = Listening.HEARD,
                        searchesTitles = true,
                        settingNames = emptyMap(),
                        appNames = emptyMap(),
                        actions = customActions,
                        followedIds = followed,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Follow").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("tv/100088"), toggled)

        // Holding OK again now offers Unfollow.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Unfollow").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_BACK)

        // Moving to the movie offers neither Follow nor Unfollow.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Follow").assertDoesNotExist()
        compose.onNodeWithText("Unfollow").assertDoesNotExist()
    }

    @Test
    fun `More in YouTube row reveals low-view videos and moves focus to the first revealed card`() {
        val popular = tv.tellypad.core.YouTubeVideo(
            id = "pop12345678",
            title = "Blue Planet",
            channel = "BBC Earth",
            thumbnail = "190",
            viewCount = 500_000L,
        )
        val lowView = tv.tellypad.core.YouTubeVideo(
            id = "low12345678",
            title = "Blue Planet Clip",
            channel = "Small Channel",
            thumbnail = "40",
            viewCount = 120L,
        )
        val opened = mutableListOf<String>()
        val art = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(packageName: String) = AppArt(banner(210f), isBanner = true)
        }
        val pictures = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(address: String) = banner(address.toFloat())
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    SearchScreen(
                        query = "blue planet",
                        results = SearchResults(
                            query = "blue planet",
                            youtubeVideos = listOf(popular),
                            moreYouTubeVideos = listOf(lowView),
                            best = resultKey(popular),
                        ),
                        listening = Listening.HEARD,
                        searchesTitles = true,
                        settingNames = emptyMap(),
                        appNames = emptyMap(),
                        actions = object : SearchActions by actions {
                            override fun open(video: tv.tellypad.core.YouTubeVideo) {
                                opened += video.id
                            }
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("More").assertIsDisplayed()
        compose.onNodeWithText("Blue Planet Clip").assertDoesNotExist()
        compose.captureNow("search-youtube-more")

        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        compose.onNodeWithText("More").assertDoesNotExist()
        compose.onNodeWithText("Blue Planet Clip").assertIsDisplayed()
        assertResult("Blue Planet Clip, Small Channel")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("low12345678"), opened)
    }

    @Test
    fun `where to watch menu merges extra watch options and opens selected service with OK`() {
        val show = title(95396, "Severance")
        val iplayer = WatchOption("BBC iPlayer", "bbc.iplayer.android", "GB", included = true, directLink = "https://www.bbc.co.uk/iplayer/episodes/m001")
        val art = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(packageName: String) = AppArt(banner(210f), isBanner = true)
        }
        val pictures = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(address: String) = banner(address.toFloat())
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    SearchScreen(
                        query = "severance",
                        results = SearchResults(
                            query = "severance",
                            titles = listOf(show),
                            best = resultKey(show),
                        ),
                        listening = Listening.HEARD,
                        searchesTitles = true,
                        settingNames = emptyMap(),
                        appNames = emptyMap(),
                        actions = object : SearchActions by actions {
                            override suspend fun extraWatchOptions(title: Title, existing: List<WatchOption>) = existing + iplayer
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        // Open the Where to watch menu with OK (since TMDB had no options).
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        compose.onNodeWithText("BBC iPlayer").assertIsDisplayed().assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("Severance on BBC iPlayer"), did)
    }

    @Test
    fun `holding OK saves a film or a YouTube video for later, and takes it out again`() {
        val film = title(438631, "Dune")
        val video = tv.tellypad.core.YouTubeVideo("abcdefghijk", "Dune explained", "Film Channel", null)
        var saved by mutableStateOf(emptySet<String>())
        val art = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(packageName: String) = AppArt(banner(210f), isBanner = true)
        }
        val pictures = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(address: String) = banner(address.toFloat())
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    SearchScreen(
                        query = "dune",
                        results = SearchResults(query = "dune", titles = listOf(film), youtubeVideos = listOf(video), best = resultKey(film)),
                        listening = Listening.HEARD,
                        searchesTitles = true,
                        settingNames = emptyMap(),
                        appNames = emptyMap(),
                        actions = object : SearchActions by actions {
                            override fun watchLater(item: tv.tellypad.core.LaterItem) { saved = saved + item.key }
                            override fun removeFromWatchLater(key: String) { saved = saved - key }
                        },
                        laterKeys = saved,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(setOf("title:movie/438631"), saved)

        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(setOf("title:movie/438631", "video:abcdefghijk"), saved)
        assertResult("Dune explained, Film Channel")
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Remove from Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(setOf("title:movie/438631"), saved)
    }
}
