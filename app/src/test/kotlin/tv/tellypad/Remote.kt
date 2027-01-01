package tv.tellypad

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText

/** Presses a button on the remote, [times] times. */
internal fun AndroidComposeTestRule<*, out ComponentActivity>.press(keyCode: Int, times: Int = 1) = repeat(times) {
    key(KeyEvent.ACTION_DOWN, keyCode)
    key(KeyEvent.ACTION_UP, keyCode)
}

/** The groups on Tellypad settings' first screen, in order, before the essentials are set up. */
internal val SettingsGroups = listOf("Finish setting up", "Home screen", "Movies and shows", "Live TV and sports", "YouTube", "Search and ratings", "Remote and headphones", "Profiles and sync", "About Tellypad")

/** Waits for Tellypad settings' first screen, which needs what's saved and what Android allows first. */
internal fun AndroidComposeTestRule<*, out ComponentActivity>.waitForSettings() =
    waitFor { onAllNodesWithText("About Tellypad").fetchSemanticsNodes().isNotEmpty() }

/** Opens a group from the first screen of Tellypad settings, and goes down to its [row]. */
internal fun AndroidComposeTestRule<*, out ComponentActivity>.openGroup(group: String, row: Int = 0) {
    waitForSettings()
    press(KeyEvent.KEYCODE_DPAD_DOWN, SettingsGroups.indexOf(group))
    onNodeWithText(group).assertIsFocused()
    press(KeyEvent.KEYCODE_DPAD_CENTER)
    press(KeyEvent.KEYCODE_DPAD_DOWN, row)
}

/** Holds a button until Android has repeated it [repeats] times, then lets go. */
internal fun AndroidComposeTestRule<*, out ComponentActivity>.hold(keyCode: Int, repeats: Int = 3) {
    key(KeyEvent.ACTION_DOWN, keyCode)
    (1..repeats).forEach { key(KeyEvent.ACTION_DOWN, keyCode, it) }
    key(KeyEvent.ACTION_UP, keyCode)
}

private fun AndroidComposeTestRule<*, out ComponentActivity>.key(action: Int, keyCode: Int, repeat: Int = 0) {
    waitForIdle()
    runOnUiThread { activity.dispatchKeyEvent(KeyEvent(0, 0, action, keyCode, repeat)) }
    waitForIdle()
}

/** Waits until [done], letting the app get on with what's queued: waitUntil alone leaves it queued. */
internal fun AndroidComposeTestRule<*, out ComponentActivity>.waitFor(done: () -> Boolean) = waitUntil(10_000) {
    waitForIdle()
    done()
}
