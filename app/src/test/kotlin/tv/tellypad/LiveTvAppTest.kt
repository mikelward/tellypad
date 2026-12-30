package tv.tellypad

import android.app.Application
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.media.tv.TvContract
import android.media.tv.TvContract.Channels
import android.media.tv.TvContract.Programs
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.apps.LiveTvGuide
import tv.tellypad.apps.Opener
import tv.tellypad.apps.SearchTarget
import tv.tellypad.apps.SharedWatching
import tv.tellypad.apps.Tellyport
import tv.tellypad.core.HomeApps
import tv.tellypad.core.LiveChannel
import tv.tellypad.core.Title
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.AustralianGuide
import tv.tellypad.core.UkGuide
import tv.tellypad.core.WatchItem
import tv.tellypad.core.WatchOption
import tv.tellypad.core.Watchable
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.Listening
import tv.tellypad.ui.SearchActions
import tv.tellypad.ui.SearchScreen
import tv.tellypad.ui.TellypadTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-television-xhdpi")
class LiveTvAppTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `LiveTvGuide reads browsable live channels and currently-airing programs when READ_TV_LISTINGS is granted`() {
        val now = 1_000_000L
        val channelsCursor = MatrixCursor(
            arrayOf(
                Channels._ID,
                Channels.COLUMN_DISPLAY_NUMBER,
                Channels.COLUMN_DISPLAY_NAME,
                Channels.COLUMN_BROWSABLE,
                Channels.COLUMN_TYPE,
                Channels.COLUMN_PACKAGE_NAME,
            ),
        ).apply {
            addRow(arrayOf<Any?>(1L, "101", "BBC One", 1L, Channels.TYPE_DVB_T, "com.tv.tuner"))
            addRow(arrayOf<Any?>(2L, null, "Preview Row", 1L, Channels.TYPE_PREVIEW, "bbc.iplayer.android"))
        }
        val programsCursor = MatrixCursor(
            arrayOf(
                Programs.COLUMN_CHANNEL_ID,
                Programs.COLUMN_TITLE,
                Programs.COLUMN_START_TIME_UTC_MILLIS,
                Programs.COLUMN_END_TIME_UTC_MILLIS,
            ),
        ).apply {
            addRow(arrayOf<Any?>(1L, "Match of the Day", now - 10_000L, now + 50_000L))
        }
        val info = ProviderInfo().apply { authority = TvContract.AUTHORITY }
        val provider = Robolectric.buildContentProvider(FakeLiveTvProvider::class.java).create(info).get()
        provider.channelsCursor = channelsCursor
        provider.programsCursor = programsCursor

        assertEquals(emptyList<LiveChannel>(), LiveTvGuide(context, now = { now }).load())

