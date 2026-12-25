package tv.tellypad

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.ui.BugReportScreen
import tv.tellypad.ui.PhonePage
import tv.tellypad.ui.QrCodeEncoder

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BugReportScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `shows where to get the report, and OK leaves`() {
        val url = "http://192.0.2.10:48123/AbCdEf123456"
        var done = 0
        compose.capture("bug-report") { BugReportScreen(PhonePage.Showing(url, QrCodeEncoder.encode(url), vpnOn = false)) { done++ } }
        compose.onNodeWithContentDescription("QR code to open the bug report").assertIsDisplayed()
        compose.onNodeWithText("Done").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, done)
    }

    @Test
    fun `says what to do without a home network`() {
        compose.capture("bug-report-unavailable") { BugReportScreen(PhonePage.Unavailable) {} }
        compose.onNodeWithText("Connect this TV to Wi-Fi or Ethernet, then try again.").assertIsDisplayed()
        compose.onNodeWithText("Done").assertIsFocused()
    }
}
