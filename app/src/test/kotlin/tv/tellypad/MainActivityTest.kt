package tv.tellypad

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.FeatureInfo
import android.content.pm.PackageManager
import android.media.tv.TvContract
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import tv.tellypad.apps.ButtonService
import tv.tellypad.apps.SharedWatching
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class MainActivityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun `opens on something the remote can select`() {
        compose.waitFor { compose.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Live TV").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val opened = shadowOf(compose.activity.application)
        compose.waitFor { opened.peekNextStartedActivity() != null }
        assertEquals(LiveTvActivity::class.java.name, opened.nextStartedActivity.component?.className)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithContentDescription("Tellypad settings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        val app = shadowOf(compose.activity.application)
        compose.waitFor { app.peekNextStartedActivity() != null }
        assertEquals(Settings.ACTION_SETTINGS, app.nextStartedActivity.action)
    }

    @Test
    fun `can be the TV's home app`() {
        assertNotNull(launched(Intent.CATEGORY_HOME))
    }

    @Test
    fun `has an icon on phones, and stays in landscape there`() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, launched(Intent.CATEGORY_LAUNCHER)!!.screenOrientation)
    }

    @Test
    fun `can be installed on phones as well as TVs`() {
        val app = compose.activity
        val features = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_CONFIGURATIONS).reqFeatures.orEmpty()
        assertEquals(emptyList<String>(), features.filter { it.flags and FeatureInfo.FLAG_REQUIRED != 0 }.mapNotNull { it.name })
    }

    @Test
    fun `stays out of the recent apps`() {
        assertTrue(launched(Intent.CATEGORY_LEANBACK_LAUNCHER)!!.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0)
    }

    @Test
    fun `picks the kind of thing asked for`() {
        compose.runOnUiThread { compose.activity.pickForMe(tv.tellypad.core.PickKind.SHOW) }
        val started = shadowOf(compose.activity).nextStartedActivity
        assertTrue(started.filterEquals(PickActivity.intent(compose.activity, tv.tellypad.core.PickKind.SHOW)))
        assertEquals("SHOW", started.getStringExtra("kind"))
    }

    @Test
    fun `with everything set up, no banner shows, even while Android is starting the service`() {
        setUp()
        shadowOf(compose.activity.application).grantPermissions(SharedWatching.PERMISSION)
        // Every frame counts: a banner that comes and goes moves the apps.
        compose.mainClock.autoAdvance = false
        compose.activityRule.scenario.recreate()
        var banners = 0
        compose.waitUntil(5_000) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            banners += count(FINISH) + count(LOST)
            count("Live TV") > 0
        }
        assertEquals(0, banners)
    }

    @Test
    fun `says the buttons are lost the next time Home comes up, not while it's in use`() {
        setUp()
        returnHome()
        shadowOf(Looper.getMainLooper()).idleFor(SERVICE_START_MILLIS, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
        assertEquals(0, count(LOST))
        // The TV is slow to say what's allowed: the banner mustn't wait for it and then move the apps.
        (compose.activity.application as TellypadApp).io = StandardTestDispatcher()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals(1, count(LOST))
    }

    @Test
    fun `returning from an app keeps Home visible while the new visit refreshes`() {
        compose.waitFor { count("Live TV") > 0 }
        (compose.activity.application as TellypadApp).io = StandardTestDispatcher()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals(1, count("Live TV"))
    }

    @Test
    fun `a game's chip changes while Home is showing, and its card goes at the next visit`() {
        val app = compose.activity.application as TestTellypadApp
        val sport = tv.tellypad.core.FollowedSport("soccer/eng.1", "Premier League")
        var game = tv.tellypad.core.SportEvent(
            id = "701",
            leagueId = sport.leagueId,
            leagueName = sport.leagueName,
            name = "Arsenal at Chelsea",
            startMillis = System.currentTimeMillis(),
            state = tv.tellypad.core.SportEvent.State.LIVE,
        )
        app.sportsSource = object : tv.tellypad.data.SportsSource {
            override suspend fun scoreboard(league: tv.tellypad.core.SportLeague, saved: List<tv.tellypad.core.SportEvent>) = listOf(game)
            override suspend fun current(league: tv.tellypad.core.SportLeague) = listOf(game)
            override suspend fun teams(league: tv.tellypad.core.SportLeague) = emptyList<tv.tellypad.core.SportTeam>()
        }
        app.home.toggleFollowSport(sport, app.sportsSource)
        runBlocking { app.home.state.first { it.cachedSportEvents.isNotEmpty() } }
        returnHome()
        compose.waitFor { count("Chelsea v Arsenal") > 0 && count("Live") > 0 }

        game = game.copy(state = tv.tellypad.core.SportEvent.State.FINAL)
        app.home.refreshSports(app.sportsSource, force = true)
        compose.waitFor { count("Full time") > 0 }

        returnHome()
        compose.waitFor { count("Chelsea v Arsenal") == 0 && count("Live TV") > 0 }
    }

    @Test
    fun `games show without waiting for a slow guide, and stay put and selected when it's ready`() = withSlowGuide { app, guide ->
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        val selected = compose.onNode(isFocused()).fetchSemanticsNode()
        val before = selected.id to selected.boundsInRoot
        assertTrue(described(selected).contains("Everton v Fulham"))

        app.testLiveChannels = listOf(sportsChannel, tv.tellypad.core.LiveChannel(2L, name = "Sky News"))
        guide.countDown()
        compose.waitFor { cards("Sky News") > 0 }
        val after = compose.onNode(isFocused()).fetchSemanticsNode()
        assertEquals(before, after.id to after.boundsInRoot)

        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(tuned, nextOpened())
        compose.press(KeyEvent.KEYCODE_BACK)
        assertEquals(first, compose.onNode(isFocused()).fetchSemanticsNode().id)
    }

    @Test
    fun `a game chosen before the guide is ready opens on its channel once it is`() = withSlowGuide { app, guide ->
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Finding where to watch…", ShadowToast.getTextOfLatestToast())
        assertNull(shadowOf(app).peekNextStartedActivity())

        app.testLiveChannels = listOf(sportsChannel)
        guide.countDown()
        assertEquals(tuned, nextOpened())
    }

    /** What's selected when Home comes up. */
    private var first = 0
    private val sportsChannel = tv.tellypad.core.LiveChannel(1L, name = "Sky Sports", nowPlaying = "Live: Chelsea v Arsenal")
    private val tuned = TvContract.buildChannelUri(1L)

    private fun nextOpened(): Uri? {
        val app = shadowOf(compose.activity.application)
        compose.waitFor { app.peekNextStartedActivity() != null }
        return app.nextStartedActivity.data
    }

    private fun described(node: SemanticsNode) =
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString() +
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString()

    private fun cards(name: String) = compose.onAllNodes(hasContentDescription(name, substring = true)).fetchSemanticsNodes().size

    /** Home on screen with a live game and a later one, while the guide is still being read. */
    private fun withSlowGuide(test: (TestTellypadApp, CountDownLatch) -> Unit) {
        val app = compose.activity.application as TestTellypadApp
        val sport = tv.tellypad.core.FollowedSport("soccer/eng.1", "Premier League")
        val live = tv.tellypad.core.SportEvent(
            id = "701",
            leagueId = sport.leagueId,
            leagueName = sport.leagueName,
            name = "Arsenal at Chelsea",
            homeTeamName = "Chelsea",
            awayTeamName = "Arsenal",
            startMillis = System.currentTimeMillis(),
            state = tv.tellypad.core.SportEvent.State.LIVE,
        )
        val later = live.copy(
            id = "702",
            name = "Fulham at Everton",
            homeTeamName = "Everton",
            awayTeamName = "Fulham",
            startMillis = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(5),
            state = tv.tellypad.core.SportEvent.State.UPCOMING,
        )
        app.sportsSource = object : tv.tellypad.data.SportsSource {
            override suspend fun scoreboard(league: tv.tellypad.core.SportLeague, saved: List<tv.tellypad.core.SportEvent>) = listOf(live, later)
            override suspend fun current(league: tv.tellypad.core.SportLeague) = listOf(live, later)
            override suspend fun teams(league: tv.tellypad.core.SportLeague) = emptyList<tv.tellypad.core.SportTeam>()
        }
        app.home.toggleFollowSport(sport, app.sportsSource)
        runBlocking { app.home.state.first { it.cachedSportEvents.isNotEmpty() } }
        val guide = CountDownLatch(1)
        app.onReadingCatalog = { guide.await() }
        try {
            compose.activityRule.scenario.recreate()
            compose.waitFor { count("Chelsea v Arsenal") > 0 && compose.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
            first = compose.onNode(isFocused()).fetchSemanticsNode().id
            while (!described(compose.onNode(isFocused()).fetchSemanticsNode()).contains("Live TV")) compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
            test(app, guide)
        } finally {
            guide.countDown()
        }
    }

    @Test
    fun `live channels whose app isn't on this TV aren't on Home`() {
        val app = compose.activity.application as TestTellypadApp
        val added = tv.tellypad.core.UkGuide.live(null, now = 0).first { it.name == "BBC News" }
        app.testLiveChannels = listOf(added, tv.tellypad.core.LiveChannel(1L, name = "Sky News"))
        fun cards(channel: String) = compose.onAllNodes(hasContentDescription(channel, substring = true)).fetchSemanticsNodes().size
        returnHome()
        compose.waitFor { cards("Sky News") > 0 }
        assertEquals(0, cards("BBC News"))
    }

    @Test
    fun `shows a new version when Home comes up, unless checking is off`() {
        val app = compose.activity.application as TestTellypadApp
        // It checks without being asked.
        compose.waitFor { app.checks.get() == 1 }
        app.home.setChecksForUpdates(false)
        compose.waitFor { runBlocking { !app.home.state.first().checksForUpdates } }
        app.releases = """[{"tag_name": "v20", "html_url": "https://github.com/mikelward/tellypad/releases/tag/v20"}]"""
        runBlocking { app.updater.check() }
        returnHome()
        assertEquals(0, count("Settings, update available"))
        app.home.setChecksForUpdates(true)
        compose.waitFor { count("Settings, update available") > 0 }
    }

    @Test
    fun `headphones button opens native TV media output dialog when available`() {
        val app = compose.activity.application as TestTellypadApp
        app.home.dismissSetupBanner()
        app.tvMediaOutputIntentOverride = {
            Intent(tv.tellypad.apps.ACTION_TV_MEDIA_OUTPUT_DIALOG)
                .setComponent(ComponentName(tv.tellypad.apps.SYSTEM_UI_PACKAGE, "com.android.systemui.tv.media.TvMediaOutputDialogActivity"))
        }
        compose.waitFor { count("Live TV") > 0 && count(FINISH) == 0 }
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.onNodeWithContentDescription("Headphones").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)

        val shadowApp = shadowOf(compose.activity.application)
        compose.waitFor { shadowApp.peekNextStartedActivity() != null }
        assertEquals(tv.tellypad.apps.ACTION_TV_MEDIA_OUTPUT_DIALOG, shadowApp.nextStartedActivity.action)
    }

    @Test
    fun `headphones button falls back to Bluetooth audio overlay when native output dialog is absent`() {
        val app = compose.activity.application as TestTellypadApp
        app.home.dismissSetupBanner()
        app.tvMediaOutputIntentOverride = { null }
        val toggles = mutableListOf<Pair<String, Boolean>>()
        var acceptToggle = true
        var devices = listOf(
            tv.tellypad.core.PairedBluetoothAudio(
                "AA:BB:CC:DD:EE:01",
                "WH-1000XM5",
                tv.tellypad.core.PairedBluetoothAudio.ConnectionState.CONNECTED,
                batteryPercent = 80,
            ),
            tv.tellypad.core.PairedBluetoothAudio(
                "AA:BB:CC:DD:EE:02",
                "Pixel Buds Pro",
                tv.tellypad.core.PairedBluetoothAudio.ConnectionState.DISCONNECTED,
            ),
        )
        app.bluetoothAudioController = object : tv.tellypad.apps.BluetoothAudioController {
            override fun hasPermission() = true
            override suspend fun pairedDevices() = devices
            override suspend fun setConnected(address: String, connect: Boolean): Boolean {
                toggles += address to connect
                if (acceptToggle) {
                    devices = devices.map { d ->
                        if (d.address == address) {
                            d.copy(
                                state = if (connect) {
                                    tv.tellypad.core.PairedBluetoothAudio.ConnectionState.CONNECTED
                                } else {
                                    tv.tellypad.core.PairedBluetoothAudio.ConnectionState.DISCONNECTED
                                },
                                batteryPercent = if (connect) 75 else null,
                            )
                        } else {
                            d
                        }
                    }
                }
                return acceptToggle
            }
            override fun changes() = kotlinx.coroutines.flow.emptyFlow<Unit>()
        }

        compose.waitFor { count("Live TV") > 0 && count(FINISH) == 0 }
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.onNodeWithContentDescription("Headphones").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)

        compose.waitFor { count("WH-1000XM5") > 0 && count("Connected · 80%") > 0 }
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { count("Connected · 75%") > 0 }
        assertEquals(listOf("AA:BB:CC:DD:EE:02" to true), toggles)

        // Refused disconnect surfaces a toast rather than failing silently.
        acceptToggle = false
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitFor { toggles.size == 2 }
        assertEquals("Couldn't disconnect Pixel Buds Pro", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `cycleProfileIntent cycles through overlay before dwell commits and opens Profiles when only one exists`() {
        val app = compose.activity.application as TellypadApp
        compose.waitFor { count("Live TV") > 0 }

        // With only one profile, opens Profiles settings.
        compose.runOnUiThread {
            compose.activity.handleCycleProfileIntent(MainActivity.cycleProfileIntent(compose.activity))
        }
        val shadowApp = shadowOf(compose.activity.application)
        compose.waitFor { shadowApp.peekNextStartedActivity() != null }
        assertEquals(SettingsActivity::class.java.name, shadowApp.nextStartedActivity.component?.className)

        // With 3 profiles, pressing twice before the dwell expires cycles immediately from Alex -> Sam -> Kids
        // and only commits the switch to Kids after the dwell timer finishes.
        app.home.addProfile("Sam", defaultName = "Alex")
        compose.waitFor { runBlocking { app.home.state.first().profiles.size } == 2 }
        app.home.addProfile("Kids", defaultName = "Alex")
        // Saved isn't enough: the button goes by what Home has drawn, which is a moment later.
        compose.waitFor { compose.activity.cachedProfiles.size == 3 }
        val firstId = runBlocking { app.home.state.first().activeProfileId }
        val kidsId = runBlocking { app.home.state.first().profiles.first { it.name == "Kids" }.id }

        compose.activity.cycleDwellMillis = 150L
        compose.runOnUiThread {
            compose.activity.handleCycleProfileIntent(MainActivity.cycleProfileIntent(compose.activity))
            compose.activity.handleCycleProfileIntent(MainActivity.cycleProfileIntent(compose.activity))
        }
        // Active profile has not switched yet during the dwell window.
        assertEquals(firstId, runBlocking { app.home.state.first().activeProfileId })
        // After the dwell finishes, switches directly to Kids without committing Sam.
        compose.waitFor { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == "Switched to Kids" }
        assertEquals(kidsId, runBlocking { app.home.state.first().activeProfileId })

        // Single press wraps from Kids back to Alex after the dwell.
        compose.waitFor { compose.activity.cachedActiveProfileId == kidsId }
        compose.runOnUiThread {
            compose.activity.handleCycleProfileIntent(MainActivity.cycleProfileIntent(compose.activity))
        }
        compose.waitFor { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == "Switched to Alex" }
        assertEquals(firstId, runBlocking { app.home.state.first().activeProfileId })
    }

    @Test
    fun `pressing Switch profile twice before Home has the profiles moves on two`() {
        val activity = compose.activity
        val app = activity.application as TellypadApp
        app.home.addProfile("Sam", defaultName = "Alex")
        compose.waitFor { runBlocking { app.home.state.first().profiles.size } == 2 }
        app.home.addProfile("Kids", defaultName = "Alex")
        compose.waitFor { runBlocking { app.home.state.first().profiles.size } == 3 }
        activity.cycleDwellMillis = 150L
        val slow = kotlinx.coroutines.CompletableDeferred<Unit>()
        activity.readSaved = { slow.await(); app.home.state.first() }
        // Home forgets them when it's left, and has to read them again.
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.runOnUiThread {
            assertTrue(activity.cachedProfiles.isEmpty())
            repeat(2) { activity.handleCycleProfileIntent(MainActivity.cycleProfileIntent(activity)) }
            slow.complete(Unit)
        }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitFor { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() != null }
        assertEquals("Switched to Kids", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    /** The Home button is on and allowed; no service ever starts under Robolectric. */
    private fun setUp() {
        val app = compose.activity.application as TellypadApp
        val service = ComponentName(app, ButtonService::class.java).flattenToString()
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, service)
        app.home.setHomeButton(true)
        compose.waitFor { runBlocking { app.home.state.first() }.homeButton }
    }

    private fun returnHome() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitFor { count("Live TV") > 0 }
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text) or hasContentDescription(text)).fetchSemanticsNodes().size

    private fun launched(category: String): ActivityInfo? = compose.activity.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
        .map { it.activityInfo }
        .find { it.name == MainActivity::class.java.name }
}

private const val FINISH = "Finish setting up Tellypad"
private const val LOST = "The remote's buttons aren't opening Tellypad. In Accessibility, turn it off, then on."
