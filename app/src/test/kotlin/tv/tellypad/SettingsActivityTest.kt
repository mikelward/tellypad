package tv.tellypad

import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.apps.SharedWatching

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsActivityTest {
    @get:Rule val compose = createAndroidComposeRule<SettingsActivity>()

    @Test
    fun screenshot() = compose.captureNow("settings")

    @Test
    fun `asks to see what apps share`() {
        compose.onNodeWithText("Continue watching").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val asked = shadowOf(compose.activity).nextStartedActivity
        assertEquals(listOf(SharedWatching.PERMISSION), asked.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")?.toList())
    }

    @Test
    fun `opens notification access`() {
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val app = shadowOf(compose.activity.application)
        compose.waitUntil(10_000) { app.peekNextStartedActivity() != null }
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, app.nextStartedActivity.action)
    }
}
