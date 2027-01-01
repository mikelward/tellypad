package tv.tellypad

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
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
    fun `setup checklist walks through permissions, recovery hint, Transfer settings, and Done`() {
        compose.waitForIdle()
        compose.onNodeWithText("Welcome to Tellypad").assertIsDisplayed()
        compose.onNodeWithText("Allow permissions").assertIsFocused()
        compose.captureNow("settings-setup")

        // Pressing OK on Home button opens accessibility explanation; Declining returns to Setup (not Main).
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Home button opens Tellypad").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Continue").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Welcome to Tellypad").assertIsDisplayed()

        // Continuing to Accessibility and returning with the service still off explains what's missing.
        val app = ApplicationProvider.getApplicationContext<Application>()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Continue").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { shadowOf(app).peekNextStartedActivity() != null }
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        val expectedHint = if (BuildConfig.FROM_GITHUB) {
            "Android may block it"
        } else {
            "Tellypad isn't on in Accessibility yet"
        }
        compose.waitFor { compose.onAllNodes(hasText(expectedHint, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(expectedHint, substring = true).assertIsDisplayed()

        // Recreating the activity (e.g. after returning from a permission screen) stays in Setup.
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        compose.onNodeWithText("Welcome to Tellypad").assertIsDisplayed()

        // Move down to Transfer settings, open it, and verify Done returns to Setup (not Main).
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 14)
        compose.onNodeWithText("Copy settings to another TV").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Done").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Copy settings to another TV").assertIsFocused()

        // Move down to Done and press OK to finish.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Done").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(compose.activity.isFinishing)
    }
}
