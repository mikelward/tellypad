package tv.tellypad

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.tellypad.core.FollowedYouTubeChannel
import tv.tellypad.core.ProfileData
import tv.tellypad.core.UserProfile
import tv.tellypad.core.YouTubeChannelRef
import tv.tellypad.core.YouTubeFeed
import tv.tellypad.core.YouTubeSubscriptions
import tv.tellypad.data.HttpYouTubeSubscriptionsSource
import tv.tellypad.data.KeyRefusedException
import tv.tellypad.data.SavedState
import tv.tellypad.data.YouTubeAuthClient
import tv.tellypad.data.YouTubeAuthResult
import tv.tellypad.data.YouTubeFeedSource
import tv.tellypad.data.YouTubeQuotaExceededException
import tv.tellypad.data.YouTubeSubscriptionsSource
import java.net.ServerSocket
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouTubeSubscriptionsAppTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val ch1 = "UC0intLFzLaudFG-xAvUEO-A"
    private val ch2 = "UCBcRF18a7Qf58cCRy5xuWwQ"

    @Test
    fun `HttpYouTubeSubscriptionsSource pages subscriptions with Bearer auth and handles auth or quota errors`() = runTest {
        val requests = mutableListOf<Pair<String, String?>>()
        val server = ServerSocket(0)
        val port = server.localPort
        val worker = Thread {
            repeat(4) {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    val firstLine = reader.readLine().orEmpty()
                    val path = firstLine.split(" ").getOrElse(1) { "" }
                    var auth: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", ignoreCase = true)) {
                            auth = line.substringAfter(":").trim()
                        }
                    }
                    requests += path to auth
                    val (status, body) = when {
                        auth == "Bearer bad-token" -> "401 Unauthorized" to """{"error":{"code":401}}"""
                        auth == "Bearer quota-token" -> "403 Forbidden" to """{"error":{"errors":[{"reason":"quotaExceeded"}]}}"""
                        "pageToken=P2" in path -> "200 OK" to """{"items":[{"snippet":{"title":"Science Channel","resourceId":{"channelId":"$ch2"}}}]}"""
                        else -> "200 OK" to """{"nextPageToken":"P2","items":[{"snippet":{"title":"Blender Studio","resourceId":{"channelId":"$ch1"}}}]}"""
                    }
                    val bytes = body.toByteArray(StandardCharsets.UTF_8)
                    val out = socket.getOutputStream()
                    out.write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(bytes)
                    out.flush()
                }
            }
        }.apply { start() }

        try {
            val source = HttpYouTubeSubscriptionsSource(
                baseUrl = "http://127.0.0.1:$port/subscriptions",
            )
            val channels = source.listSubscriptions("good-token")
            assertEquals(
                listOf(YouTubeChannelRef(ch1, "Blender Studio"), YouTubeChannelRef(ch2, "Science Channel")),
                channels,
            )
            assertEquals("Bearer good-token", requests[0].second)
            assertTrue("pageToken=P2" in requests[1].first)

            var refused = false
            try {
                source.listSubscriptions("bad-token")
            } catch (_: KeyRefusedException) {
                refused = true
            }
            assertTrue(refused)

            var quota = false
            try {
                source.listSubscriptions("quota-token")
            } catch (_: YouTubeQuotaExceededException) {
                quota = true
            }
            assertTrue(quota)
        } finally {
            worker.join(2000)
            server.close()
        }
    }

    private class InMemoryStore(initial: SavedState) : androidx.datastore.core.DataStore<SavedState> {
        private val state = kotlinx.coroutines.flow.MutableStateFlow(initial)
        override val data = state
        override suspend fun updateData(transform: suspend (SavedState) -> SavedState): SavedState =
            transform(state.value).also { state.value = it }
    }

    @Test
    fun `HomeModel imports, silently refreshes daily per profile, and disconnects YouTube subscriptions`() = runTest {
        val alex = UserProfile(id = "alex", name = "Alex")
        val sam = UserProfile(id = "sam", name = "Sam")
        val store = InMemoryStore(
            SavedState(
                profiles = listOf(alex, sam),
                activeProfileId = "alex",
            ),
        )
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var nowMillis = 10_000L
        val model = HomeModel(store, flowOf(emptyList()), scope, now = { nowMillis })
        val feedFetches = mutableListOf<String>()
        val feeds = object : YouTubeFeedSource {
            override suspend fun feed(channelId: String): YouTubeFeed {
                feedFetches += channelId
                return YouTubeFeed(channelId, null, emptyList())
            }
        }

        val added = model.importYouTubeSubscriptions(
            accountName = "alex@example.invalid",
            channels = listOf(YouTubeChannelRef(ch1, "Blender Studio")),
            feedSource = feeds,
            expectedProfileId = "alex",
            checkProfile = true,
            dispatcher = dispatcher,
        )
        scope.advanceUntilIdle()
        assertEquals(HomeModel.YouTubeImportResult.Saved(1), added)
        assertEquals("alex@example.invalid", store.data.first().youtubeAccount)
        assertEquals(listOf(ch1), store.data.first().followedYouTubeChannels.map { it.channelId })
        assertEquals(listOf(ch1), feedFetches)

        // Switching to Sam isolates Alex's connected account and channels, and rejects a stale Alex import.
        assertTrue(model.switchProfileNow("sam"))
        scope.advanceUntilIdle()
        assertNull(store.data.first().youtubeAccount)
        assertTrue(store.data.first().followedYouTubeChannels.isEmpty())
        val stale = model.importYouTubeSubscriptions(
            accountName = "alex@example.invalid",
            channels = listOf(YouTubeChannelRef(ch2, "Science Channel")),
            expectedProfileId = "alex",
            checkProfile = true,
            dispatcher = dispatcher,
        )
        assertEquals(HomeModel.YouTubeImportResult.ProfileChanged, stale)
        assertNull(store.data.first().youtubeAccount)
        assertTrue(store.data.first().followedYouTubeChannels.isEmpty())

        // Switch back to Alex: before 24h elapses, silent refresh does nothing.
        assertTrue(model.switchProfileNow("alex"))
        scope.advanceUntilIdle()
        var authCalls = 0
        val authClient = object : YouTubeAuthClient {
            override suspend fun authorize(context: Context, accountName: String?): YouTubeAuthResult {
                authCalls++
                return YouTubeAuthResult.Authorized("tok", accountName)
            }
            override fun fromActivityResult(context: Context, data: Intent?): YouTubeAuthResult = YouTubeAuthResult.Canceled
        }
        val subsSource = object : YouTubeSubscriptionsSource {
            override suspend fun listSubscriptions(accessToken: String): List<YouTubeChannelRef> =
                listOf(YouTubeChannelRef(ch1, "Blender Studio"), YouTubeChannelRef(ch2, "Science Channel"))
        }
        model.refreshYouTubeSubscriptionsIfDue(context, authClient, subsSource, feeds, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        assertEquals(0, authCalls)

        // After 24h, silent refresh imports newly subscribed channel and refreshes its RSS feed.
        nowMillis += YouTubeSubscriptions.REFRESH_INTERVAL_MILLIS
        model.refreshYouTubeSubscriptionsIfDue(context, authClient, subsSource, feeds, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        assertEquals(1, authCalls)
        assertEquals(listOf(ch1, ch2), store.data.first().followedYouTubeChannels.map { it.channelId })
        assertTrue(ch2 in feedFetches)

        // Disconnecting clears the linked account while preserving followed channels.
        model.disconnectYouTubeAccount()
        scope.advanceUntilIdle()
        assertNull(store.data.first().youtubeAccount)
        assertEquals(0L, store.data.first().youtubeSubscriptionsCheckedAtMillis)
        assertEquals(listOf(ch1, ch2), store.data.first().followedYouTubeChannels.map { it.channelId })

        // Persistence failures are surfaced explicitly instead of reporting success.
        val failingStore = object : androidx.datastore.core.DataStore<SavedState> {
            override val data = flowOf(SavedState())
            override suspend fun updateData(transform: suspend (SavedState) -> SavedState): SavedState =
                throw java.io.IOException("disk full")
        }
        val failingModel = HomeModel(failingStore, flowOf(emptyList()), scope, now = { nowMillis })
        val failed = failingModel.importYouTubeSubscriptions(
            accountName = "alex@example.invalid",
            channels = listOf(YouTubeChannelRef(ch1, "Blender Studio")),
            dispatcher = dispatcher,
        )
        assertEquals(HomeModel.YouTubeImportResult.Failed, failed)
    }

    @Test
    fun `PlayServicesYouTubeAuthClient account picker requests Google accounts`() {
        val intent = tv.tellypad.data.PlayServicesYouTubeAuthClient().chooseAccountIntent()
        assertEquals(
            listOf("com.google"),
            intent.getStringArrayExtra("allowableAccountTypes")?.toList(),
        )
    }
}
