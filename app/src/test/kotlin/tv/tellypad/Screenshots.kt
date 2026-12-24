package tv.tellypad

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import tv.tellypad.ui.TellypadTheme

/** Draws [content] on a 1920×1080 TV and records it as `app/src/test/snapshots/images/[name].png`. */
internal fun AndroidComposeTestRule<*, out ComponentActivity>.capture(name: String, content: @Composable () -> Unit) {
    setContent { TellypadTheme(content) }
    captureNow(name)
}

internal fun AndroidComposeTestRule<*, out ComponentActivity>.captureNow(name: String) {
    waitForIdle()
    onRoot().captureRoboImage("src/test/snapshots/images/$name.png")
}
