package tv.tellypad

import android.graphics.Color
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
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
import tv.tellypad.core.AudioDevice
import tv.tellypad.core.Home
import tv.tellypad.core.HomeApps
import tv.tellypad.core.TvApp
import tv.tellypad.ui.AppArt
import tv.tellypad.ui.AppArtLoader
import tv.tellypad.ui.HomeActions
import tv.tellypad.ui.HomeScreen
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.TellypadTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val dockNames = listOf("YouTube", "Netflix", "BBC iPlayer", "Prime Video", "Disney+", "Apple TV", "Hulu")
    private val otherNames = listOf("Plex", "Spotify", "HBO Max", "ITVX", "Channel 4", "ABC iview", "Paramount+", "Paramount+ (US)", "9Now", "Twitch", "VLC", "Tellyport")
    private var home by mutableStateOf<HomeApps?>(HomeApps(dockNames.map { TvApp(it, it) }, otherNames.map { TvApp(it, it) }))
    private var homePresses by mutableIntStateOf(0)
    private val did = mutableListOf<String>()

    private val actions = object : HomeActions {
        override fun open(app: TvApp) { did += "open ${app.label}" }
        override fun openTvSettings() { did += "TV settings" }
        override fun openAudio() { did += "audio" }
        override fun openAppInfo(app: TvApp) { did += "info ${app.label}" }
        override fun addToDock(app: TvApp) { did += "add ${app.label}" }
        override fun removeFromDock(app: TvApp) {
            home = home!!.let { HomeApps(it.dock - app, listOf(app) + it.others) }
        }
        override fun moveInDock(app: TvApp, by: Int) {
            val dock = home!!.dock.map { it.packageName }
            home = home!!.copy(dock = Home.moveInDock(dock, dock.toSet(), app.packageName, by).map { TvApp(it, it) })
        }
    }

    /** Made-up banners for all but the last two, which have only an icon or nothing at all. */
    private val art = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
        override suspend fun load(packageName: String): AppArt? {
            if (packageName == "Tellyport") return null
            val banner = packageName != "VLC"
            val color = Color.HSVToColor(floatArrayOf((packageName.hashCode() and 0xffff) % 360f, 0.7f, 0.5f))
            val bitmap = if (banner) createBitmap(320, 180) else createBitmap(96, 96)
            return AppArt(bitmap.apply { eraseColor(color) }.asImageBitmap(), banner)
        }
    }

    private fun show(audio: AudioDevice? = null) {
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art) { HomeScreen(home, audio, "20:14", actions, homePresses) }
            }
        }
        compose.waitForIdle()
    }

    private fun assertSelected(app: String) = compose.onNodeWithContentDescription(app).assertIsFocused()

    @Test
    fun screenshot() {
        show(AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5"))
        compose.captureNow("home")
    }

    @Test
    fun `menu screenshot`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.captureNow("home-app-menu")
    }

    @Test
    fun `the first app in the dock is selected to begin with, and OK opens it`() {
        show()
        assertSelected("YouTube")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("open YouTube"), did)
    }

    @Test
    fun `the arrows reach the apps, the settings and the top bar`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Plex")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("9Now")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 4)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("TV settings", "audio"), did)
    }

    @Test
    fun `selecting something off the screen scrolls it into view`() {
        home = home!!.copy(others = (1..60).map { TvApp("app$it", "App $it") })
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 7)
        compose.onNodeWithContentDescription("App 49").assertIsFocused()
        compose.onNodeWithContentDescription("App 49").assertIsDisplayed()
    }

    @Test
    fun `Home and Back go to the top`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        homePresses++
        compose.waitForIdle()
        assertSelected("YouTube")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_BACK)
        assertSelected("YouTube")
    }

    @Test
    fun `holding OK opens the menu without opening the app or picking from the menu`() {
        show()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(emptyList<String>(), did)
        compose.onNodeWithText("Move right").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithText("Move right").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        assertSelected("YouTube")
    }

    @Test
    fun `moving an app along the dock keeps it selected`() {
        show()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Netflix", home!!.dock.first().label)
        assertSelected("YouTube")
    }

    @Test
    fun `removing an app from the dock keeps it selected among the apps`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Netflix", home!!.others.first().label)
        assertSelected("Netflix")
    }

    @Test
    fun `apps out of the dock can be added to it, or looked up`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("add Plex", "info Plex"), did)
    }

    @Test
    fun `something is selected even with no apps`() {
        home = HomeApps(emptyList(), emptyList())
        show()
        assertSelected("TV settings")
    }

    @Test
    fun `the selected app stays selected when the order changes`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        home = home!!.copy(others = home!!.others.reversed())
        compose.waitForIdle()
        assertSelected("Plex")
    }

    @Test
    fun `an app being removed leaves something selected`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        home = home!!.copy(others = home!!.others.drop(1))
        compose.waitForIdle()
        assertSelected("Spotify")
    }
}
