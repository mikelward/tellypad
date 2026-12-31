package tv.tellypad

import android.graphics.Color
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.core.LaterItem
import tv.tellypad.core.Pick
import tv.tellypad.core.PickKind
import tv.tellypad.core.PickSource
import tv.tellypad.data.ArtLoader
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.AppArtLoader
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.PickActions
import tv.tellypad.ui.PickScreen

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PickScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val did = mutableListOf<String>()
    private var state by mutableStateOf(PickUiState())
    private var laterKeys by mutableStateOf(emptySet<String>())

    private val actions = object : PickActions {
        override fun watch(pick: Pick) { did += "watch ${pick.item.title}" }
        override fun roll() { did += "roll" }
        override fun shorter() { did += "shorter" }
        override fun setLater(pick: Pick, later: Boolean) { did += "later $later" }
        override fun openSettings() { did += "settings" }
    }

    private val dune = Pick(
        LaterItem("title:movie/1", "Dune: Part Two", art = "32", packageName = "n", regionCountry = "GB", regionName = "London", regionIcon = "🇬🇧", tmdbId = "movie/1"),
        PickSource.WATCH_LATER,
        PickKind.MOVIE,
        year = "2024",
    )
    private val described = dune.copy(
        minutes = 166,
        overview = "Paul Atreides unites with the Fremen while seeking revenge against the conspirators who destroyed his family. " +
            "Facing a choice between the love of his life and the fate of the universe, he tries to prevent a terrible future only he can see.",
    )

    private fun show(name: String) {
        val art = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun loadLarge(address: String) =
                createBitmap(320, 180).apply { eraseColor(Color.HSVToColor(floatArrayOf(address.toFloat(), 0.55f, 0.45f))) }.asImageBitmap()
        }
        compose.capture(name) {
            CompositionLocalProvider(LocalArt provides art, LocalAppArt provides AppArtLoader(ApplicationProvider.getApplicationContext())) {
                PickScreen(state, actions, laterKeys)
            }
        }
    }

    private fun assertSelected(button: String) = compose.onNodeWithText(button).assertIsFocused()

    @Test
    fun `each button does what it says, and stays selected for the next pick`() {
        state = PickUiState(described, "Netflix", looking = false)
        show("pick")
        compose.onNodeWithText("From Watch later").assertIsDisplayed()
        compose.onNodeWithText("From TMDB and JustWatch").assertIsDisplayed()
        compose.onNodeWithText("Netflix 🇬🇧 · 2024 · 2 hr 46 min").assertIsDisplayed()
        assertSelected("Watch")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        state = PickUiState(described.copy(source = PickSource.SERVICES, item = described.item.copy(key = "b", title = "Arrival")), "Netflix", looking = false)
        compose.onNodeWithText("Arrival").assertIsDisplayed()
        compose.onNodeWithText("Well rated, and on your services").assertIsDisplayed()
        assertSelected("Roll again")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        laterKeys = setOf("b")
        assertSelected("Remove from Watch later")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelected("Something shorter")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("watch Dune: Part Two", "roll", "later true", "later false", "shorter"), did)
    }

    @Test
    fun `nothing moves as it's filled in`() {
        show("pick-looking")
        assertSelected("Watch")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(emptyList<String>(), did)
        val buttons = listOf("Watch", "Roll again", "Watch later")
        val places = buttons.map { compose.onNodeWithText(it).getUnclippedBoundsInRoot() }
        for (next in listOf(PickUiState(dune, "Netflix", looking = false), PickUiState(described, "Netflix", looking = false), PickUiState(described, "Netflix", notice = PickNotice.NOTHING_SHORTER))) {
            state = next
            compose.waitForIdle()
            assertEquals(places, buttons.map { compose.onNodeWithText(it).getUnclippedBoundsInRoot() })
        }
        assertSelected("Watch")
    }

    @Test
    fun `Something shorter is only there when it's known how long it is`() {
        state = PickUiState(dune, "Netflix", looking = false)
        show("pick-no-details")
        compose.onNodeWithText("Something shorter").assertDoesNotExist()
        state = PickUiState(described, "Netflix", looking = false, notice = PickNotice.NOTHING_SHORTER)
        compose.onNodeWithText("Something shorter").assertIsDisplayed()
        compose.onNodeWithText("Couldn't find anything shorter").assertIsDisplayed()
    }

    @Test
    fun `says why there's nothing, and what to do about it`() {
        state = PickUiState(looking = false, problem = PickProblem.UNREACHABLE)
        show("pick-unreachable")
        assertSelected("Try again")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        state = PickUiState(looking = false, problem = PickProblem.KEY_REFUSED)
        assertSelected("Tellypad settings")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("roll", "settings"), did)
        state = PickUiState(looking = true)
        assertSelected("Watch")
    }
}
