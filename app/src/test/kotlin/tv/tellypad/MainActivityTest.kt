package tv.tellypad

import android.content.Intent
import android.content.pm.ActivityInfo
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class MainActivityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun `opens on something the remote can select`() {
        compose.waitUntil(10_000) { compose.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Tellypad settings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val app = shadowOf(compose.activity.application)
        compose.waitUntil(10_000) { app.peekNextStartedActivity() != null }
        assertEquals(Settings.ACTION_SETTINGS, app.nextStartedActivity.action)
    }

    @Test
    fun `can be the TV's home app`() {
        assertNotNull(launched(Intent.CATEGORY_HOME))
    }

    @Test
    fun `stays out of the recent apps`() {
        assertTrue(launched(Intent.CATEGORY_LEANBACK_LAUNCHER)!!.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0)
    }

    private fun launched(category: String): ActivityInfo? = compose.activity.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
        .map { it.activityInfo }
        .find { it.name == MainActivity::class.java.name }
}
