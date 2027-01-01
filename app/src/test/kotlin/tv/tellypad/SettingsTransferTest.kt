package tv.tellypad

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.core.SettingsBundle
import tv.tellypad.core.TvApp
import tv.tellypad.core.Usage
import tv.tellypad.data.SavedState
import tv.tellypad.ui.PhonePage
import tv.tellypad.ui.QrCodeEncoder
import tv.tellypad.ui.TellypadTheme
import tv.tellypad.ui.TransferScreen

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-television-xhdpi")
class SettingsTransferTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `applying SettingsBundle updates portable fields and keeps device-local history`() {
        val local = SavedState(
            usage = mapOf("com.netflix.ninja" to Usage(5.0, 100L)),
            apps = listOf(TvApp("com.netflix.ninja", "Netflix")),
            tmdbKey = "old-tmdb",
            omdbKey = "keep-omdb",
        )
        val bundle = SettingsBundle(
            tmdbKey = "new-tmdb",
            youtubeKey = "new-yt",
            notMyServices = setOf("hulu"),
            serviceOrder = listOf("prime"),
            checksForUpdates = false,
        )
        val merged = local.applying(bundle)
        assertEquals("new-tmdb", merged.tmdbKey)
        assertEquals("keep-omdb", merged.omdbKey)
        assertEquals("new-yt", merged.youtubeKey)
        assertEquals(setOf("hulu"), merged.notMyServices)
        assertEquals(listOf("prime"), merged.serviceOrder)
        assertEquals(false, merged.checksForUpdates)
        assertEquals(local.usage, merged.usage)
        assertEquals(local.apps, merged.apps)
    }

    @Test
    fun `full export with explicit nulls clears destination nullable fields while partial JSON preserves omitted fields`() {
        val local = SavedState(
            tmdbKey = "old-tmdb",
            omdbKey = "old-omdb",
            dock = listOf("com.netflix.ninja"),
            activeMediaServer = tv.tellypad.core.MediaServerKind.JELLYFIN,
        )
        // Full export from a TV with Personal library off and no OMDb key.
        val fullJson = SettingsBundle.encode(
            SavedState(tmdbKey = "source-tmdb", omdbKey = null, dock = null, activeMediaServer = null).toSettingsBundle(),
        )
        val fromFull = local.applying(SettingsBundle.decode(fullJson)!!)
        assertEquals("source-tmdb", fromFull.tmdbKey)
        org.junit.Assert.assertNull(fromFull.omdbKey)
        org.junit.Assert.assertNull(fromFull.dock)
        org.junit.Assert.assertNull(fromFull.activeMediaServer)

        // Partial JSON mentioning only tmdbKey preserves omdbKey, dock, and activeMediaServer.
        val partial = SettingsBundle.decode("""{"version":1,"tmdbKey":"partial-tmdb"}""")!!
        val fromPartial = local.applying(partial)
        assertEquals("partial-tmdb", fromPartial.tmdbKey)
        assertEquals("old-omdb", fromPartial.omdbKey)
        assertEquals(listOf("com.netflix.ninja"), fromPartial.dock)
        assertEquals(tv.tellypad.core.MediaServerKind.JELLYFIN, fromPartial.activeMediaServer)
    }

    @Test
    fun `TransferScreen shows QR code and Done button`() {
        val url = "http://192.0.2.10:42424/token123"
        val qr = QrCodeEncoder.encode(url)
        compose.setContent {
            TellypadTheme {
                TransferScreen(
                    page = PhonePage.Showing(url, qr, vpnOn = false),
                    onDone = {},
                )
            }
        }
        compose.onNodeWithText("Copy settings to another TV").assertIsDisplayed()
        compose.onNodeWithText(url).assertIsDisplayed()
        compose.onNodeWithText("Done").assertIsFocused()
        compose.captureNow("settings-transfer")
    }

    @Test
    fun `asks for a network only once there turns out to be none`() {
        val message = "Connect this TV to Wi-Fi or Ethernet to transfer settings from your phone."
        var page by mutableStateOf<PhonePage>(PhonePage.Starting)
        compose.setContent { TellypadTheme { TransferScreen(page, onDone = {}) } }
        compose.onNodeWithText(message).assertDoesNotExist()
        page = PhonePage.Unavailable
        compose.onNodeWithText(message).assertIsDisplayed()
    }

    @Test
    fun `importPendingSettings merges staged file from external files dir without wiping existing settings and deletes it`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<TellypadApp>()
        app.home.setHomeButton(true)
        compose.waitFor { kotlinx.coroutines.runBlocking { app.home.state.first().homeButton } }
        val dir = app.getExternalFilesDir(null) ?: app.filesDir
        val pending = java.io.File(dir, TellypadApp.PENDING_SETTINGS_FILE)
        pending.writeText(SettingsBundle.encode(SettingsBundle(tmdbKey = "staged-key", omdbKey = "staged-omdb")))

        org.junit.Assert.assertTrue(kotlinx.coroutines.runBlocking { app.importPendingSettings() })
        org.junit.Assert.assertFalse(pending.exists())
        val s = kotlinx.coroutines.runBlocking { app.home.state.first() }
        assertEquals("staged-key", s.tmdbKey)
        assertEquals("staged-omdb", s.omdbKey)
        org.junit.Assert.assertTrue(s.homeButton)
    }
}
