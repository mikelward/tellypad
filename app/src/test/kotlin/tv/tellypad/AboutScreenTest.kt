package tv.tellypad

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.apps.UpdateState
import tv.tellypad.core.AvailableUpdate
import tv.tellypad.ui.AboutScreen
import tv.tellypad.ui.TellypadTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AboutScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // The real version changes with every commit, so the screenshot has a made-up one.
    @Test
    fun screenshot() = compose.capture("settings-about") { AboutScreen("123+abc1234", {}, isDebug = false, usesServer = false) }

    @Test
    fun `credits OpenLigaDB in builds that use it`() =
        compose.capture("settings-about-openligadb") { AboutScreen("123+abc1234", {}, isDebug = false, usesServer = true) }

    @Test
    fun `remote reaches Updates and Google Play rows`() {
        val clicked = mutableListOf<String>()
        val update = AvailableUpdate(200, "v200", "https://github.com/mikelward/tellypad/releases/tag/v200")
        compose.setContent {
            TellypadTheme {
                AboutScreen(
                    version = "123+abc1234",
                    onVersion = { clicked += "version" },
                    updateState = UpdateState.Available(update),
                    isDebug = true,
                    onUpdateAction = { clicked += "update" },
                    onOpenPlayStore = { clicked += "play" },
                    onGetTellyport = { clicked += "tellyport" },
                    onChecksForUpdates = { clicked += "automatic" },
                    onBugReport = { clicked += "report" },
                )
            }
        }
        compose.onNodeWithText("Version").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Updates").assertIsFocused()
        compose.onNodeWithText("Install v200").assertExists()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Check for updates automatically").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Google Play").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Get Tellyport").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Send bug report").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("update", "automatic", "play", "tellyport", "report"), clicked)
    }
}
