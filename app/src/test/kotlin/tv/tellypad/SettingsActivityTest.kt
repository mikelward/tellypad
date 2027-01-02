package tv.tellypad

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.apps.SharedWatching
import tv.tellypad.core.AustralianGuide
import tv.tellypad.core.NewZealandGuide
import tv.tellypad.core.PbsGuide
import tv.tellypad.core.UkGuide

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsActivityTest {
    @get:Rule val compose = createAndroidComposeRule<SettingsActivity>()

    @Before
    fun opened() = compose.waitForSettings()

    @Test
    fun screenshot() = compose.captureNow("settings")

    @Test
    fun `every group opens with the remote, and Back returns to its row`() {
        // The last row, About Tellypad, has its own tests.
        val firstRows = listOf("Allow permissions", "Home sections", "Streaming services", "Use this TV's channels and listings", "Connect YouTube", "Set up API keys on your phone", "Home button opens Tellypad", "Profiles")
        SettingsGroups.zip(firstRows).forEachIndexed { row, (group, firstRow) ->
            if (row > 0) compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
            compose.onNodeWithText(group).assertIsFocused()
            compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
            compose.onNodeWithText(firstRow).assertIsFocused()
            compose.captureNow("settings-group-${group.lowercase().replace(' ', '-')}")
            compose.press(KeyEvent.KEYCODE_BACK)
            compose.onNodeWithText(group).assertIsFocused()
        }
    }

    @Test
    fun `a group keeps its place while a setting is open, and starts at the top next time`() {
        compose.openGroup("Search and ratings", 3)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("IMDb and Rotten Tomatoes scores").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Search and ratings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Set up API keys on your phone").assertIsFocused()
    }

    @Test
    fun `the first screen says what's set in each group`() {
        val app = compose.activity.application as TellypadApp
        compose.onNodeWithText("Apps and settings").assertIsDisplayed()
        compose.onNodeWithText("4 essential, 5 optional left").assertIsDisplayed()
        app.home.setTmdbKey("abc123")
        app.home.setSearchesTitles(true)
        app.home.setYoutubeKey("yt-key")
        compose.waitFor { compose.onAllNodesWithText("Movies and shows, YouTube").fetchSemanticsNodes().isNotEmpty() }
        compose.waitFor { compose.onAllNodesWithText("4 essential, 3 optional left").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `asks to see what apps share`() {
        compose.openGroup("Live TV and sports")
        compose.onNodeWithText("Use this TV's channels and listings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val asked = shadowOf(compose.activity).nextStartedActivity
        assertEquals(listOf(SharedWatching.PERMISSION), asked.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")?.toList())
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = PHONE)
    fun `opens Tellypad's own notification access page on a phone`() {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, false)
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, openedForWhatsPlaying())
    }

    @Test
    fun `opens the TV's apps and says where notification access is`() {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        assertEquals(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS, openedForWhatsPlaying())
        val steps = "Choose Special app access, then Notification access, then Tellypad."
        compose.waitFor { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == steps }
    }

    @Test
    fun `opens the list of apps with notification access on a TV without the apps page`() {
        val packages = shadowOf(compose.activity.packageManager)
        packages.setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        val page = ComponentName("com.android.tv.settings", "AccessList")
        packages.addActivityIfNotPresent(page)
        packages.addIntentFilterForActivity(
            page,
            IntentFilter(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            },
        )
        shadowOf(compose.activity.application).checkActivities(true)
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, openedForWhatsPlaying())
        assertNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    /** What pressing OK on **Remember what I watch** opens. */
    private fun openedForWhatsPlaying(): String? {
        compose.openGroup("Movies and shows", 2)
        compose.onNodeWithText("Remember what I watch").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val app = shadowOf(compose.activity.application)
        compose.waitFor { app.peekNextStartedActivity() != null }
        return app.nextStartedActivity.action
    }

    @Test
    fun `asks for a key to search films and shows, and keeps it`() {
        compose.openGroup("Search and ratings", 1)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("Type or paste your TMDB key").assertIsFocused().performTextInput(" abc123 ")
        compose.onNodeWithContentDescription("Type or paste your TMDB key").performImeAction()
        compose.waitFor { compose.onAllNodesWithText("Working").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Search movies and shows").assertIsFocused()
        val app = compose.activity.application as TellypadApp
        assertEquals("abc123", runBlocking { app.home.state.first().tmdbKey })
        // Now OK turns it off.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { !app.home.state.first().searchesTitles } }
    }

    @Test
    fun `Back leaves the key as it was`() {
        compose.openGroup("Search and ratings", 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("TMDB key").assertIsFocused()
    }

    @Test
    fun `saves an OMDb key from settings and reports when refused`() {
        val app = compose.activity.application as TestTellypadApp
        val refreshed = mutableListOf<Pair<tv.tellypad.data.ApiKeyKind, String>>()
        app.onRefreshForKey = { kind, key -> refreshed += kind to key }
        app.keyVerifier = { kind, _ ->
            if (kind == tv.tellypad.data.ApiKeyKind.OMDB) tv.tellypad.data.KeyCheckResult.REFUSED else tv.tellypad.data.KeyCheckResult.WORKING
        }
        compose.openGroup("Search and ratings", 3)
        compose.onNodeWithText("IMDb and Rotten Tomatoes scores").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("Type or paste your OMDb key").assertIsFocused().performTextInput(" omdb-123 ")
        compose.onNodeWithContentDescription("Type or paste your OMDb key").performImeAction()
        compose.waitFor { runBlocking { app.home.state.first().omdbKey == "omdb-123" } }
        assertEquals(listOf(tv.tellypad.data.ApiKeyKind.OMDB to "omdb-123"), refreshed)
        compose.waitFor { compose.onAllNodesWithText("Refused").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("IMDb and Rotten Tomatoes scores").assertIsFocused()
        compose.captureNow("settings-key-status")
        // Replacing the key via import invalidates the stale "Refused" status for the previous key.
        runBlocking {
            app.home.importSettingsNow(tv.tellypad.core.SettingsBundle(omdbKey = "omdb-imported"))
        }
        compose.waitFor { compose.onAllNodesWithText("Refused").fetchSemanticsNodes().isEmpty() }
        compose.waitFor { compose.onAllNodesWithText("Added").fetchSemanticsNodes().isNotEmpty() }
        // Clearing the key returns the row to None.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("Type or paste your OMDb key").performImeAction()
        compose.waitFor { runBlocking { app.home.state.first().omdbKey == null } }
        compose.waitFor { compose.onAllNodesWithText("Added").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `saves a YouTube key from settings and keeps it when offline or over quota`() {
        val app = compose.activity.application as TestTellypadApp
        val refreshed = mutableListOf<Pair<tv.tellypad.data.ApiKeyKind, String>>()
        app.onRefreshForKey = { kind, key -> refreshed += kind to key }
        app.keyVerifier = { _, _ -> tv.tellypad.data.KeyCheckResult.UNREACHABLE }
        compose.openGroup("YouTube", 4)
        compose.onNodeWithText("YouTube key").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("Type or paste your YouTube API key (leave blank to clear)").assertIsFocused().performTextInput(" yt-key-456 ")
        compose.onNodeWithContentDescription("Type or paste your YouTube API key (leave blank to clear)").performImeAction()
        compose.waitFor { runBlocking { app.home.state.first().youtubeKey == "yt-key-456" } }
        assertEquals(listOf(tv.tellypad.data.ApiKeyKind.YOUTUBE to "yt-key-456"), refreshed)
        compose.waitFor { compose.onAllNodesWithText("Couldn't check").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("YouTube key").assertIsFocused()
        app.keyVerifier = { _, _ -> tv.tellypad.data.KeyCheckResult.QUOTA_EXCEEDED }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("Type or paste your YouTube API key (leave blank to clear)").assertIsFocused().performTextInput(" yt-key-789 ")
        compose.onNodeWithContentDescription("Type or paste your YouTube API key (leave blank to clear)").performImeAction()
        compose.waitFor { runBlocking { app.home.state.first().youtubeKey == "yt-key-789" } }
        assertEquals(
            listOf(
                tv.tellypad.data.ApiKeyKind.YOUTUBE to "yt-key-456",
                tv.tellypad.data.ApiKeyKind.YOUTUBE to "yt-key-789",
            ),
            refreshed,
        )
        compose.waitFor { compose.onAllNodesWithText("Limit reached").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `saves and clears a Streaming Availability key from settings with remote keys`() {
        val app = compose.activity.application as TestTellypadApp
        app.keyVerifier = { kind, _ ->
            if (kind == tv.tellypad.data.ApiKeyKind.STREAMING_AVAILABILITY) {
                tv.tellypad.data.KeyCheckResult.WORKING
            } else {
                tv.tellypad.data.KeyCheckResult.UNREACHABLE
            }
        }
        compose.openGroup("Search and ratings", 4)
        compose.onNodeWithText("Open titles directly in apps").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val field = "Type or paste your Streaming Availability API key (leave blank to clear)"
        compose.onNodeWithContentDescription(field).assertIsFocused()
        // Back returns to the Streaming Availability row without saving.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Open titles directly in apps").assertIsFocused()
        // Save a key and verify focus returns to the row with Working status.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription(field).assertIsFocused().performTextInput(" sa-key-123 ")
        compose.onNodeWithContentDescription(field).performImeAction()
        compose.waitFor { runBlocking { app.home.state.first().streamingAvailabilityKey == "sa-key-123" } }
        compose.waitFor { compose.onAllNodesWithText("Working").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Open titles directly in apps").assertIsFocused()
        // Clearing the key returns the row to None and keeps focus.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription(field).assertIsFocused().performImeAction()
        compose.waitFor { runBlocking { app.home.state.first().streamingAvailabilityKey == null } }
        compose.waitFor { compose.onAllNodesWithText("Working").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Open titles directly in apps").assertIsFocused()
    }

    /** Has Tellypad list its apps again, as Android does once [packageName] is installed. */
    private fun TellypadApp.installed(packageName: String) {
        sendBroadcast(Intent(Intent.ACTION_PACKAGE_ADDED, android.net.Uri.parse("package:$packageName")).setPackage(this.packageName))
        home.shown()
    }

    private val TellypadApp.saved get() = runBlocking { home.state.first() }

    @Test
    fun `reminders while watching opens Android's screen for it`() {
        compose.openGroup("Live TV and sports", 3)
        compose.onNodeWithText("Show reminders while watching").assertIsFocused()
        compose.captureNow("settings-reminders")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val opened = org.robolectric.Shadows.shadowOf(compose.activity).nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, opened.action)
    }

    private fun openMoreChannels(row: Int): TellypadApp {
        compose.openGroup("Live TV and sports", 1)
        compose.onNodeWithText("More channels").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, row)
        return compose.activity.application as TellypadApp
    }

    @Test
    fun `adds the UK channels for a region, and turns them off again`() {
        val app = openMoreChannels(row = 0)
        compose.onNodeWithText("UK").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Off").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Cumbria").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.listings(UkGuide)?.endsWith("epg.xml#cumbria") == true }
        compose.waitFor {
            compose.onAllNodesWithText("More channels").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("Cumbria").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("UK").assertIsFocused()
        // It opens on what's chosen, so Off is above.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Cumbria").assertIsFocused()
        compose.captureNow("settings-more-channels-region")
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.listings(UkGuide) == null }
    }

    @Test
    fun `adds the Australian channels for a city`() {
        val app = openMoreChannels(row = 1)
        compose.onNodeWithText("Australia").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 6)
        compose.onNodeWithText("Melbourne").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.listings(AustralianGuide) == "https://i.mjh.nz/au/Melbourne/epg.xml" }
        compose.waitFor {
            compose.onAllNodesWithText("More channels").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("Melbourne").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Australia").assertIsFocused()
        compose.captureNow("settings-more-channels")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Melbourne").assertIsFocused()
        compose.captureNow("settings-more-channels-city")
        assertEquals(null, app.saved.listings(UkGuide))
    }

    @Test
    fun `adds a PBS station from its state, and Back goes up one page at a time`() {
        val app = openMoreChannels(row = 5)
        compose.onNodeWithText("PBS (US)").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithText("Arizona").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Phoenix (KAET)").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Arizona").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.listings(PbsGuide) == "https://i.mjh.nz/PBS/all.xml#KUAT" }
        compose.waitFor {
            compose.onAllNodesWithText("More channels").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("Tucson (KUAT)").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("PBS (US)").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Arizona").assertIsFocused()
        compose.captureNow("settings-more-channels-pbs")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Tucson (KUAT)").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("PBS (US)").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("More channels").assertIsFocused()
    }

    @Test
    fun `takes your own listings, only from a secure address`() {
        val app = openMoreChannels(row = 4)
        val label = "Type or paste an XMLTV address"
        compose.onNodeWithText("New Zealand").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Your own listings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription(label).assertIsFocused().performTextInput("http://example.com/epg.xml")
        compose.onNodeWithContentDescription(label).performImeAction()
        compose.waitFor { compose.onAllNodesWithText("Enter an address that starts with https://").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(null, app.saved.listings(NewZealandGuide))
        compose.captureNow("settings-more-channels-address")
        compose.onNodeWithContentDescription(label).performTextReplacement(" https://example.com/epg.xml ")
        compose.onNodeWithContentDescription(label).performImeAction()
        compose.waitFor { app.saved.listings(NewZealandGuide) == "https://example.com/epg.xml" }
        compose.waitFor {
            compose.onAllNodesWithText("More channels").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("Your own listings").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("New Zealand").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Your own listings").assertIsFocused()
    }

    @Test
    fun `configures a tuner under More channels`() {
        val app = openMoreChannels(row = 7)
        compose.onNodeWithText("TV tuner").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Tuner").assertIsFocused()

        // Cycle Off -> HDHomeRun (no login row) -> Tvheadend (optional Login row)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeLocalTuner == tv.tellypad.core.LocalTunerKind.HDHOMERUN }
        compose.waitFor { compose.onAllNodesWithText("HDHomeRun").fetchSemanticsNodes().isNotEmpty() }
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Address").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val addrLabel = "Type or paste your tuner's address (http://…)"
        compose.onNodeWithContentDescription(addrLabel).assertIsFocused().performTextInput("192.168.1.10")
        compose.onNodeWithContentDescription(addrLabel).performImeAction()
        compose.waitFor { app.saved.localTuner?.normalizedUrl == "http://192.168.1.10" }
        compose.waitFor { compose.onAllNodesWithText("http://192.168.1.10").fetchSemanticsNodes().isNotEmpty() }
        compose.captureNow("settings-local-tuner")
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithText("Login").assertDoesNotExist()

        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeLocalTuner == tv.tellypad.core.LocalTunerKind.TVHEADEND }
        compose.waitFor { compose.onAllNodesWithText("Login").fetchSemanticsNodes().isNotEmpty() }

        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("TV tuner").assertIsFocused()
    }

    @Test
    fun `a media server is entered once, and used for search, Live TV or both`() {
        val plex = tv.tellypad.core.MediaServerKind.PLEX
        val plexTuner = tv.tellypad.core.LocalTunerKind.PLEX
        val app = openMoreChannels(row = 6)
        app.home.setLocalTuner(tv.tellypad.core.LocalTunerConfig(tv.tellypad.core.LocalTunerKind.HDHOMERUN, "http://192.0.2.20"))
        compose.waitFor { compose.onAllNodesWithText("HDHomeRun").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Plex, Jellyfin or Emby").assertIsFocused().assert(hasText("Off"))
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { compose.onAllNodesWithText("API token").fetchSemanticsNodes().isNotEmpty() }

        // Choosing a server doesn't replace the tuner by itself: that says what it would replace.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        compose.onNodeWithText("Show its channels in Live TV").assertIsFocused().assert(hasText("Instead of HDHomeRun.")).assert(hasContentDescription("Off"))
        assertEquals(tv.tellypad.core.LocalTunerKind.HDHOMERUN, app.saved.activeLocalTuner)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeLocalTuner == plexTuner }
        assertNull(app.saved.activeMediaServer)

        // Entering its address leaves search off.
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val address = compose.onNodeWithContentDescription("Type or paste your server address (http://…)")
        address.performTextInput("192.0.2.10:32400")
        address.performImeAction()
        compose.waitFor { app.saved.localTuner?.normalizedUrl == "http://192.0.2.10:32400" }
        assertNull(app.saved.activeMediaServer)

        // Search uses the same address.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Search its movies and shows").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.mediaServer?.normalizedUrl == "http://192.0.2.10:32400" }
        compose.waitFor { compose.onAllNodesWithContentDescription("On").fetchSemanticsNodes().size == 2 }
        compose.captureNow("settings-library-live-tv")

        // With both off the page stays as it is, and the address is kept.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeMediaServer == null && app.saved.activeLocalTuner == null }
        compose.onNodeWithText("Show its channels in Live TV").assertIsFocused()
        assertEquals("192.0.2.10:32400", app.saved.mediaServers[plex]?.normalizedUrl?.removePrefix("http://"))

        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Plex, Jellyfin or Emby").assertIsFocused().assert(hasText("Off"))
        compose.onNodeWithText("TV tuner").assertIsDisplayed()
        // More channels still goes back to Live TV and sports.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("More channels").assertIsFocused()
    }

    @Test
    fun `changing the media server moves everything it's used for`() {
        val app = compose.activity.application as TellypadApp
        app.home.setSearchesServer(tv.tellypad.core.MediaServerKind.PLEX, true)
        app.home.setActiveLocalTuner(tv.tellypad.core.LocalTunerKind.PLEX)
        compose.waitFor { app.saved.canSearchLibrary || app.saved.activeLocalTuner != null }
        compose.openGroup("Movies and shows", 1)
        compose.waitFor { compose.onAllNodesWithText("Plex").fetchSemanticsNodes().isNotEmpty() }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeMediaServer == tv.tellypad.core.MediaServerKind.JELLYFIN }
        assertEquals(tv.tellypad.core.LocalTunerKind.JELLYFIN, app.saved.activeLocalTuner)
        // On to Emby, then Off.
        compose.waitFor { compose.onAllNodesWithText("Jellyfin").fetchSemanticsNodes().isNotEmpty() }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeMediaServer == tv.tellypad.core.MediaServerKind.EMBY }
        compose.waitFor { compose.onAllNodesWithText("Emby").fetchSemanticsNodes().isNotEmpty() }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeMediaServer == null }
        assertNull(app.saved.activeLocalTuner)
    }

    @Test
    fun `Send bug report opens from About, and Back returns to it`() {
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 8)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Get Tellyport").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Done").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Send bug report").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("About Tellypad").assertIsFocused()
    }

    @Test
    fun `opens Sports and leagues, toggles a league, and returns with Back`() {
        compose.openGroup("Live TV and sports", 2)
        compose.onNodeWithText("Sports and leagues").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Football").assertIsFocused()
        compose.captureNow("settings-sports")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Premier League").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Follow entire league").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val app = compose.activity.application as TestTellypadApp
        compose.waitFor { runBlocking { app.home.state.first().followedSports.any { it.leagueId == "soccer/eng.1" && it.teamId == null } } }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Premier League").assertIsFocused()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Football").assertIsFocused()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Sports and leagues").assertIsFocused()
    }

    @Test
    fun `opens Copy settings and returns with Done and Back`() {
        compose.openGroup("Profiles and sync", 1)
        compose.onNodeWithText("Copy settings to another TV").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Done").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Copy settings to another TV").assertIsFocused()

        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Done").assertIsFocused()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Copy settings to another TV").assertIsFocused()
    }

    @Test
    fun `credits TMDB and JustWatch in About, and Back returns to it`() {
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 8)
        compose.onNodeWithText("About Tellypad").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Version").assertIsFocused()
        compose.onNodeWithContentDescription("TMDB").assertIsDisplayed()
        compose.onNodeWithText("not endorsed, certified, or otherwise approved by TMDB", substring = true).assertIsDisplayed()
        compose.onNodeWithText("JustWatch", substring = true).assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("About Tellypad").assertIsFocused()
    }

    @Test
    fun `says in About's row when there's a new version`() {
        val app = compose.activity.application as TestTellypadApp
        app.releases = """[{"tag_name": "v20", "html_url": "https://github.com/mikelward/tellypad/releases/tag/v20"}]"""
        runBlocking { app.updater.check() }
        compose.waitFor { compose.onAllNodesWithText("Update available").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `configures a personal Jellyfin library from settings`() {
        val app = compose.activity.application as TellypadApp
        compose.openGroup("Movies and shows", 1)
        compose.onNodeWithText("Plex, Jellyfin or Emby").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Server").assertIsFocused()
        // Cycle Off -> Plex -> Jellyfin.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().mediaServer?.kind == tv.tellypad.core.MediaServerKind.PLEX } }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().mediaServer?.kind == tv.tellypad.core.MediaServerKind.JELLYFIN } }
        // Enter an invalid server address first: error message shows and stays on entry screen.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Server address").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val addressField = compose.onNodeWithContentDescription("Type or paste your server address (http://…)")
        addressField.assertIsFocused().performTextInput("ftp://192.0.2.10")
        addressField.performImeAction()
        compose.onNodeWithText("Enter a server address like 192.168.1.10:32400").assertIsDisplayed()
        // Replace with a scheme-less address: http:// is added automatically.
        addressField.performTextReplacement("192.0.2.10:8096")
        addressField.performImeAction()
        compose.waitFor { runBlocking { app.home.state.first().mediaServer?.normalizedUrl == "http://192.0.2.10:8096" } }
        // Enter API token.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("API token").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("Type or paste your Plex, Jellyfin or Emby token").assertIsFocused().performTextInput("tok-123")
        compose.onNodeWithContentDescription("Type or paste your Plex, Jellyfin or Emby token").performImeAction()
        compose.waitFor { runBlocking { app.home.state.first().mediaServer?.isReady == true } }
        compose.onNodeWithText("API token").assertIsFocused()
        compose.captureNow("settings-library")
        // Cycling Jellyfin -> Emby -> Off -> Plex -> Jellyfin keeps Jellyfin's setup and doesn't leak it to Emby.
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.onNodeWithText("Server").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().mediaServer?.kind == tv.tellypad.core.MediaServerKind.EMBY } }
        assertEquals("", runBlocking { app.home.state.first().mediaServer?.url })
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().mediaServer == null } }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().mediaServer?.kind == tv.tellypad.core.MediaServerKind.PLEX } }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().mediaServer?.kind == tv.tellypad.core.MediaServerKind.JELLYFIN } }
        assertEquals("http://192.0.2.10:8096", runBlocking { app.home.state.first().mediaServer?.normalizedUrl })
        assertEquals("tok-123", runBlocking { app.home.state.first().mediaServer?.token })
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Plex, Jellyfin or Emby").assertIsFocused()
    }

    @Test
    fun `asks for Bluetooth permission to show headphone battery`() {
        compose.openGroup("Remote and headphones", 4)
        compose.onNodeWithText("Headphone battery").assertIsFocused()
        compose.captureNow("settings-headphone-battery")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val asked = shadowOf(compose.activity).nextStartedActivity
        assertEquals(listOf(android.Manifest.permission.BLUETOOTH_CONNECT), asked.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")?.toList())
    }

    @Test
    fun `apps can be sorted by name, and back`() {
        val app = compose.activity.application as TellypadApp
        compose.openGroup("Home screen", 1)
        compose.onNodeWithText("Sort apps").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().appSort == tv.tellypad.core.AppSort.NAME } }
        compose.waitFor { compose.onAllNodesWithText("By name").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Sort apps").assertIsFocused()
        compose.captureNow("settings-sort-apps")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().appSort == tv.tellypad.core.AppSort.MOST_USED } }
    }

    @Test
    fun `Home sections can be reordered and hidden from settings`() {
        val app = compose.activity.application as TellypadApp
        compose.openGroup("Home screen")
        compose.onNodeWithText("Home sections").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        // First item is Continue watching; OK opens its menu (Move down, Hide).
        compose.onNodeWithText("Continue watching").assertIsFocused()
        compose.captureNow("settings-layout")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Move down").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().homeLayout.order.first() == tv.tellypad.core.HomeSection.VIDEOS } }
        // Hide Continue watching via its menu (Move up, Move down, Hide).
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Hide").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { tv.tellypad.core.HomeSection.CONTINUE_WATCHING in app.home.state.first().homeLayout.hidden } }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Home sections").assertIsFocused()
    }

    @Test
    fun `settings from a TV that still has Up next hide all the rows that replaced it, and one can be shown again`() {
        val app = compose.activity.application as TellypadApp
        runBlocking {
            app.home.importSettingsNow(tv.tellypad.core.SettingsBundle(hiddenSections = setOf(tv.tellypad.core.HomeSection.FOLLOWING)))
        }
        compose.openGroup("Home screen")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        listOf("Videos", "Shows", "Sports and Live", "Movies", "Other").forEach { compose.onNodeWithText(it).assertExists() }
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Show").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val kinds = tv.tellypad.core.HomeLayout.KINDS.toSet()
        compose.waitFor { runBlocking { app.home.state.first().homeLayout.hidden == kinds - tv.tellypad.core.HomeSection.VIDEOS } }
    }

    @Test
    fun `asks whether you have YouTube Premium`() {
        val app = compose.activity.application as TellypadApp
        val youtube = ComponentName("com.google.android.youtube.tv", "Main")
        val packages = shadowOf(app.packageManager)
        packages.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = youtube.packageName
                name = youtube.className
                nonLocalizedLabel = "YouTube"
                applicationInfo = ApplicationInfo().apply {
                    packageName = youtube.packageName
                    nonLocalizedLabel = "YouTube"
                }
            },
        )
        packages.addIntentFilterForActivity(youtube, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        app.installed(youtube.packageName)
        // The group, and the app in Movies and shows' summary.
        compose.waitFor { compose.onAllNodesWithText("YouTube").fetchSemanticsNodes().size == 2 }
        compose.openGroup("Movies and shows")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("YouTube").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("YouTube Premium").assertIsFocused()
        compose.captureNow("settings-plan")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().myPlans == setOf("youtube-premium") } }
        // Not asked about without YouTube.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { compose.onAllNodesWithText("YouTube Premium").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("YouTube").assertIsFocused()
    }

    @Test
    fun `explains the access the Home button needs, and asks only if the user agrees`() {
        val app = compose.activity.application as TellypadApp
        compose.openGroup("Remote and headphones")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Continue").assertIsFocused()
        compose.captureNow("settings-buttons")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Home button opens Tellypad").assertIsFocused()
        assertEquals(false, runBlocking { app.home.state.first().homeButton })
        assertNull(shadowOf(app).peekNextStartedActivity())

        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { shadowOf(app).peekNextStartedActivity() != null }
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, shadowOf(app).nextStartedActivity.action)
        compose.waitFor { runBlocking { app.home.state.first().homeButton } }
    }

    @Test
    fun `Google's home screen is always a way out`() {
        val app = compose.activity.application as TellypadApp
        val packages = shadowOf(app.packageManager)
        val google = ComponentName("com.google.android.apps.tv.launcherx", "Home")
        packages.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = google.packageName
                name = google.className
                applicationInfo = ApplicationInfo().apply {
                    packageName = google.packageName
                    flags = ApplicationInfo.FLAG_SYSTEM
                }
            },
        )
        packages.addIntentFilterForActivity(google, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) })
        compose.openGroup("Remote and headphones", 3)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { shadowOf(app).peekNextStartedActivity() != null }
        assertEquals(google, shadowOf(app).nextStartedActivity.component)
    }

    @Test
    fun `add-on channels under Streaming services can be toggled with the remote`() {
        val app = compose.activity.application as TellypadApp
        val packages = shadowOf(app.packageManager)
        val prime = ComponentName("com.amazon.amazonvideo.livingroom", "Main")
        packages.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = prime.packageName
                name = prime.className
                nonLocalizedLabel = "Prime Video"
                applicationInfo = ApplicationInfo().apply {
                    packageName = prime.packageName
                    nonLocalizedLabel = "Prime Video"
                }
            },
        )
        packages.addIntentFilterForActivity(prime, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        app.installed(prime.packageName)
        compose.waitFor { compose.onAllNodesWithText("Prime Video").fetchSemanticsNodes().isNotEmpty() }

        compose.openGroup("Movies and shows")
        compose.onNodeWithText("Streaming services").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Prime Video").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Prime Video channels").assertIsFocused()
        compose.captureNow("settings-services")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("HBO Max").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { "prime-hbomax" in app.home.state.first().myChannels } }
        compose.onNodeWithText("HBO Max").assertIsFocused()
        compose.captureNow("settings-channels")
        // Back goes to the row that led here, which now names the channel.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Prime Video channels").assertIsFocused()
        compose.onNodeWithText("HBO Max").assertIsDisplayed()
        // However many are on, the row still says what it is.
        tv.tellypad.core.Services.channelsIn("prime").forEach { app.home.setChannel(it.id, true) }
        // Each is saved on its own, in any order, so wait for the whole list.
        val all = tv.tellypad.core.Services.channelsIn("prime").joinToString { it.name }
        compose.waitFor { compose.onAllNodesWithText(all).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Prime Video channels", useUnmergedTree = true).assertWidthIsAtLeast(120.dp)
        compose.captureNow("settings-many-channels")
        // An app that's off has no channels to choose.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { compose.onAllNodesWithText("Prime Video channels").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Prime Video").assertIsFocused()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Streaming services").assertIsFocused()
    }

    @Test
    fun `services can be put in order with the remote, and where to watch follows it`() {
        val app = compose.activity.application as TellypadApp
        val packages = shadowOf(app.packageManager)
        val services = mapOf("com.netflix.ninja" to "Netflix", "com.amazon.amazonvideo.livingroom" to "Prime Video", "com.apple.atve.androidtv.appletv" to "Apple TV")
        for ((id, label) in services) {
            packages.addOrUpdateActivity(
                ActivityInfo().apply {
                    packageName = id
                    name = "Main"
                    nonLocalizedLabel = label
                    applicationInfo = ApplicationInfo().apply {
                        packageName = id
                        nonLocalizedLabel = label
                    }
                },
            )
            packages.addIntentFilterForActivity(ComponentName(id, "Main"), IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        }
        fun appOrder() = runBlocking { app.watchable.first().appOrder }
        app.installed(services.keys.last())
        compose.waitFor { compose.onAllNodesWithText("Apple TV, Netflix, Prime Video").fetchSemanticsNodes().isNotEmpty() }

        compose.openGroup("Movies and shows")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        // Past Apple TV, its channels and Netflix.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithText("Prime Video").assertIsFocused()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Move up").assertIsFocused()
        compose.onNodeWithText("Move down").assertDoesNotExist()
        compose.captureNow("settings-services-move")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { appOrder() == listOf("com.apple.atve.androidtv.appletv", "com.amazon.amazonvideo.livingroom", "com.netflix.ninja") }
        // It stays selected in its new place, and Back out of its menu changes nothing.
        compose.onNodeWithText("Prime Video").assertIsFocused()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Prime Video").assertIsFocused()
        compose.captureNow("settings-services-order")
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithText("Apple TV channels").assertIsFocused()
    }

    @Test
    fun `cycles Game titles with the remote`() {
        compose.openGroup("Live TV and sports", 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, tv.tellypad.core.Sports.categories.size)
        compose.onNodeWithText("Game titles").assertIsFocused()
        compose.onNodeWithText("Auto by league").assertIsDisplayed()
        compose.captureNow("settings-game-titles")
        val app = compose.activity.application as TellypadApp
        for ((label, style) in listOf(
            "Home v Away" to tv.tellypad.core.GameTitleStyle.HOME_V_AWAY,
            "Away @ Home" to tv.tellypad.core.GameTitleStyle.VISITOR_AT_HOME,
            "Auto by league" to tv.tellypad.core.GameTitleStyle.AUTO,
        )) {
            compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
            compose.waitFor { runBlocking { app.home.state.first().gameTitleStyle == style } }
            compose.onNodeWithText(label).assertIsDisplayed()
            compose.onNodeWithText("Game titles").assertIsFocused()
        }
    }

    @Test
    fun `cycles Region badges preference with the remote when Tellyport is installed`() {
        val app = compose.activity.application as TellypadApp
        shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply { packageName = "tv.tellyport" })
        compose.openGroup("Movies and shows")
        // Trigger onResume so SettingsActivity re-checks installed Tellyport.
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.waitFor { compose.onAllNodesWithText("Region badges").fetchSemanticsNodes().isNotEmpty() }

        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 7)
        compose.onNodeWithText("Region badges").assertIsFocused()
        compose.onNodeWithText("Icon").assertIsDisplayed()

        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().regionBadgeStyle == tv.tellypad.core.RegionBadgeStyle.ICON_AND_NAME } }
        compose.onNodeWithText("Icon and name").assertIsDisplayed()

        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().regionBadgeStyle == tv.tellypad.core.RegionBadgeStyle.NAME } }
        compose.onNodeWithText("Name").assertIsDisplayed()

        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().regionBadgeStyle == tv.tellypad.core.RegionBadgeStyle.ICON } }
    }

    @Test
    fun `TV listings explains what to change when opening App info`() {
        val app = compose.activity.application as TellypadApp
        shadowOf(app).grantPermissions(SharedWatching.PERMISSION)
        compose.openGroup("Live TV and sports")
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.waitFor { compose.onAllNodesWithText("On").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("Use this TV's channels and listings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val shadowApp = shadowOf(app)
        compose.waitFor { shadowApp.peekNextStartedActivity() != null }
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowApp.nextStartedActivity.action)
        val toast = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        org.junit.Assert.assertTrue("Expected App info hint toast, got: $toast", toast.contains("Permissions") && toast.contains("TV listings"))
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = PHONE)
    fun `TV listings says TV only on a phone and explains instead of opening App info`() {
        compose.openGroup("Live TV and sports")
        compose.waitFor { compose.onAllNodesWithText("TV only").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Use this TV's channels and listings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        assertNull(shadowOf(compose.activity).peekNextStartedActivity())
        assertNull(shadowOf(compose.activity.application).peekNextStartedActivity())
        val toast = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        org.junit.Assert.assertTrue("Expected TV-only toast, got: $toast", toast.contains("Android TV"))
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = PHONE)
    fun `Send bug report on a phone opens the share sheet and copies to clipboard`() {
        val app = compose.activity.application as TellypadApp
        // Simulate a prior run on disk that still holds an exception message (e.g. from an older build).
        val oldLog = object : com.mikelward.androidlog.DebugLog() {}
        val firstSink = com.mikelward.androidlog.android.DebugFileSink(oldLog, app)
        firstSink.start(installCrashHandler = false)
        oldLog.addSink(firstSink, com.mikelward.androidlog.DebugLog.Destination.DEVICE)
        oldLog.failure(java.io.IOException("https://example.com/?api_key=persisted_secret"), "titles: search failed")
        firstSink.flushForCrash()
        val activeSink = com.mikelward.androidlog.android.DebugFileSink(tv.tellypad.core.TellypadLog, app)
        activeSink.start(installCrashHandler = false)
        app.diagnosticSink = activeSink

        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 8)
        compose.onNodeWithText("About Tellypad").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithText("Send bug report").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)

        val shadowActivity = shadowOf(compose.activity)
        compose.waitFor { shadowActivity.peekNextStartedActivity() != null }
        val chooser = shadowActivity.nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val target = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        org.junit.Assert.assertNotNull(target)
        assertEquals(Intent.ACTION_SEND, target!!.action)
        assertEquals("text/plain", target.type)
        assertEquals("Tellypad bug report", target.getStringExtra(Intent.EXTRA_SUBJECT))
        val text = target.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        org.junit.Assert.assertTrue("Expected report header, got: $text", text.startsWith("Tellypad ") && "not a TV" in text)
        org.junit.Assert.assertTrue("Expected persisted earlier run in report, got: $text", "java.io.IOException" in text)
        org.junit.Assert.assertFalse("Expected persisted exception message stripped, got: $text", "persisted_secret" in text)

        val clipboard = compose.activity.getSystemService(android.content.ClipboardManager::class.java)
        assertEquals(text, clipboard?.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = PHONE)
    fun `Send bug report on a phone falls back to the QR page when no share sheet opens`() {
        compose.activity.deliverBugReport = { com.mikelward.androidlog.android.ShareOutcome.COPIED_ONLY }
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 8)
        compose.onNodeWithText("About Tellypad").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithText("Send bug report").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)

        compose.waitFor { compose.onAllNodesWithText("Done").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Done").assertIsFocused()
        val toast = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        org.junit.Assert.assertTrue("Expected copied toast, got: $toast", toast.contains("copied", ignoreCase = true))
    }

    @Test
    fun `Show more items defaults to Scroll row and switches to Full page`() {
        val app = compose.activity.application as TellypadApp
        compose.openGroup("Home screen", 3)
        compose.onNodeWithText("Show more items").assertIsFocused()
        compose.onNodeWithText("App labels").assertDoesNotExist()
        compose.onNodeWithContentDescription("Scroll row").assertExists()
        assertEquals(false, runBlocking { app.home.state.first().openingRows })
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().openingRows } }
        compose.onNodeWithContentDescription("Full page").assertExists()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { !app.home.state.first().openingRows } }
        compose.onNodeWithContentDescription("Scroll row").assertExists()
    }

    @Test
    fun `YouTube row summarizes followed channels and playlist`() {
        val app = compose.activity.application as TellypadApp
        compose.waitFor { compose.onAllNodesWithText("YouTube").fetchSemanticsNodes().isNotEmpty() }
        // Starts with neither channels nor playlist configured.
        compose.onNode(hasText("YouTube") and hasText("None")).assertExists()

        // Following one channel shows "1 channel".
        val channel1 = "UC0123456789abcdefghijk1"
        val channel2 = "UC0123456789abcdefghijk2"
        app.home.followYouTubeChannel(tv.tellypad.core.FollowedYouTubeChannel(channel1, "Tech Talk"))
        compose.waitFor { compose.onAllNodes(hasText("YouTube") and hasText("1 channel")).fetchSemanticsNodes().isNotEmpty() }

        // Adding a second channel and a playlist shows "2 channels, playlist".
        app.home.followYouTubeChannel(tv.tellypad.core.FollowedYouTubeChannel(channel2, "Cooking Daily"))
        app.home.setYouTubePlaylist("PL0123456789abcdef")
        compose.waitFor { compose.onAllNodes(hasText("YouTube") and hasText("2 channels, playlist")).fetchSemanticsNodes().isNotEmpty() }

        // Unfollowing both channels leaves only "Playlist".
        app.home.unfollowYouTubeChannel(channel1)
        app.home.unfollowYouTubeChannel(channel2)
        compose.waitFor { compose.onAllNodes(hasText("YouTube") and hasText("Playlist")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `Suggested movies and shows opens key entry when no key is saved, and toggles on and off with a key`() {
        val app = compose.activity.application as TellypadApp
        compose.openGroup("Movies and shows", 4)
        compose.onNodeWithText("Suggested movies and shows").assertIsFocused()
        // Without a TMDB key, activating opens the TMDB key screen.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("Type or paste your TMDB key").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.waitFor { compose.onAllNodesWithText("Suggested movies and shows").fetchSemanticsNodes().isNotEmpty() }

        // With a key saved, D-Pad OK toggles TMDB recommendations on and off.
        app.home.setTmdbKey("test-tmdb-key")
        compose.waitFor { runBlocking { app.home.state.first().usableKey == "test-tmdb-key" } }
        compose.onNodeWithText("Suggested movies and shows").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().tmdbRecommendations } }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { !app.home.state.first().tmdbRecommendations } }
    }

    @Test
    fun `opens Hidden and phone apps, toggles hidden apps on and off, and returns with Back`() {
        val app = compose.activity.application as TellypadApp
        val packages = shadowOf(app.packageManager)
        fun installPhoneApp(pkg: String, label: String) {
            val component = ComponentName(pkg, "$pkg.Main")
            packages.addOrUpdateActivity(
                ActivityInfo().apply {
                    packageName = pkg
                    name = component.className
                    nonLocalizedLabel = label
                    applicationInfo = ApplicationInfo().apply {
                        packageName = pkg
                        nonLocalizedLabel = label
                    }
                },
            )
            packages.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        }
        installPhoneApp("com.example.calc", "Calculator")
        installPhoneApp("com.example.notes", "Notes")
        app.installed("com.example.notes")
        compose.openGroup("Home screen", 2)
        compose.waitFor { compose.onAllNodesWithText("2 hidden").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("Hidden and phone apps").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Calculator").assertIsFocused()
        compose.captureNow("settings-more-apps")

        // Turn Calculator on, then turn it back off.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { "com.example.calc" in app.home.state.first().shownApps } }
        compose.waitFor { compose.onAllNodesWithContentDescription("On").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("On").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { "com.example.calc" !in app.home.state.first().shownApps } }

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Hidden and phone apps").assertIsFocused()
    }

    @Test
    fun `streaming service moved to More stays in Streaming services and watchable`() {
        val app = compose.activity.application as TellypadApp
        val packages = shadowOf(app.packageManager)
        val netflix = ComponentName("com.netflix.ninja", "com.netflix.ninja.Main")
        packages.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = netflix.packageName
                name = netflix.className
                nonLocalizedLabel = "Netflix"
                applicationInfo = ApplicationInfo().apply {
                    packageName = netflix.packageName
                    nonLocalizedLabel = "Netflix"
                }
            },
        )
        packages.addIntentFilterForActivity(netflix, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        app.installed("com.netflix.ninja")
        compose.waitFor { compose.onAllNodesWithText("Netflix").fetchSemanticsNodes().isNotEmpty() }

        // Move Netflix to More (hidden from Home).
        app.home.setAppVisible(tv.tellypad.core.TvApp("com.netflix.ninja", "Netflix"), false)
        compose.waitFor {
            val h = app.home.home.value
            h != null && h.apps.hidden.any { it.packageName == "com.netflix.ninja" }
        }

        // Netflix must remain available in watchable playback targets and Your services.
        val watchable = runBlocking { app.watchable.first { "netflix" in it.packages } }
        assertEquals("com.netflix.ninja", watchable.packages["netflix"])
        compose.openGroup("Movies and shows")
        compose.onNodeWithText("Streaming services").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Netflix").assertIsFocused()
    }

    @Test
    fun `Followed shows page lists followed series and lets you unfollow with the remote`() {
        val app = compose.activity.application as TellypadApp
        app.home.toggleFollow(
            tv.tellypad.core.FollowedSeries(
                tmdbId = "tv/95396",
                name = "Severance",
                serviceName = "Apple TV",
            ),
        )
        compose.waitFor { runBlocking { app.home.state.first().followedSeries.size == 1 } }
        compose.openGroup("Movies and shows", 3)
        compose.onNodeWithText("Followed shows").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Severance").assertIsFocused()
        compose.captureNow("settings-followed-shows")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Unfollow").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().followedSeries.isEmpty() } }
        compose.waitFor { compose.onAllNodesWithText("None").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("None").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Followed shows").assertIsFocused()
    }

    @Test
    fun `Followed channels page lists YouTube channels and lets you dismiss and unfollow with the remote`() {
        val app = compose.activity.application as TellypadApp
        app.home.followYouTubeChannel(
            tv.tellypad.core.FollowedYouTubeChannel(
                channelId = "UC0intLFzLaudFG-xAvUEO-A",
                name = "Blender Studio",
            ),
        )
        compose.waitFor { runBlocking { app.home.state.first().followedYouTubeChannels.size == 1 } }
        app.home.followYouTubeChannel(
            tv.tellypad.core.FollowedYouTubeChannel(
                channelId = "UCBcRF18a7Qf58cCRy5xuWwQ",
                name = "Science Channel",
            ),
        )
        compose.waitFor { runBlocking { app.home.state.first().followedYouTubeChannels.size == 2 } }
        compose.openGroup("YouTube", 1)
        compose.onNodeWithText("Followed channels").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Blender Studio").assertIsFocused()

        // Move to second channel, open its menu, and dismiss with Back (focus returns to list).
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Science Channel").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Unfollow").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.waitFor { compose.onAllNodesWithText("Unfollow").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Blender Studio").assertIsFocused()
        assertEquals(2, runBlocking { app.home.state.first().followedYouTubeChannels.size })

        // Unfollow the first channel; focus returns to list and remaining channel stays.
        compose.onNodeWithText("Blender Studio").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Unfollow").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().followedYouTubeChannels.size == 1 } }
        compose.waitFor { compose.onAllNodesWithText("Blender Studio").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Science Channel").assertIsFocused()

        // Unfollow the last channel; None appears.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Unfollow").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().followedYouTubeChannels.isEmpty() } }
        compose.waitFor { compose.onAllNodesWithText("None").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("None").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Followed channels").assertIsFocused()
    }

    @Test
    fun `YouTube settings shows connected YouTube menu and lets you disconnect with the remote`() {
        val app = compose.activity.application as TellypadApp
        runBlocking {
            app.home.importYouTubeSubscriptions(
                accountName = "alex@example.invalid",
                channels = listOf(
                    tv.tellypad.core.YouTubeChannelRef("UC0intLFzLaudFG-xAvUEO-A", "Blender Studio"),
                ),
            )
        }
        compose.waitFor { runBlocking { app.home.state.first().youtubeAccount != null } }
        compose.openGroup("YouTube")
        compose.onNodeWithText("YouTube subscriptions").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Refresh now").assertIsFocused()
        compose.onNodeWithText("Switch account").assertIsDisplayed()
        compose.onNodeWithText("Disconnect").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Disconnect").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().youtubeAccount == null } }
        compose.waitFor { compose.onAllNodesWithText("Connect YouTube").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Connect YouTube").assertIsFocused()
    }

    @Test
    fun `persistent Setup opens from Settings, opens Phone API key setup, and returns with Done and Back`() {
        compose.openGroup("Finish setting up")
        compose.onNodeWithText("Set up Tellypad").assertIsDisplayed()
        compose.onNodeWithText("Allow permissions").assertIsFocused()

        // Navigate down to Set up API keys on your phone (row 7 when permissions are missing).
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 7)
        compose.onNodeWithText("Set up API keys on your phone").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Done").assertIsFocused()
        compose.onNodeWithText("TMDB key").assertIsDisplayed()
        compose.onNodeWithText("Streaming Availability key").assertIsDisplayed()
        compose.onNodeWithText("OMDb key").assertIsDisplayed()
        compose.onNodeWithText("YouTube key").assertIsDisplayed()
        compose.captureNow("settings-phone-keys")

        // Done returns to Setup with focus on Set up API keys on your phone.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Set up API keys on your phone").assertIsFocused()

        // Back from PhoneKeysScreen also returns to Setup.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Done").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Set up API keys on your phone").assertIsFocused()

        // Back from Setup returns to Settings main screen on Setup.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Finish setting up").assertIsFocused()
    }

    @Test
    fun `Default assistant shows ADB guidance page on TV when voice input settings are absent`() {
        shadowOf(compose.activity.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK, true)
        compose.openGroup("Remote and headphones", 1)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Make Tellypad the default assistant").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { compose.onAllNodesWithText("ADB command").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("ADB command").assertIsFocused()
        compose.onNodeWithText("adb shell cmd role add-role-holder android.app.role.ASSISTANT ${compose.activity.packageName}").assertIsDisplayed()
        compose.onNodeWithText("Open TV Apps settings").assertIsDisplayed()
        compose.captureNow("settings-default-assistant")

        // Done returns to Mic button, on the row that was left, and Back from there to Remote and headphones.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Done").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Make Tellypad the default assistant").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Mic button").assertIsFocused()
    }

    @Test
    fun `Mic button holds both ways to search in Tellypad, and says On for either`() {
        compose.openGroup("Remote and headphones", 1)
        compose.onNodeWithText("Mic button").assertIsFocused().assert(hasText("Off"))
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Mic button searches in Tellypad").assertIsFocused().assert(hasText("Needs permission"))
        compose.onNodeWithText("Make Tellypad the default assistant").assertIsDisplayed()
        compose.captureNow("settings-mic-button")

        // Declining the access it needs returns here, and Back to where Mic button was.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Not now").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Mic button searches in Tellypad").assertIsFocused()

        // Chosen as the assistant in Android's settings.
        val self = ComponentName(compose.activity, tv.tellypad.apps.AssistantService::class.java).flattenToString()
        Settings.Secure.putString(compose.activity.contentResolver, "assistant", self)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.waitFor { compose.onAllNodesWithText("On").fetchSemanticsNodes().isNotEmpty() }
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Mic button").assertIsFocused().assert(hasText("On"))
    }

    @Test
    fun `Back from Mic button returns to Setup when that led there`() {
        compose.openGroup("Finish setting up", 2)
        compose.onNodeWithText("Mic button").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        // A page opened from Mic button doesn't change where Back goes after it.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Continue").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Mic button searches in Tellypad").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Mic button").assertIsFocused()
        compose.onNodeWithText("Home button opens Tellypad").assertIsDisplayed()
    }

    @Test
    fun `Button shortcuts captures remote keys, assigns Press and Hold including fuzzy Open app, and removes`() {
        val app = compose.activity.application as TellypadApp
        val packages = shadowOf(app.packageManager)
        val plex = ComponentName("com.plexapp.android", "com.plexapp.android.Main")
        packages.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = plex.packageName
                name = plex.className
                nonLocalizedLabel = "Plex"
                applicationInfo = ApplicationInfo().apply {
                    packageName = plex.packageName
                    nonLocalizedLabel = "Plex"
                }
            },
        )
        packages.addIntentFilterForActivity(plex, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        val youtube = ComponentName("com.google.android.youtube.tv", "com.google.android.youtube.tv.Main")
        packages.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = youtube.packageName
                name = youtube.className
                nonLocalizedLabel = "YouTube"
                applicationInfo = ApplicationInfo().apply {
                    packageName = youtube.packageName
                    nonLocalizedLabel = "YouTube"
                }
            },
        )
        packages.addIntentFilterForActivity(youtube, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        val self = ComponentName(compose.activity, tv.tellypad.apps.ButtonService::class.java).flattenToShortString()
        Settings.Secure.putString(compose.activity.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, self)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.waitForSettings()
        app.installed(plex.packageName)
        compose.waitFor {
            val installed = app.home.home.value?.apps?.all?.map { it.packageName }.orEmpty()
            plex.packageName in installed && youtube.packageName in installed
        }

        compose.openGroup("Remote and headphones", 2)
        compose.onNodeWithText("Button shortcuts").assertIsFocused().assert(hasText("Off"))
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Add shortcut").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Cancel").assertIsFocused()
        compose.onNodeWithText("Press the button you want to use on your remote. Press Back to cancel.").assertIsDisplayed()

        // Leaving Settings while capturing clears the global accessibility capture, and returning restores it.
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.waitForIdle()
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.waitForIdle()

        // Reserved key shows a hint without assigning.
        compose.runOnUiThread {
            compose.activity.onKeyDown(KeyEvent.KEYCODE_DPAD_UP, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
        }
        compose.onNodeWithText("That button can't be used. Press another, or Back to cancel.").assertIsDisplayed()

        // Assignable key opens Red's Press/Hold page; assign Press -> Open app (Plex via fuzzy search).
        compose.runOnUiThread {
            compose.activity.onKeyDown(KeyEvent.KEYCODE_PROG_RED, KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PROG_RED, 0, 0, 0, 398))
        }
        compose.onNodeWithText("Press").assertIsFocused().assert(hasText("Off"))
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Open app").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        // Keyboard starts on 'g'; move to 'p' (up 1 to 'y', right 4 to 'p') and type 'p' to filter to Plex.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 4)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        compose.onNodeWithText("Plex").assertIsDisplayed()
        compose.onNodeWithText("YouTube").assertDoesNotExist()
        compose.captureNow("settings-button-shortcut-app-picker")
        // Up from top keyboard row focuses the best matching app (Plex); OK assigns it.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().buttonShortcuts.singleOrNull()?.press } == tv.tellypad.core.ButtonAction.OpenApp(plex.packageName) }

        // Assign Hold -> Switch profile on the same button.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Hold").assertIsFocused().assert(hasText("Off"))
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Switch profile").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().buttonShortcuts.singleOrNull()?.hold } == tv.tellypad.core.ButtonAction.CycleProfile }
        compose.onNodeWithText("Press").assertIsFocused().assert(hasText("Plex"))
        compose.onNodeWithText("Hold").assertIsDisplayed().assert(hasText("Switch profile"))
        compose.captureNow("settings-button-shortcut-detail")

        // Back to Button shortcuts shows the combined summary.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Red").assertIsDisplayed().assert(hasText("Plex · Hold: Switch profile"))
        compose.captureNow("settings-button-shortcuts")

        // Open Red shortcut and remove it.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Red").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Remove").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().buttonShortcuts.isEmpty() } }
        compose.onNodeWithText("Add shortcut").assertIsFocused()
    }

    @Test
    fun `Button shortcut app picker restores focus after scrolling past the first app`() {
        val app = compose.activity.application as TellypadApp
        val packages = shadowOf(app.packageManager)
        val labels = (1..12).map { index -> "App %02d".format(index) }
        labels.forEachIndexed { index, label ->
            val pkg = "com.example.app%02d".format(index + 1)
            val component = ComponentName(pkg, "$pkg.Main")
            packages.addOrUpdateActivity(
                ActivityInfo().apply {
                    packageName = pkg
                    name = component.className
                    nonLocalizedLabel = label
                    applicationInfo = ApplicationInfo().apply {
                        packageName = pkg
                        nonLocalizedLabel = label
                    }
                },
            )
            packages.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        }
        val self = ComponentName(compose.activity, tv.tellypad.apps.ButtonService::class.java).flattenToShortString()
        Settings.Secure.putString(compose.activity.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, self)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.waitForSettings()
        app.installed("com.example.app12")
        compose.waitFor { (app.home.home.value?.apps?.all?.count { it.packageName.startsWith("com.example.app") } ?: 0) == 12 }

        compose.openGroup("Remote and headphones", 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.runOnUiThread {
            compose.activity.onKeyDown(KeyEvent.KEYCODE_PROG_BLUE, KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PROG_BLUE, 0, 0, 0, 401))
        }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()

        // Move up from keyboard into the apps row, scroll far right past index 0, up to mic, then down back to apps.
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 10)
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor {
            val action = runBlocking { app.home.state.first().buttonShortcuts.singleOrNull()?.press }
            action is tv.tellypad.core.ButtonAction.OpenApp && action.packageName.startsWith("com.example.app")
        }
    }

    @Test
    fun `Profiles adds, recolors, switches, and deletes a profile with the remote`() {
        val app = compose.activity.application as TellypadApp
        compose.openGroup("Profiles and sync")
        compose.onNodeWithText("Profiles").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Add profile").assertIsFocused()

        // Add a second profile named "Sam".
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("Profile name").assertIsFocused().performTextInput("Sam")
        compose.onNodeWithContentDescription("Profile name").performImeAction()
        compose.waitFor { app.saved.profiles.size == 2 }
        compose.onNodeWithText("Default").assertIsDisplayed()
        compose.onNodeWithText("Sam").assertIsDisplayed()
        compose.captureNow("settings-profiles")

        // Open Sam's menu: switch to Sam.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Sam").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Switch to Sam").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeProfile?.name == "Sam" }

        // Open Sam's menu again -> navigate the color palette with D-Pad -> pick Purple (slot 3).
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Rename").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithContentDescription("Teal").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.onNodeWithContentDescription("Purple").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeProfile?.colorSlot == 3 }
        compose.onNodeWithText("Color: Purple").assertIsDisplayed()
        compose.captureNow("settings-profile-menu")

        // Move down through row 2 of the palette to Background -> toggle Light and back to Dark.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithContentDescription("Coral").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Background").assertIsFocused()
        compose.onNodeWithText("Dark").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeProfile?.lightTheme == true }
        compose.onNodeWithText("Light").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeProfile?.lightTheme == false }
        compose.onNodeWithText("Dark").assertIsDisplayed()

        // Move down to Age range -> pick Older kids (up to 12).
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Age range").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("All ages").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Older kids (up to 12)").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.activeProfile?.ageRange == tv.tellypad.core.ProfileAgeRange.OLDER_KIDS }
        compose.onNodeWithText("Older kids (up to 12)").assertIsDisplayed()

        // Navigate down to Delete profile -> switches back to Default.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 5)
        compose.onNodeWithText("Delete profile").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.profiles.size == 1 && app.saved.activeProfile?.name == "Default" }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = PHONE)
    fun `Settings renders comfortably scaled on a phone`() {
        compose.onNodeWithText("Finish setting up").assertIsFocused()
        compose.captureNow("phone-settings")
    }

    @Test
    fun `YouTube playlist setting rejects WL and saves a valid playlist link`() {
        val app = compose.activity.application as TellypadApp
        compose.openGroup("YouTube", 2)
        compose.onNodeWithText("YouTube playlist").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)

        val fieldLabel = compose.activity.getString(R.string.youtube_playlist_enter)
        compose.onNodeWithContentDescription(fieldLabel).assertIsFocused().performTextInput("https://www.youtube.com/playlist?list=WL")
        compose.onNodeWithContentDescription(fieldLabel).performImeAction()
        compose.onNodeWithText(compose.activity.getString(R.string.youtube_playlist_wl_error)).assertIsDisplayed()

        compose.onNodeWithContentDescription(fieldLabel).performTextReplacement("https://www.youtube.com/playlist?list=PL1234567890abcdef")
        compose.onNodeWithContentDescription(fieldLabel).performImeAction()
        compose.waitFor { app.saved.youtubePlaylistId == "PL1234567890abcdef" }
        compose.onNodeWithText("YouTube playlist").assertIsDisplayed()
        compose.captureNow("settings-youtube-playlist")
    }

    @Test
    fun `Show Shorts toggles off and on in YouTube settings`() {
        val app = compose.activity.application as TellypadApp
        compose.openGroup("YouTube", 3)
        compose.onNodeWithText("Show Shorts").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { !app.home.state.first().showShorts } }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().showShorts } }
    }

    @Test
    fun `Hide when scrolled past defaults to When you leave and cycles Immediately and Off in Home screen settings`() {
        val app = compose.activity.application as TellypadApp
        compose.openGroup("Home screen", 4)
        compose.onNodeWithText("Hide when scrolled past").assertIsFocused()
        compose.onNodeWithText("Immediately", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE, runBlocking { app.home.state.first().effectiveHideScrolledMode })
        compose.captureNow("settings-home-hide-scrolled")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().effectiveHideScrolledMode == tv.tellypad.core.HideScrolledMode.RIGHT_AWAY } }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().effectiveHideScrolledMode == tv.tellypad.core.HideScrolledMode.OFF } }
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { runBlocking { app.home.state.first().effectiveHideScrolledMode == tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE } }
    }

    @Test
    fun `Followed channels row caps long channel lists on the right hand side`() {
        val app = compose.activity.application as TellypadApp
        val channels = (1..20).map { i ->
            tv.tellypad.core.FollowedYouTubeChannel("UC0000000000000000000%03d".format(i), "Channel $i")
        }
        runBlocking {
            app.home.importYouTubeSubscriptions(
                accountName = "alex@example.invalid",
                channels = channels.map { tv.tellypad.core.YouTubeChannelRef(it.channelId, it.name) },
            )
        }
        compose.openGroup("YouTube", 1)
        compose.onNodeWithText("Followed channels").assertIsFocused()
        compose.onNodeWithText("Channel 1, Channel 2, +18 more", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `Setup moves to Profiles and sync once its banner is dismissed, and Back returns there`() {
        val app = compose.activity.application as TellypadApp
        app.home.dismissSetupBanner()
        compose.waitFor { compose.onAllNodesWithText("Finish setting up").fetchSemanticsNodes().isEmpty() }
        compose.captureNow("settings-after-setup")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, SettingsGroups.indexOf("Profiles and sync") - 1)
        compose.onNodeWithText("Profiles and sync").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Set up Tellypad").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Allow permissions").assertIsFocused()
        // A page opened from Setup goes back to it first.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Continue").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Home button opens Tellypad").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Set up Tellypad").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Profiles and sync").assertIsFocused()
    }

    @Test
    fun `settings say what they need instead of Off`() {
        val app = compose.activity.application as TellypadApp
        compose.openGroup("Movies and shows", 4)
        compose.onNodeWithText("Suggested movies and shows").assert(hasText("Needs a key"))
        compose.onNodeWithText("Remember what I watch").assert(hasText("Needs permission"))
        compose.onNodeWithText("Remember what I watch").assert(hasContentDescription("Opens Android settings"))
        // With a key it's a switch.
        app.home.setTmdbKey("test-tmdb-key")
        compose.waitFor { compose.onAllNodesWithText("Needs a key").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Suggested movies and shows").assert(hasContentDescription("Off"))
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { app.saved.tmdbRecommendations }
        compose.onNodeWithText("Suggested movies and shows").assert(hasContentDescription("On"))
    }
}
