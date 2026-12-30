package tv.tellypad

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.apps.Opener
import tv.tellypad.apps.SearchTarget
import tv.tellypad.apps.Tellyport
import tv.tellypad.core.HomeApps
import tv.tellypad.core.Title
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem
import tv.tellypad.core.WatchOption
import tv.tellypad.core.Watchable
import tv.tellypad.core.YouTubeVideo
import tv.tellypad.data.LocalArt
import tv.tellypad.data.YouTubeQuotaExceededException
import tv.tellypad.data.YouTubeSource
import tv.tellypad.ui.Listening
import tv.tellypad.ui.SearchActions
import tv.tellypad.ui.SearchScreen
import tv.tellypad.ui.TellypadTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-television-xhdpi")
class YouTubeSearchAppTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `SearchModel fetches YouTube videos and SearchScreen opens them on OK`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val home = MutableStateFlow<HomeState?>(
            HomeState(
                apps = HomeApps(emptyList(), emptyList()),
                watching = emptyList(),
                searchesTitles = false,
            ),
        )
        val videos = listOf(
            YouTubeVideo("dQw4w9WgXcQ", "Building a Woodworking Bench", "Workshop Channel", null),
            YouTubeVideo("abc_123-XYZ", "Bench Joinery Basics", "Hand Tools TV", null),
        )
        val youtubeSource = object : YouTubeSource {
            override suspend fun search(query: String): List<YouTubeVideo> = videos
        }
        val model = SearchModel(
            home = home,
            searchable = flowOf(Searchable()),
            source = flowOf(null),
            watchable = flowOf(Watchable(home = "GB", packages = emptyMap())),
            scope = scope,
            youtube = flowOf(youtubeSource),
        )
        model.query.value = "bench"
        scope.advanceUntilIdle()

        val results = model.results.value
        assertEquals(videos, results.youtubeVideos)

        var opened: YouTubeVideo? = null
        val app = ApplicationProvider.getApplicationContext<TellypadApp>()
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalArt provides app.art) {
                    SearchScreen(
                        query = "bench",
                        results = results,
                        listening = Listening.NO,
                        searchesTitles = true,
                        settingNames = emptyMap(),
                        appNames = emptyMap(),
                        actions = object : SearchActions {
                            override fun type(text: String) {}
                            override fun delete() {}
                            override fun listen() {}
                            override fun stopListening() {}
                            override fun open(app: TvApp) {}
                            override fun open(setting: TvSetting) {}
                            override fun open(video: YouTubeVideo) { opened = video }
                            override fun resume(item: WatchItem) {}
                            override fun watch(title: Title, option: WatchOption) {}
                            override fun searchIn(target: SearchTarget, title: Title?) {}
                            override fun close() {}
                        },
                    )
                }
            }
        }
        compose.onNodeWithText("YouTube").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.onNodeWithContentDescription("Building a Woodworking Bench, Workshop Channel").assertIsFocused()
        compose.captureNow("search-youtube-videos")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(videos.first(), opened)
    }

    @Test
    fun `typing slowly is one YouTube search, and a spoken one doesn't wait`() = runTest {
        val asked = mutableListOf<String>()
        val model = SearchModel(
            home = flowOf(HomeState(apps = HomeApps(emptyList(), emptyList()), watching = emptyList(), searchesTitles = false)),
            searchable = flowOf(Searchable()),
            source = flowOf(null),
            watchable = flowOf(Watchable(home = "GB", packages = emptyMap())),
            scope = backgroundScope,
            youtube = flowOf(object : YouTubeSource {
                override suspend fun search(query: String): List<YouTubeVideo> {
                    asked += query
                    return emptyList()
                }
            }),
        )
        "bench".forEach {
            model.type(it.toString())
            testScheduler.advanceTimeBy(1_500)
        }
        assertEquals(emptyList<String>(), asked)
        testScheduler.advanceTimeBy(1_000)
        assertEquals(listOf("bench"), asked)

        // What's heard is shown as it's spoken, so the search may already be waiting.
        model.query.value = "cats"
        testScheduler.advanceTimeBy(500)
        assertEquals(listOf("bench"), asked)
        model.hear("cats")
        testScheduler.runCurrent()
        assertEquals(listOf("bench", "cats"), asked)
    }

    @Test
    fun `SearchModel surfaces YouTube quota error`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val home = MutableStateFlow<HomeState?>(
            HomeState(apps = HomeApps(emptyList(), emptyList()), watching = emptyList(), searchesTitles = false),
        )
        val model = SearchModel(
            home = home,
            searchable = flowOf(Searchable()),
            source = flowOf(null),
            watchable = flowOf(Watchable(home = "GB", packages = emptyMap())),
            scope = scope,
            youtube = flowOf(object : YouTubeSource {
                override suspend fun search(query: String): List<YouTubeVideo> = throw YouTubeQuotaExceededException()
            }),
        )
        model.query.value = "cats"
        scope.advanceUntilIdle()
        assertEquals(YouTubeProblem.QUOTA_EXCEEDED, model.results.value.youtubeProblem)
    }

    @Test
    fun `Opener openYouTubeVideo launches direct watch URL in YouTube TV app`() = runTest {
        val packages = shadowOf(context.packageManager)
        val ytActivity = ComponentName("com.google.android.youtube.tv", "com.google.android.apps.youtube.tv.activity.ShellActivity")
        packages.addActivityIfNotPresent(ytActivity)
        packages.addIntentFilterForActivity(
            ytActivity,
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) },
        )
        packages.addIntentFilterForActivity(
            ytActivity,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
                addDataAuthority("www.youtube.com", null)
            },
        )
        shadowOf(context).checkActivities(true)
        val opener = Opener(context, Tellyport(context))

        val video = YouTubeVideo("dQw4w9WgXcQ", "Test Video", "Test Channel", null)
        assertTrue(opener.openYouTubeVideo(video))
        val launched = shadowOf(context).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, launched.action)
        assertEquals(Uri.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ"), launched.data)
        assertEquals("com.google.android.youtube.tv", launched.`package`)

        // Resuming a YouTube Continue watching item with a cached i.ytimg.com thumbnail (and no explicit link)
        // opens that specific video directly instead of reopening YouTube's last screen.
        val watchItem = WatchItem(
            packageName = "com.google.android.youtube.tv",
            title = "Test Video",
            positionMillis = 120_000,
            durationMillis = 900_000,
            art = "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
            link = null,
        )
        assertTrue(opener.resume(watchItem))
        val resumed = shadowOf(context).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, resumed.action)
        assertEquals(Uri.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ"), resumed.data)
        assertEquals("com.google.android.youtube.tv", resumed.`package`)
    }
}
