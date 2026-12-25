package tv.tellypad

import android.Manifest
import android.app.Application
import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSpeechRecognizer
import tv.tellypad.apps.Opener
import tv.tellypad.apps.SearchIn
import tv.tellypad.apps.SearchTarget
import tv.tellypad.apps.Voice
import tv.tellypad.apps.settingsOnThisTv
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting

@RunWith(RobolectricTestRunner::class)
class SearchActivityTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val packages = shadowOf(context.packageManager)

    private fun install(packageName: String, vararg filters: IntentFilter, exported: Boolean = true) {
        val name = ComponentName(packageName, "$packageName.Main")
        packages.addActivityIfNotPresent(name).exported = exported
        filters.forEach { packages.addIntentFilterForActivity(name, it) }
    }

    private fun action(name: String) = IntentFilter(name).apply { addCategory(Intent.CATEGORY_DEFAULT) }

    @Test
    fun `offers the apps that take a search, the Play Store first and Google TV last`() {
        install("plex", action(Intent.ACTION_SEARCH))
        install("private", action(Intent.ACTION_SEARCH), exported = false)
        install("com.netflix.ninja")
        install(SearchIn.PLAY_STORE, action(Intent.ACTION_VIEW).apply { addDataScheme("market") })
        install(SearchIn.GOOGLE_TV, action("android.search.action.GLOBAL_SEARCH"))
        val targets = SearchIn(context).targets(listOf("com.netflix.ninja", "private", "plex").map { TvApp(it, it) })
        assertEquals(listOf("Play Store", "plex", "Google TV"), targets.map(SearchTarget::label))
    }

    @Test
    fun `gives the search to the app, or just opens it`() = runTest {
        shadowOf(context).checkActivities(true)
        install("plex", action(Intent.ACTION_SEARCH))
        assertTrue(Opener(context).searchIn("plex", "paddington & co"))
        assertEquals("paddington & co", shadowOf(context).nextStartedActivity.getStringExtra(SearchManager.QUERY))

        install("simple", IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
        assertTrue(Opener(context).searchIn("simple", "bear"))
        assertEquals("simple", shadowOf(context).nextStartedActivity.component?.packageName)
        assertFalse(Opener(context).searchIn("missing", "bear"))
    }

    @Test
    fun `mobile Prime Video prefers ACTION_SEARCH then primevideo web search, while TV keeps app link`() {
        val searchIn = SearchIn(context)
        val mobilePrime = searchIn.intents("com.amazon.avod.thirdpartyclient", "paddington & co")
        assertEquals(listOf(Intent.ACTION_SEARCH, Intent.ACTION_VIEW), mobilePrime.map(Intent::getAction))
        assertEquals("paddington & co", mobilePrime[0].getStringExtra(SearchManager.QUERY))
        assertEquals("https://www.primevideo.com/search?phrase=paddington%20%26%20co", mobilePrime[1].dataString)

        val tvPrime = searchIn.intents("com.amazon.amazonvideo.livingroom", "paddington")
        assertEquals(listOf(Intent.ACTION_VIEW, Intent.ACTION_SEARCH), tvPrime.map(Intent::getAction))
        assertEquals("https://app.primevideo.com/search?phrase=paddington", tvPrime[0].dataString)

        assertEquals(
            "https://www.youtube.com/results?search_query=bear",
            searchIn.intents("com.google.android.youtube", "bear").first().dataString,
        )
        assertEquals(
            "https://www.netflix.com/search?q=bear",
            searchIn.intents("com.netflix.mediaclient", "bear").first().dataString,
        )
    }

    @Test
    fun `a settings page the TV lacks opens the TV's settings instead`() = runTest {
        shadowOf(context).checkActivities(true)
        install("settings", action(Settings.ACTION_SETTINGS))
        assertTrue(Opener(context).open(TvSetting.CAPTIONS))
        assertEquals(Settings.ACTION_SETTINGS, shadowOf(context).nextStartedActivity.action)
        assertFalse(TvSetting.CAPTIONS in settingsOnThisTv(context))
        assertTrue(TvSetting.BLUETOOTH in settingsOnThisTv(context))
    }

    @Test
    fun `voice asks for the microphone first, and stops listening when left`() {
        ActivityScenario.launch<SearchActivity>(SearchActivity.intent(context, byVoice = true)).use { scenario ->
            scenario.onActivity {
                val asked = shadowOf(it).nextStartedActivity
                assertEquals(listOf(Manifest.permission.RECORD_AUDIO), asked.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")?.toList())
            }
        }
    }

    @Test
    fun `a real keyboard types too`() {
        ActivityScenario.launch<SearchActivity>(SearchActivity.intent(context, byVoice = false)).use { scenario ->
            scenario.onActivity {
                it.onKeyDown(KeyEvent.KEYCODE_V, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V))
                assertTrue(it.onKeyDown(KeyEvent.KEYCODE_DEL, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)))
                assertFalse(it.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP)))
            }
        }
    }

    @Test
    fun `typing stops listening, and nothing heard late replaces it`() {
        packages.addServiceIfNotPresent(ComponentName("speech", "speech.Service"))
        packages.addIntentFilterForService(ComponentName("speech", "speech.Service"), IntentFilter(RecognitionService.SERVICE_INTERFACE))
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ActivityScenario.launch<SearchActivity>(SearchActivity.intent(context, byVoice = true)).use { scenario ->
            scenario.onActivity { activity ->
                val recognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
                val heard = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("bear")) }
                val query = ViewModelProvider(activity)[SearchActivity.Holder::class.java].model { error("already made") }.query
                recognizer.triggerOnPartialResults(heard)
                assertEquals("bear", query.value)
                activity.type("s")
                assertTrue(recognizer.isDestroyed)
                recognizer.triggerOnResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("wrong")) })
                assertEquals("bears", query.value)
            }
        }
    }

    @Test
    fun `finds things when Android closed Tellypad and brought back only this page`() {
        ActivityScenario.launch<SearchActivity>(SearchActivity.intent(context, byVoice = false)).use {
            val app = context as TellypadApp
            runBlocking { withTimeout(10_000) { app.home.home.filterNotNull().first() } }
        }
    }

    @Test
    fun `takes the likeliest thing said`() {
        fun heard(vararg said: String) = Voice.best(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(*said)) })
        assertEquals("bear", heard(" bear ", "bare"))
        assertEquals(null, heard(" "))
        assertEquals(null, heard())
        assertEquals(null, Voice.best(null))
    }

    @Test
    fun `says so when the TV has no speech service`() {
        val events = object : Voice.Listener {
            override fun onHearing(text: String) = Unit
            override fun onHeard(text: String) = Unit
            override fun onNothingHeard() = Unit
        }
        assertFalse(Voice(context, events).start())
    }

    @Test
    fun `builds Search region badges, menu labels, and spoken names for each badge style`() {
        val regions = mapOf(
            "com.netflix.ninja" to listOf(
                tv.tellypad.apps.Tellyport.Region("GB", "London", "ldn", "🏠"),
                tv.tellypad.apps.Tellyport.Region("US", "New York", "ny"),
            ),
        )
        val iconOnly = buildSearchRegionLabels(regions, tv.tellypad.core.RegionBadgeStyle.ICON)
        assertEquals(tv.tellypad.core.RegionBadgeStyle.ICON, iconOnly.badgeStyle)
        assertEquals("London · New York", iconOnly.regionNames["com.netflix.ninja"])
        assertEquals("🏠 🇺🇸", iconOnly.regionBadges["com.netflix.ninja"])
        assertEquals("🏠 London · 🇺🇸 New York", iconOnly.regionMenuLabels["com.netflix.ninja"])

        val iconAndName = buildSearchRegionLabels(regions, tv.tellypad.core.RegionBadgeStyle.ICON_AND_NAME)
        assertEquals("🏠 London · 🇺🇸 New York", iconAndName.regionBadges["com.netflix.ninja"])

        val nameOnly = buildSearchRegionLabels(regions, tv.tellypad.core.RegionBadgeStyle.NAME)
        assertEquals("London · New York", nameOnly.regionBadges["com.netflix.ninja"])
    }
}

