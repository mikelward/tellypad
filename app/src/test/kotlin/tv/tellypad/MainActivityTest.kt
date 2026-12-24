package tv.tellypad

import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class MainActivityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun `opens`() {
        compose.onNodeWithText("Tellypad").assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun screenshot() = compose.captureNow("home")

    @Test
    fun `stays out of the recent apps`() {
        assertTrue(launched()!!.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0)
    }

    private fun launched(): ActivityInfo? = compose.activity.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
        .map { it.activityInfo }
        .find { it.name == MainActivity::class.java.name }
}
