package tv.tellypad

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.core.AudioDevice
import tv.tellypad.core.HomeApps
import tv.tellypad.core.PairedAudioDevice
import tv.tellypad.core.TvApp
import tv.tellypad.core.WatchItem
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.HomeActions
import tv.tellypad.ui.HomeScreen
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.TellypadTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-xhdpi")
class PairedAudioAppTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `audio button opens paired Bluetooth devices menu when paired audio devices are known`() {
        val app = ApplicationProvider.getApplicationContext<TellypadApp>()
        var openedAudio = 0
        val home = HomeState(
            watching = emptyList(),
            apps = HomeApps(dock = listOf(TvApp("com.netflix.ninja", "Netflix")), others = emptyList()),
        )
        val connected = AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", 85)
        val paired = listOf(
            PairedAudioDevice("WH-1000XM5", connected = true, batteryPercent = 85),
            PairedAudioDevice("AirPods Pro", connected = false),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides app.appArt, LocalArt provides app.art) {
                    HomeScreen(
                        home = home,
                        audio = connected,
                        time = "21:00",
                        actions = object : NoOpHomeActions() {
                            override fun openAudio() { openedAudio++ }
                        },
                        pairedAudio = paired,
                    )
                }
            }
        }
        // Move from dock up to top bar (mic button), then right twice (Search -> Headphones).
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.onNodeWithText("WH-1000XM5 · 85%").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)

        compose.onNodeWithText("WH-1000XM5 · Connected · 85%").assertIsDisplayed()
        compose.onNodeWithText("AirPods Pro").assertIsDisplayed()
        compose.onNodeWithText("Bluetooth settings").assertIsDisplayed().assertIsFocused()
        compose.captureNow("home-audio-menu")

        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, openedAudio)
    }

    @Test
    fun `audio button opens Bluetooth settings directly when no paired audio devices are known`() {
        val app = ApplicationProvider.getApplicationContext<TellypadApp>()
        var openedAudio = 0
        val home = HomeState(
            watching = emptyList(),
            apps = HomeApps(dock = listOf(TvApp("com.netflix.ninja", "Netflix")), others = emptyList()),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides app.appArt, LocalArt provides app.art) {
                    HomeScreen(
                        home = home,
                        audio = null,
                        time = "21:00",
                        actions = object : NoOpHomeActions() {
                            override fun openAudio() { openedAudio++ }
                        },
                        pairedAudio = emptyList(),
                    )
                }
            }
        }
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.onNodeWithContentDescription("Headphones").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, openedAudio)
    }

    private open class NoOpHomeActions : HomeActions {
        override fun openSearch() {}
        override fun openVoiceSearch() {}
        override fun openAudio() {}
        override fun openSettings() {}
        override fun openTvSettings() {}
        override fun open(app: TvApp) {}
        override fun openAppInfo(app: TvApp) {}
        override fun openPlayStore(app: TvApp) {}
        override fun resume(item: WatchItem) {}
        override fun hide(item: WatchItem) {}
        override fun addToDock(app: TvApp) {}
        override fun removeFromDock(app: TvApp) {}
        override fun moveInDock(app: TvApp, by: Int) {}
    }
}
