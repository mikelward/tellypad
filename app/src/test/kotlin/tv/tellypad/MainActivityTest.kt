package tv.tellypad

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.FeatureInfo
import android.content.pm.PackageManager
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import tv.tellypad.apps.ButtonService
import tv.tellypad.apps.SharedWatching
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
            count("Tellypad settings") > 0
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
        compose.waitFor { count("Chelsea v Arsenal") == 0 && count("Tellypad settings") > 0 }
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
        compose.waitFor { count("Tellypad settings") > 0 }
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text) or hasContentDescription(text)).fetchSemanticsNodes().size

    private fun launched(category: String): ActivityInfo? = compose.activity.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
        .map { it.activityInfo }
        .find { it.name == MainActivity::class.java.name }
}

private const val FINISH = "Finish setting up Tellypad"
private const val LOST = "The remote's buttons aren't opening Tellypad. In Accessibility, turn it off, then on."
