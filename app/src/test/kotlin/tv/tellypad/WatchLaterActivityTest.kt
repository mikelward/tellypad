package tv.tellypad

import android.content.Intent
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import tv.tellypad.core.HomeSection
import tv.tellypad.core.Title
import tv.tellypad.core.WatchLater
import tv.tellypad.core.YouTubeVideo

@RunWith(RobolectricTestRunner::class)
class WatchLaterActivityTest {
    private val app = ApplicationProvider.getApplicationContext<TellypadApp>()
    private val video = WatchLater.from(YouTubeVideo("aqz-KE-bpKQ", "Big Buck Bunny", "Blender", null))

    /** Before the page opens, as it closes when there's nothing in it. */
    @get:Rule(order = 0) val saved = object : ExternalResource() {
        override fun before() {
            app.home.watchLater(video)
            app.home.watchLater(WatchLater.from(Title("tv/9", "Dark"), null))
            runBlocking { app.home.state.first { it.watchLater.size == 2 } }
        }
    }

    @get:Rule(order = 1) val compose = AndroidComposeTestRule(
        ActivityScenarioRule<WatchLaterActivity>(WatchLaterActivity.intent(app, HomeSection.VIDEOS)),
    ) { rule ->
        lateinit var activity: WatchLaterActivity
        rule.scenario.onActivity { activity = it }
        activity
    }

    @Test
    fun `opens what's saved of one kind, and goes back once there's none left`() {
        compose.waitFor { compose.onAllNodes(hasContentDescription("Big Buck Bunny", substring = true) and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Videos").assertExists()
        compose.onNodeWithText("Dark").assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        var started: Intent? = null
        compose.waitFor { shadowOf(app).nextStartedActivity?.let { started = it } != null }
        assertEquals("aqz-KE-bpKQ", started!!.data!!.getQueryParameter("v"))

        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Remove from Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { compose.activity.isFinishing }
    }
}
