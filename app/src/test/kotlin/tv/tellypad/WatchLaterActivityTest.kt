package tv.tellypad

import android.content.Intent
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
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
            runBlocking { app.home.state.first { it.watchLater.isNotEmpty() } }
        }
    }

    @get:Rule(order = 1) val compose = createAndroidComposeRule<WatchLaterActivity>()

    @Test
    fun `opens what's saved, and goes back once there's nothing left`() {
        compose.waitFor { compose.onAllNodes(hasContentDescription("Big Buck Bunny", substring = true) and isFocused()).fetchSemanticsNodes().isNotEmpty() }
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
