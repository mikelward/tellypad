package tv.tellypad

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SetupChecklistTest {
    @get:Rule
    val compose = AndroidComposeTestRule<ActivityScenarioRule<SettingsActivity>, SettingsActivity>(
        activityRule = ActivityScenarioRule(SettingsActivity.setupIntent(ApplicationProvider.getApplicationContext())),
        activityProvider = { rule ->
            var activity: SettingsActivity? = null
            rule.scenario.onActivity { activity = it }
            checkNotNull(activity)
        },
    )

    @Test
    fun `setup checklist walks through key permissions and Done closes it`() {
        compose.waitForIdle()
        compose.onNodeWithText("Set up Tellypad").assertIsDisplayed()
        compose.onNodeWithText("Home button opens Tellypad").assertIsFocused()
        compose.captureNow("settings-setup")
        // Pressing OK on Home button opens accessibility explanation; Declining returns to Setup (not Main).
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Continue").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Set up Tellypad").assertIsDisplayed()
        // Recreating the activity (e.g. after returning from a permission screen) stays in Setup.
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        compose.onNodeWithText("Set up Tellypad").assertIsDisplayed()
        // Move down to Done and press OK to finish.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 5)
        compose.onNodeWithText("Done").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(compose.activity.isFinishing)
    }
}
