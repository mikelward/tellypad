package tv.tellypad

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import tv.tellypad.ui.TellypadTheme

/** A phone on its side, such as a Pixel: shorter than a TV, so everything is drawn smaller. */
internal const val PHONE = "w915dp-h412dp-land-420dpi"

/** Draws [content] on a 1920×1080 TV and records it as `app/src/test/snapshots/images/[name].png`. */
internal fun AndroidComposeTestRule<*, out ComponentActivity>.capture(name: String, content: @Composable () -> Unit) {
    setContent { TellypadTheme(content = content) }
    captureNow(name)
}

internal fun AndroidComposeTestRule<*, out ComponentActivity>.captureNow(name: String) {
    waitForIdle()
    onRoot().captureRoboImage("src/test/snapshots/images/$name.png")
}
