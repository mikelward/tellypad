package tv.tellypad

import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

    @Test
    fun `asks for a key to search films and shows, and keeps it`() {
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("Type or paste your TMDB key").assertIsFocused().performTextInput(" abc123 ")
        compose.onNodeWithContentDescription("Type or paste your TMDB key").performImeAction()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Added").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Search films and shows").assertIsFocused()
        val app = compose.activity.application as TellypadApp
        assertEquals("abc123", runBlocking { app.home.state.first().tmdbKey })
        // Now OK turns it off.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil(10_000) { runBlocking { !app.home.state.first().searchesTitles } }
    }

    @Test
    fun `Back leaves the key as it was`() {
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("TMDB key").assertIsFocused()
    }
}