        shadowOf(context).grantPermissions(SharedWatching.PERMISSION)
        val loaded = LiveTvGuide(context, now = { now }).load()
        assertEquals(1, loaded.size)
        assertEquals("101 BBC One", loaded.single().label)
        assertEquals("Match of the Day", loaded.single().nowPlaying)
        assertEquals(now + 50_000L, loaded.single().programEndsAtMillis)
        assertEquals(
            listOf(Channels.CONTENT_URI, TvContract.buildProgramsUriForChannel(1L, now, now + 6 * 60 * 60 * 1000L)),
            provider.queriedUris,
        )
        assertTrue(provider.projections.all { it != null && it.isNotEmpty() })
    }

    @Test
    fun `LiveTvGuide filters out empty Play Movies 1-1 rows by input ID or legacy channel name`() {
        val now = 1_000_000L
        val info = ProviderInfo().apply { authority = TvContract.AUTHORITY }
        val provider = Robolectric.buildContentProvider(FakeLiveTvProvider::class.java).create(info).get()
        fun channelsCursor() = MatrixCursor(
            arrayOf(
                Channels._ID,
                Channels.COLUMN_DISPLAY_NUMBER,
                Channels.COLUMN_DISPLAY_NAME,
                Channels.COLUMN_BROWSABLE,
                Channels.COLUMN_TYPE,
                Channels.COLUMN_PACKAGE_NAME,
                Channels.COLUMN_INPUT_ID,
            ),
        ).apply {
            addRow(arrayOf<Any?>(1L, "1-1", "Play Movies", 1L, Channels.TYPE_OTHER, "com.google.android.tv", "com.google.android.tv/.Input"))
            addRow(arrayOf<Any?>(2L, "1-1", "Google Play Films", 1L, Channels.TYPE_OTHER, null, "com.google.android.videos/.tv.usecase.tvinput.playback.TvInputService"))
            addRow(arrayOf<Any?>(3L, "101", "BBC One", 1L, Channels.TYPE_DVB_T, "com.tv.tuner", "com.tv.tuner/.Tuner"))
        }
        fun emptyProgramsCursor() = MatrixCursor(
            arrayOf(
                Programs.COLUMN_CHANNEL_ID,
                Programs.COLUMN_TITLE,
                Programs.COLUMN_START_TIME_UTC_MILLIS,
                Programs.COLUMN_END_TIME_UTC_MILLIS,
            ),
        )
        shadowOf(context).grantPermissions(SharedWatching.PERMISSION)

        provider.channelsCursor = channelsCursor()
        provider.programsCursor = emptyProgramsCursor()
        val guide = LiveTvGuide(context, now = { now }).loadGuide() as tv.tellypad.apps.GuideState.Channels
        assertEquals(listOf(3L), guide.channels.map { it.channel.id })

        provider.channelsCursor = channelsCursor()
        provider.programsCursor = emptyProgramsCursor()
        assertEquals(listOf(3L), LiveTvGuide(context, now = { now }).load().map { it.id })
    }

    @Test
    fun `LiveTvGuide knows when the next program starts after a gap`() {
        val now = 1_000_000L
        val info = ProviderInfo().apply { authority = TvContract.AUTHORITY }
        val provider = Robolectric.buildContentProvider(FakeLiveTvProvider::class.java).create(info).get()
        provider.channelsCursor = MatrixCursor(arrayOf(Channels._ID, Channels.COLUMN_DISPLAY_NAME, Channels.COLUMN_TYPE)).apply {
            addRow(arrayOf<Any?>(1L, "BBC One", Channels.TYPE_DVB_T))
        }
        provider.programsCursor = MatrixCursor(
            arrayOf(
                Programs.COLUMN_CHANNEL_ID,
                Programs.COLUMN_TITLE,
                Programs.COLUMN_START_TIME_UTC_MILLIS,
                Programs.COLUMN_END_TIME_UTC_MILLIS,
            ),
        ).apply {
            addRow(arrayOf<Any?>(1L, "Next up", now + 10_000L, now + 50_000L))
            addRow(arrayOf<Any?>(1L, "Later", now + 50_000L, now + 90_000L))
        }
        shadowOf(context).grantPermissions(SharedWatching.PERMISSION)
        val channel = LiveTvGuide(context, now = { now }).load().single()
        assertEquals(null, channel.nowPlaying)
        assertEquals(now + 10_000L, channel.nextProgramStartsAtMillis)
    }

    @Test
    fun `a live channel stays in its place when the program that matched ends`() = runTest {
        val live = MutableStateFlow(
            listOf(LiveChannel(1L, null, "BBC One", nowPlaying = "Match of the Day"), LiveChannel(2L, null, "Match TV")),
        )
        val model = SearchModel(
            home = flowOf(HomeState(apps = HomeApps(emptyList(), emptyList()), watching = emptyList(), searchesTitles = false)),
            searchable = flowOf(Searchable()),
            source = flowOf(null),
            watchable = flowOf(Watchable(home = "GB")),
            scope = backgroundScope,
            liveChannels = live,
        )
        model.query.value = "match"
        testScheduler.runCurrent()
        val before = model.results.value.liveChannels.map { it.id }
        assertEquals(setOf(1L, 2L), before.toSet())

        live.value = live.value.map { if (it.id == 1L) it.copy(nowPlaying = "News") else it }
        testScheduler.runCurrent()
        assertEquals(before, model.results.value.liveChannels.map { it.id })
        assertEquals("News", model.results.value.liveChannels.first { it.id == 1L }.nowPlaying)

        // A new search only finds what matches it.
        model.query.value = "match t"
        testScheduler.runCurrent()
        assertEquals(listOf(2L), model.results.value.liveChannels.map { it.id })
    }

    @Test
    fun `SearchModel finds live TV channels locally and SearchScreen opens them on OK`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val home = MutableStateFlow<HomeState?>(
            HomeState(
                apps = HomeApps(dock = emptyList(), others = emptyList()),
                watching = emptyList(),
                searchesTitles = false,
            ),
        )
        val channels = listOf(
            LiveChannel(1L, "101", "BBC One", nowPlaying = "Match of the Day"),
            LiveChannel(2L, "205", "Pluto Sci-Fi", packageName = "tv.pluto.android", nowPlaying = "Star Trek"),
        )
        val model = SearchModel(
            home = home,
            searchable = flowOf(Searchable()),
            source = flowOf(null),
            watchable = flowOf(Watchable(home = "GB")),
            scope = scope,
            liveChannels = flowOf(channels),
        )
        model.query.value = "match"
        scope.advanceUntilIdle()

        val results = model.results.value
        assertEquals(listOf(1L), results.liveChannels.map { it.id })

        var opened: LiveChannel? = null
        val app = ApplicationProvider.getApplicationContext<TellypadApp>()
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalArt provides app.art) {
                    SearchScreen(
                        query = "match",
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
                            override fun open(channel: LiveChannel) { opened = channel }
                            override fun resume(item: WatchItem) {}
                            override fun watch(title: Title, option: WatchOption) {}
                            override fun searchIn(target: SearchTarget, title: Title?) {}
                            override fun close() {}
                        },
                    )
                }
            }
        }
        compose.onNodeWithText("Live TV").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.onNodeWithContentDescription("101 BBC One", substring = true).assertIsFocused()
        compose.captureNow("search-live-tv")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(channels.first(), opened)
    }

    @Test
    fun `Opener openLiveChannel launches ACTION_VIEW for TvContract channel URI`() = runTest {
        val packages = shadowOf(context.packageManager)
        val tvApp = ComponentName("com.google.android.tv", "com.google.android.tv.MainActivity")
        packages.addActivityIfNotPresent(tvApp)
        packages.addIntentFilterForActivity(
            tvApp,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("content")
            },
        )
        shadowOf(context).checkActivities(true)
        val opener = Opener(context, Tellyport(context))

        assertTrue(opener.openLiveChannel(LiveChannel(42L, name = "BBC One")))
        val launched = shadowOf(context).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, launched.action)
        assertEquals(TvContract.buildChannelUri(42L), launched.data)
    }

    @Test
    fun `a UK channel opens live in its app, then its app, then the app's store page`() = runTest {
        val packages = shadowOf(context.packageManager)
        val bbc = UkGuide.guide(null, 0, reading = false).first().channel
        val opener = Opener(context, Tellyport(context))
        shadowOf(context).checkActivities(true)
        val store = ComponentName("com.android.vending", "Store")
        packages.addActivityIfNotPresent(store)
        packages.addIntentFilterForActivity(store, IntentFilter(Intent.ACTION_VIEW).apply { addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("market") })
        assertTrue(opener.openLiveChannel(bbc))
        assertEquals("market", shadowOf(context).nextStartedActivity.data?.scheme)

        val app = ComponentName("bbc.iplayer.android", "Main")
        packages.addActivityIfNotPresent(app)
        packages.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER); addCategory(Intent.CATEGORY_DEFAULT) })
        assertTrue(opener.openLiveChannel(bbc))
        assertEquals(Intent.ACTION_MAIN, shadowOf(context).nextStartedActivity.action)

        packages.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_VIEW).apply { addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("https") })
        assertTrue(opener.openLiveChannel(bbc))
        val launched = shadowOf(context).nextStartedActivity
        assertEquals("bbc.iplayer.android", launched.`package`)
        assertEquals("tv/playback/bbc_one_london", launched.data?.getQueryParameter("deeplink"))
    }

    @Test
    fun `a Channel 4 channel starts its app afresh, and other apps carry on`() = runTest {
        val packages = shadowOf(context.packageManager)
        val channels = UkGuide.guide(null, 0, reading = false).map { it.channel }
        val opener = Opener(context, Tellyport(context))
        shadowOf(context).checkActivities(true)
        for (name in listOf("com.channel4.ondemand", "bbc.iplayer.android")) {
            val app = ComponentName(name, "Main")
            packages.addActivityIfNotPresent(app).exported = true
            packages.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER); addCategory(Intent.CATEGORY_DEFAULT) })
            packages.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_VIEW).apply { addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("https") })
        }
        val afresh = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        for ((name, link) in listOf("Channel 4" to "https://www.channel4.com/now/C4", "Film4" to "https://www.channel4.com/now/F4")) {
            assertTrue(opener.openLiveChannel(channels.first { it.name == name }))
            val launched = shadowOf(context).nextStartedActivity
            assertEquals("com.channel4.ondemand", launched.`package`)
            assertEquals(link, launched.dataString)
            assertEquals(afresh, launched.flags and afresh)
        }
        assertTrue(opener.openLiveChannel(channels.first { it.name == "BBC One" }))
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, shadowOf(context).nextStartedActivity.flags and afresh)
    }

    @Test
    fun `a U channel opens its show in U, or just U if it won't take that`() = runTest {
        val packages = shadowOf(context.packageManager)
        val dave = UkGuide.guide(null, 0, reading = false).first { it.channel.name == "U&Dave" }.channel
        val opener = Opener(context, Tellyport(context))
        shadowOf(context).checkActivities(true)
        val app = ComponentName("uk.co.uktv.dave", "Main")
        packages.addActivityIfNotPresent(app).exported = true
        packages.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER); addCategory(Intent.CATEGORY_DEFAULT) })
        assertTrue(opener.openLiveChannel(dave, "QI XL"))
        assertEquals(Intent.ACTION_MAIN, shadowOf(context).nextStartedActivity.action)

        packages.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_VIEW).apply { addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("https") })
        assertTrue(opener.openLiveChannel(dave, "QI XL"))
        val launched = shadowOf(context).nextStartedActivity
        assertEquals("uk.co.uktv.dave", launched.`package`)
        assertEquals("https://u.co.uk/shows/qi-xl/watch-online", launched.dataString)
        // With nothing listed there's no show to open.
        assertTrue(opener.openLiveChannel(dave))
        assertEquals(Intent.ACTION_MAIN, shadowOf(context).nextStartedActivity.action)
    }

    @Test
    fun `an Australian channel opens live in iview, and the others in just their app`() = runTest {
        val packages = shadowOf(context.packageManager)
        val channels = AustralianGuide.guide(null, 0, reading = false).map { it.channel }
        val opener = Opener(context, Tellyport(context))
        shadowOf(context).checkActivities(true)
        for (name in listOf("au.net.abc.iview", "com.swm.live")) {
            val app = ComponentName(name, "Main")
            packages.addActivityIfNotPresent(app).exported = true
            packages.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER); addCategory(Intent.CATEGORY_DEFAULT) })
            packages.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_VIEW).apply { addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("https") })
        }
        assertTrue(opener.openLiveChannel(channels.first { it.name == "ABC Kids" }))
        val launched = shadowOf(context).nextStartedActivity
        assertEquals("au.net.abc.iview", launched.`package`)
        assertEquals("https://iview.abc.net.au/video/LS1604H001S00", launched.dataString)

        assertTrue(opener.openLiveChannel(channels.first { it.name == "Seven" }, "Coast Road"))
        val opened = shadowOf(context).nextStartedActivity
        assertEquals(Intent.ACTION_MAIN, opened.action)
        assertEquals("com.swm.live", opened.component?.packageName)
    }

    class FakeLiveTvProvider : ContentProvider() {
        var channelsCursor: Cursor? = null
        var programsCursor: Cursor? = null
        val queriedUris = mutableListOf<Uri>()
        val projections = mutableListOf<Array<out String>?>()
        override fun onCreate(): Boolean = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, sa: Array<out String>?, so: String?): Cursor? {
            queriedUris += uri
            projections += p
            return when {
                uri == Channels.CONTENT_URI -> channelsCursor
                uri.toString().startsWith(Programs.CONTENT_URI.toString()) -> programsCursor
                else -> null
            }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
