package tv.tellypad

import android.graphics.Color
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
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
import tv.tellypad.core.Guide
import tv.tellypad.core.GuideChannel
import tv.tellypad.core.GuideProgram
import tv.tellypad.core.LiveChannel
import tv.tellypad.data.ArtLoader
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.GuideActions
import tv.tellypad.ui.GuideMessage
import tv.tellypad.ui.GuideScreen
import tv.tellypad.ui.MenuItem
import tv.tellypad.ui.TellypadTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuideScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val min = 60_000L

    /** 20:00, on a day that starts at zero. */
    private val eight = 20 * 60 * min

    private fun program(title: String, from: Int, until: Int, description: String? = null, art: String? = null) =
        GuideProgram(title, eight + from * min, eight + until * min, description, art)

    private fun channel(id: Long, number: String?, name: String, app: String?, vararg programs: GuideProgram) =
        GuideChannel(LiveChannel(id, number, name, app), programs.toList())

    private val lineup = listOf(
        channel(
            1, "101", "BBC One", "tuner",
            program("The Harbour", 0, 30, "Nell finds the missing boat, and someone who'd rather she hadn't. The storm closes the only road out of town.", art = "210"),
            program("Kitchen Rivals", 30, 90),
            program("News at Ten", 90, 150),
        ),
        channel(2, "102", "BBC Two", "tuner", program("Gardens of the North", -30, 60), program("Quiz Hour", 60, 120)),
        channel(3, "103", "ITV1", "tuner", program("Coast Road", 0, 60), program("The Long Shift", 60, 120)),
        channel(4, "104", "Channel 4", "tuner", program("Sold in a Day", -15, 45), program("Grand Sheds", 45, 105)),
        channel(5, "105", "5", "tuner"),
        channel(6, "200", "Pluto Sci-Fi", "pluto", program("Star Harbor", -45, 15), program("Moonbase", 15, 75), program("Rocket Repair", 75, 135)),
        channel(7, null, "ABC 7", "newyork", program("Morning Show", 0, 120)),
        channel(8, "301", "Movies", "pluto", program("The Last Ferry", -60, 60)),
        channel(9, "302", "Movies 2", "pluto", program("Two Trains", -60, 60)),
    )

    private var channels by mutableStateOf(lineup)
    private var now by mutableLongStateOf(eight + 14 * min)
    private var cameUpAt by mutableLongStateOf(eight + 14 * min)
    private var top by mutableStateOf(emptyList<String>())
    private val did = mutableListOf<String>()

    private val actions = object : GuideActions {
        override fun watch(channel: LiveChannel) { did += "watch ${channel.name}" }
        override fun setAtTop(channel: GuideChannel, top: Boolean) {
            this@GuideScreenTest.top = if (top) listOf(channel.key) else emptyList()
            channels = Guide.arrange(lineup, this@GuideScreenTest.top, emptySet())
        }
        override fun hide(channel: GuideChannel) { channels = channels - channel }
        override fun showHidden() { channels = lineup }
    }

    private val pictures = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
        override suspend fun load(address: String) =
            createBitmap(320, 180).apply { eraseColor(Color.HSVToColor(floatArrayOf(address.toFloat(), 0.6f, 0.6f))) }.asImageBitmap()
    }

    private fun time(at: Long) = "%02d:%02d".format(java.util.Locale.ROOT, at / (60 * min) % 24, at / min % 60)

    private fun show() {
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalArt provides pictures) {
                    GuideScreen(channels, cameUpAt, now, ::time, actions, mapOf("pluto" to "Pluto TV", "newyork" to "New York"), top, channels.size < lineup.size)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertSelected(cell: String) = compose.onNodeWithContentDescription(cell).assertIsFocused()

    @Test
    fun screenshot() {
        show()
        compose.captureNow("live-tv-guide")
    }

    @Test
    fun `later screenshot`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        compose.captureNow("live-tv-guide-later")
    }

    @Test
    fun `menu screenshot`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.captureNow("live-tv-guide-menu")
    }

    @Test
    fun `no channels screenshot`() {
        compose.setContent {
            TellypadTheme {
                val app = compose.activity
                GuideMessage(
                    app.getString(R.string.no_channels),
                    app.getString(R.string.no_channels_about),
                    listOf(MenuItem(app.getString(R.string.play_store)) { did += "play" }, MenuItem(app.getString(R.string.tv_settings)) { did += "settings" }),
                )
            }
        }
        compose.captureNow("live-tv-no-channels")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("play", "settings"), did)
    }

    @Test
    fun `starts on what's on now, and OK watches the channel`() {
        show()
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        compose.onNodeWithText("BBC One · 20:00–20:30 · 16 min left").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("watch BBC One"), did)
    }

    @Test
    fun `up and down stay at the same time, whatever the programs' lengths`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelected("BBC One, Kitchen Rivals, 20:30–21:30")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("BBC Two, Gardens of the North, 19:30–21:00")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        assertSelected("Channel 4, Sold in a Day, 19:45–20:45")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("5, No listings")
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 4)
        assertSelected("BBC One, Kitchen Rivals, 20:30–21:30")
        // Back to what's on is back to now, not to when it began.
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 5)
        assertSelected("Pluto Sci-Fi, Star Harbor, 19:15–20:15")
    }

    @Test
    fun `the edges hold the selection, and the guide scrolls to what's selected`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 9)
        // The last box is the rest of the day, with nothing listed.
        assertSelected("BBC One, No listings")
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelected("BBC One, News at Ten, 21:30–22:30")
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT, 9)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 20)
        compose.onNodeWithContentDescription("Movies 2, Two Trains, 19:00–21:00").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun `the minute passing leaves the selection and the guide where they were`() {
        show()
        now = eight + 40 * min
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        compose.onNodeWithText("BBC One · 20:00–20:30").assertIsDisplayed()
        // Coming back to it starts from now, on the same channel.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        cameUpAt = now
        assertSelected("ITV1, Coast Road, 20:00–21:00")
        compose.onNodeWithText("ITV1 · 20:00–21:00 · 20 min left").assertIsDisplayed()
    }

    @Test
    fun `holding OK moves a channel to the top and back, and stays on it`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 8)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Move to top").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Movies 2", channels.first().channel.name)
        assertSelected("Movies 2, Two Trains, 19:00–21:00")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Move back").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(lineup, channels)
        compose.onNodeWithContentDescription("Movies 2, Two Trains, 19:00–21:00").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun `holding OK while looking ahead leaves the guide where it is`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        assertSelected("5, No listings")
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        assertSelected("5, No listings")
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        assertSelected("Channel 4, Grand Sheds, 20:45–21:45")
    }

    @Test
    fun `hiding a channel selects the one that takes its place, and hidden ones can come back`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Hide channel").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertSelected("ITV1, Coast Road, 20:00–21:00")
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithText("Show hidden channels").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(lineup, channels)
        assertSelected("ITV1, Coast Road, 20:00–21:00")
    }

    @Test
    fun `listings that come in later don't take the selection away`() {
        channels = lineup.map { it.copy(programs = null) }
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("BBC Two")
        channels = lineup
        assertSelected("BBC Two, Gardens of the North, 19:30–21:00")
    }
}
