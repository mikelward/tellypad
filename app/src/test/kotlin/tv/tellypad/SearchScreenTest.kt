package tv.tellypad

import android.graphics.Color
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.apps.SearchTarget
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem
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
        listOf("Play Store", "YouTube", "Netflix", "Google TV").map { SearchTarget(it, it) },
    )
    private var query by mutableStateOf("pa")
    private var results by mutableStateOf(found)
    private var listening by mutableStateOf(Listening.NO)
    private val did = mutableListOf<String>()

    private val actions = object : SearchActions {
        override fun type(text: String) { did += text }
        override fun delete() { did += "delete" }
        override fun listen() { did += "listen" }
        override fun open(app: TvApp) { did += app.label }
        override fun open(setting: TvSetting) { did += setting.name }
        override fun resume(item: WatchItem) { did += item.title }
        override fun searchIn(target: SearchTarget) { did += "in ${target.label}" }
        override fun close() { did += "close" }
    }

    private fun show() {
        val art = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(packageName: String) = AppArt(banner(if (packageName == "p1") 210f else 20f), isBanner = packageName == "p1")
        }
        val pictures = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(address: String) = null
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    SearchScreen(query, results, listening, mapOf(TvSetting.PAIR to "Pair new headphones"), mapOf("p1" to "Paramount+"), actions)
                }
            }
        }
    }

    private fun banner(hue: Float) = createBitmap(320, 180).apply { eraseColor(Color.HSVToColor(floatArrayOf(hue, 0.7f, 0.5f))) }.asImageBitmap()

    private fun assertKey(label: String) = compose.onNodeWithText(label).assertIsFocused()
    private fun assertResult(label: String) = compose.onNodeWithContentDescription(label).assertIsFocused()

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
    fun `switches to numbers and back, staying on the switch`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        repeat(3) { compose.press(KeyEvent.KEYCODE_DPAD_LEFT) }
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
}
