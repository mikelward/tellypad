package tv.tellypad

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OpenUpdateTest {
    @get:Rule
    val compose = AndroidComposeTestRule<ActivityScenarioRule<SettingsActivity>, SettingsActivity>(
        activityRule = ActivityScenarioRule(SettingsActivity.updateIntent(ApplicationProvider.getApplicationContext())),
        activityProvider = { rule ->
            var activity: SettingsActivity? = null
            rule.scenario.onActivity { activity = it }
            checkNotNull(activity)
        },
    )

    @Test
    fun `opens on the update, can turn off checking, and Back returns to Home`() {
        val app = compose.activity.application as TellypadApp
        compose.onNodeWithText("Updates").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { !app.home.state.first().checksForUpdates } }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertTrue(compose.activity.isFinishing)
    }
}
