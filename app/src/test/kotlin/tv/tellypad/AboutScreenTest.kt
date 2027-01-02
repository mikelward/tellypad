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

    // The real version and age change with every commit and clock tick, so the screenshot uses fixed values.
    @Test
    fun screenshot() = compose.capture("settings-about") {
        AboutScreen("123+abc1234", buildAge = "2 hours ago", isDebug = false, usesServer = false)
    }

    @Test
    fun `credits OpenLigaDB in builds that use it`() =
        compose.capture("settings-about-openligadb") {
            AboutScreen("123+abc1234", buildAge = "2 hours ago", isDebug = false, usesServer = true)
        }

    @Test
    fun `remote reaches Version, automatic updates, Tellyport, and bug report rows`() {
        val clicked = mutableListOf<String>()
        val update = AvailableUpdate(200, "v200", "https://github.com/mikelward/tellypad/releases/tag/v200")
        compose.setContent {
            TellypadTheme {
                AboutScreen(
                    version = "123+abc1234",
                    buildAge = "3 days ago",
                    updateState = UpdateState.Available(update),
                    isDebug = true,
                    onUpdateAction = { clicked += "update" },
                    onGetTellyport = { clicked += "tellyport" },
                    onChecksForUpdates = { clicked += "automatic" },
                    onBugReport = { clicked += "report" },
                )
            }
        }
        compose.onNodeWithText("Version").assertIsFocused()
        compose.onNodeWithText("123+abc1234 · 3 days ago").assertExists()
        compose.onNodeWithText("Install v200").assertExists()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Check for updates automatically").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Get Tellyport").assertIsFocused()
        compose.onNodeWithText("Open streaming apps in their own country.").assertExists()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Send bug report").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("update", "automatic", "tellyport", "report"), clicked)
    }

    @Test
    fun `shows Play update action alongside current version on release builds`() {
        val update = AvailableUpdate(200, "v200", "https://github.com/mikelward/tellypad/releases/tag/v200")
        compose.setContent {
            TellypadTheme {
                AboutScreen(
                    version = "123+abc1234",
                    updateState = UpdateState.Available(update),
                    isDebug = false,
                )
            }
        }
        compose.onNodeWithText("Version").assertIsFocused()
        compose.onNodeWithText("123+abc1234").assertExists()
        compose.onNodeWithText("Update v200 on Play").assertExists()
        compose.onNodeWithText("Updates").assertDoesNotExist()
        compose.onNodeWithText("Google Play").assertDoesNotExist()
    }
}
