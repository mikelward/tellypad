package tv.tellypad

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.datastore.core.DataStore
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import tv.tellypad.apps.Opener
import tv.tellypad.apps.Tellyport
import tv.tellypad.core.FollowedYouTubeChannel
import tv.tellypad.core.TvApp
import tv.tellypad.core.WatchItem
import tv.tellypad.core.YouTubeChannelRef
import tv.tellypad.core.YouTubeChannelVideo
import tv.tellypad.core.YouTubeChannels
import tv.tellypad.core.YouTubeFeed
import tv.tellypad.data.HttpYouTubeFeedSource
import tv.tellypad.data.HttpYouTubeSource
import tv.tellypad.data.SavedState
import tv.tellypad.data.YouTubeFeedSource
import java.io.IOException
import java.time.OffsetDateTime

@RunWith(RobolectricTestRunner::class)
class YouTubeChannelAppTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val channelId = "UC0intLFzLaudFG-xAvUEO-A"
    private val nowMillis = OffsetDateTime.parse("2026-12-30T18:00:00Z").toInstant().toEpochMilli()

    private class MemoryStore(initial: SavedState = SavedState()) : DataStore<SavedState> {
        private val state = MutableStateFlow(initial)
        override val data: Flow<SavedState> = state
        override suspend fun updateData(transform: suspend (SavedState) -> SavedState): SavedState =
            transform(state.value).also { state.value = it }
    }

    @Test
    fun `HttpYouTubeFeedSource parses public Atom RSS feed and rejects invalid channel IDs`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val requested = mutableListOf<String>()
        val xml = """
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns="http://www.w3.org/2005/Atom">
              <yt:channelId>$channelId</yt:channelId>
              <title>Blender Studio</title>
              <entry>
                <yt:videoId>aqz-KE-bpKQ</yt:videoId>
                <title>Big Buck Bunny 4K</title>
                <published>2026-12-30T10:00:00+00:00</published>
              </entry>
            </feed>
        """.trimIndent()
        val source = object : HttpYouTubeFeedSource(dispatcher = dispatcher) {
            override fun fetch(address: String): String {
                requested += address
                return xml
            }
        }

        assertNull(source.feed("not-a-valid-channel"))
        assertTrue(requested.isEmpty())

        val parsed = source.feed(channelId)!!
        assertEquals(listOf("https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"), requested)
        assertEquals("Blender Studio", parsed.name)
        assertEquals(listOf("aqz-KE-bpKQ"), parsed.videos.map { it.id })
    }

    @Test
    fun `HttpYouTubeSource resolves channel via 1-unit videos list, channel search, and video search`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val requested = mutableListOf<String>()
        val source = object : HttpYouTubeSource(key = "test-key", dispatcher = dispatcher) {
            override fun fetch(address: String): String {
                requested += address
                return when {
                    "/videos?" in address -> """{"items":[{"id":"aqz-KE-bpKQ","snippet":{"channelId":"$channelId","channelTitle":"Blender Studio"}}]}"""
                    "type=channel" in address -> """{"items":[{"id":{"channelId":"$channelId"},"snippet":{"channelTitle":"Blender Studio"}}]}"""
                    else -> """{"items":[{"id":{"videoId":"aqz-KE-bpKQ"},"snippet":{"title":"Big Buck Bunny 4K","channelId":"$channelId","channelTitle":"Blender Studio"}}]}"""
                }
            }
        }

        assertEquals(YouTubeChannelRef(channelId, "Blender Studio"), source.videoChannel("aqz-KE-bpKQ"))
        assertEquals(YouTubeChannelRef(channelId, "Blender Studio"), source.searchChannel("Blender Studio"))
        assertEquals(YouTubeChannelRef(channelId, "Blender Studio"), source.searchVideoChannel("Big Buck Bunny 4K"))
        assertTrue(requested[0].contains("/videos?") && requested[0].contains("part=snippet") && requested[0].contains("id=aqz-KE-bpKQ"))
        assertTrue(requested[1].contains("type=channel"))
        assertTrue(requested[2].contains("type=video"))
        assertNull(source.videoChannel("bad id!"))
    }

    @Test
    fun `Opener opens YouTube channel directly in YouTube TV app and rejects invalid channel IDs`() = runTest {
        val packages = shadowOf(context.packageManager)
        val yt = ComponentName("com.google.android.youtube.tv", "Main")
        packages.addActivityIfNotPresent(yt).exported = true
        packages.addIntentFilterForActivity(
            yt,
            IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                addCategory(Intent.CATEGORY_DEFAULT)
            },
        )
        packages.addIntentFilterForActivity(
            yt,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
            },
        )
        shadowOf(context).checkActivities(true)
        val opener = Opener(context, Tellyport(context))

        assertFalse(opener.openYouTubeChannel("invalid"))
        assertTrue(opener.openYouTubeChannel(channelId))
        val launched = shadowOf(context).nextStartedActivity
        assertEquals("com.google.android.youtube.tv", launched.`package`)
        assertEquals("https://www.youtube.com/channel/$channelId", launched.dataString)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `HomeModel follows YouTube channel, refreshes via public RSS, surfaces on next visit, hides, and unfollows`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        var currentTime = nowMillis
        val store = MemoryStore(
            SavedState(
                apps = listOf(TvApp("com.google.android.youtube.tv", "YouTube")),
            ),
        )
        val installed = MutableSharedFlow<List<TvApp>>(replay = 1).apply {
            tryEmit(listOf(TvApp("com.google.android.youtube.tv", "YouTube")))
        }
        val model = HomeModel(
            saved = store,
            installedApps = installed,
            scope = backgroundScope,
            mayRememberPlaying = { true },
            now = { currentTime },
        )
        var fetchCalls = 0
        var shouldFail = false
        var returnNull = false
        val feedSource = object : YouTubeFeedSource {
            override suspend fun feed(channelId: String): YouTubeFeed? {
                fetchCalls++
                if (shouldFail) throw IOException("offline")
                if (returnNull) return null
                return YouTubeFeed(
                    channelId = channelId,
                    name = "Blender Studio",
                    videos = listOf(
                        YouTubeChannelVideo("aqz-KE-bpKQ", "Big Buck Bunny 4K", nowMillis - 3_600_000L, "https://i.ytimg.com/vi/aqz-KE-bpKQ/mqdefault.jpg"),
                        YouTubeChannelVideo("YE7VzlLtp-4", "Sintel", nowMillis - 7_200_000L, "https://i.ytimg.com/vi/YE7VzlLtp-4/mqdefault.jpg"),
                    ),
                )
            }
        }

        backgroundScope.launch(dispatcher) { model.home.collect {} }
        model.shown()
        runCurrent()
        assertEquals(emptyList<String>(), model.home.value?.youtubeUpdates?.map { it.video.id })

        // Follow channel triggers immediate RSS fetch in background (does not jump current Home snapshot).
        model.followYouTubeChannel(FollowedYouTubeChannel(channelId, "Blender Studio"), feedSource, dispatcher = dispatcher)
        runCurrent()
        assertEquals(1, fetchCalls)
        assertEquals(2, model.state.first().followedYouTubeChannels.single().latestVideos.size)

        // Next Home visit surfaces both uploads in Up next.
        model.shown()
        runCurrent()
        assertEquals(listOf("aqz-KE-bpKQ", "YE7VzlLtp-4"), model.home.value?.youtubeUpdates?.map { it.video.id })

        // Within 1 hour, refresh is skipped (0 requests).
        currentTime += 30 * 60 * 1000L
        model.refreshYouTubeChannels(feedSource, dispatcher = dispatcher)
        runCurrent()
        assertEquals(1, fetchCalls)

        // After 1 hour, IO error keeps cached uploads intact and throttles retries for 1 hour.
        currentTime += YouTubeChannels.REFRESH_INTERVAL_MILLIS
        shouldFail = true
        model.refreshYouTubeChannels(feedSource, dispatcher = dispatcher)
        runCurrent()
        assertEquals(2, fetchCalls)
        assertEquals(2, model.state.first().followedYouTubeChannels.single().latestVideos.size)
        currentTime += 30 * 60 * 1000L
        model.refreshYouTubeChannels(feedSource, dispatcher = dispatcher)
        runCurrent()
        assertEquals(2, fetchCalls)

        // After another hour, HTTP 404 (null feed) also preserves cached uploads and throttles for 1 hour.
        currentTime += YouTubeChannels.REFRESH_INTERVAL_MILLIS
        shouldFail = false
        returnNull = true
        model.refreshYouTubeChannels(feedSource, dispatcher = dispatcher)
        runCurrent()
        assertEquals(3, fetchCalls)
        assertEquals(2, model.state.first().followedYouTubeChannels.single().latestVideos.size)
        currentTime += 10 * 60 * 1000L
        model.refreshYouTubeChannels(feedSource, dispatcher = dispatcher)
        runCurrent()
        assertEquals(3, fetchCalls)

        // Watching a followed upload partway puts it in Continue watching; finishing it (95%+) drops it
        // from Continue watching AND remembers its ID so it does not resurface in Up next on the next visit.
        val watchingItem = WatchItem(
            packageName = "com.google.android.youtube.tv",
            title = "Big Buck Bunny 4K",
            positionMillis = 5 * 60_000L,
            durationMillis = 15 * 60_000L,
            at = currentTime,
            link = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
            channel = "Blender Studio",
        )
        model.sawPlaying(watchingItem)
        runCurrent()
        assertEquals(1, model.state.first().seen.size)
        model.sawPlaying(watchingItem.copy(positionMillis = 15 * 60_000L, at = currentTime + 1_000L))
        runCurrent()
        assertTrue(model.state.first().seen.isEmpty())
        model.shown()
        runCurrent()
        assertEquals(listOf("YE7VzlLtp-4"), model.home.value?.youtubeUpdates?.map { it.video.id })

        // Hiding a single upload removes it immediately without unfollowing the channel.
        model.hideYouTubeVideo("YE7VzlLtp-4")
        runCurrent()
        assertEquals(emptyList<String>(), model.home.value?.youtubeUpdates?.map { it.video.id })

        // Unfollowing removes remaining channel state immediately.
        model.unfollowYouTubeChannel(channelId)
        runCurrent()
        assertEquals(emptyList<String>(), model.home.value?.youtubeUpdates?.map { it.video.id })
        assertTrue(model.state.first().followedYouTubeChannels.isEmpty())
    }
}
