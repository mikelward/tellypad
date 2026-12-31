package tv.tellypad

import android.content.Intent
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.AndroidComposeTestRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.compose.ui.test.onNodeWithText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import tv.tellypad.core.PickKind
import tv.tellypad.core.WatchLater
import tv.tellypad.core.YouTubeVideo

@RunWith(RobolectricTestRunner::class)
class PickActivityTest {
    @get:Rule val compose = AndroidComposeTestRule(
        ActivityScenarioRule<PickActivity>(PickActivity.intent(ApplicationProvider.getApplicationContext(), PickKind.VIDEO)),
    ) { rule ->
        lateinit var activity: PickActivity
        rule.scenario.onActivity { activity = it }
        activity
    }

    private val app get() = compose.activity.application as TellypadApp

    private fun waitForText(text: String) = compose.waitFor { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `with nothing to pick, tries again, then opens and puts back what it finds`() {
        waitForText("Couldn't find anything to pick")
        app.home.watchLater(WatchLater.from(YouTubeVideo("aqz-KE-bpKQ", "Big Buck Bunny", "Blender", null)))
        runBlocking { app.home.state.first { it.watchLater.isNotEmpty() } }
        compose.waitFor { app.home.home.value?.later.orEmpty().isNotEmpty() }
        compose.onNodeWithText("Try again").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        waitForText("Big Buck Bunny")
        compose.onNodeWithText("Watch").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        var started: Intent? = null
        compose.waitFor { shadowOf(compose.activity.application).nextStartedActivity?.let { started = it } != null }
        assertEquals("aqz-KE-bpKQ", started!!.data!!.getQueryParameter("v"))

        waitForText("Remove from Watch later")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        runBlocking { app.home.state.first { it.watchLater.isEmpty() } }
        waitForText("Watch later")
        compose.onNodeWithText("Watch later").assertIsFocused()
    }
}
