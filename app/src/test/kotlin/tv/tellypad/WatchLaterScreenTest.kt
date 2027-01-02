package tv.tellypad

import android.graphics.Color
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsFocused
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.core.LaterItem
import tv.tellypad.core.TvApp
import tv.tellypad.core.UserProfile
import tv.tellypad.core.WatchItem
import tv.tellypad.core.WatchLater
import tv.tellypad.core.YouTubeVideo
import tv.tellypad.data.ArtLoader
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.AppArtLoader
import tv.tellypad.ui.LaterActions
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.WatchLaterScreen

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WatchLaterScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val did = mutableListOf<String>()
    private var items by mutableStateOf(
        listOf(
            WatchLater.from(YouTubeVideo("aqz-KE-bpKQ", "Big Buck Bunny", "Blender", "90")),
            LaterItem("title:tv/1", "Severance", art = "190", packageName = "apple", serviceName = "Apple TV", tmdbId = "tv/1"),
            LaterItem("title:tv/2", "Slow Horses", art = "260", packageName = "apple", serviceName = "Apple TV", tmdbId = "tv/2"),
            LaterItem("title:movie/1", "Dune", art = "30", packageName = "netflix", serviceName = "Netflix", tmdbId = "movie/1"),
            WatchLater.from(WatchItem("other", "Holiday special", art = "330")),
        ),
    )

    private val actions = object : LaterActions {
        override fun open(app: TvApp) { did += "open ${app.label}" }
        override fun openLater(item: LaterItem, profileId: String?) { did += "watch ${item.title}" }
        override fun removeFromWatchLater(item: LaterItem) {
            did += "remove ${item.title}"
            items = items - item
        }
    }

    private fun show(name: String, watchedKeys: Set<String> = emptySet()) {
        val art = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(address: String) =
                createBitmap(320, 180).apply { eraseColor(Color.HSVToColor(floatArrayOf(address.toFloat(), 0.55f, 0.45f))) }.asImageBitmap()
        }
        compose.capture(name) {
            CompositionLocalProvider(LocalArt provides art, LocalAppArt provides AppArtLoader(ApplicationProvider.getApplicationContext())) {
                WatchLaterScreen(
                    WatchLater.byKind(items),
                    actions,
                    otherUserProfiles = listOf(UserProfile("sam", "Sam")),
                    watchedKeys = watchedKeys,
                )
            }
        }
    }

    private fun assertSelected(title: String) = compose.onNode(isFocused()).assert(hasContentDescription(title, substring = true))

    @Test
    fun `there's a row for each kind, and OK opens what's selected`() {
        show("watch-later")
        assertSelected("Big Buck Bunny")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Severance")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Dune")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Holiday special")
        assertEquals(listOf("watch Dune"), did)
    }

    @Test
    fun `what takes a removed card's place is selected`() {
        show("watch-later")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Remove from Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Move to profile").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithText("Remove from Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("remove Severance"), did)
        assertSelected("Slow Horses")
    }

    @Test
    fun `watched cards show check-mark badge and remain navigable and activatable with remote keys`() {
        val art = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(address: String) =
                createBitmap(320, 180).apply { eraseColor(Color.HSVToColor(floatArrayOf(address.toFloat(), 0.55f, 0.45f))) }.asImageBitmap()
        }
        compose.setContent {
            CompositionLocalProvider(LocalArt provides art, LocalAppArt provides AppArtLoader(ApplicationProvider.getApplicationContext())) {
                WatchLaterScreen(
                    WatchLater.byKind(items),
                    actions,
                    otherUserProfiles = listOf(UserProfile("sam", "Sam")),
                    watchedKeys = setOf("title:movie/1"),
                )
            }
        }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithTag("watched-badge", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertSelected("Big Buck Bunny")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Severance")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Dune")
        compose.onNode(isFocused()).assert(hasContentDescription("Watched", substring = true))
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("watch Dune"), did)
    }
}
