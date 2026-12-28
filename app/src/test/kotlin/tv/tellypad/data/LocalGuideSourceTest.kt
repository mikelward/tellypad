package tv.tellypad.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.tellypad.core.LocalLiveTv
import tv.tellypad.core.LocalTunerConfig
import tv.tellypad.core.LocalTunerKind
import tv.tellypad.core.PersonalLibrary
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LocalGuideSourceTest {
    private val now = 1_766_928_000_000L

    @Test
    fun `reads and caches plex live TV channels and programs`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val startSec = now / 1_000L - 300
        val endSec = now / 1_000L + 1_200
        val source = object : LocalGuideSource(context, UnconfinedTestDispatcher(testScheduler), { now }) {
            override fun fetch(kind: LocalTunerKind, request: PersonalLibrary.Request): String = when {
                request.url.endsWith("/livetv/dvrs") ->
                    """{"MediaContainer":{"Dvr":[{"epgIdentifier":"tv.plex.providers.epg.cloud:9"}]}}"""
                request.url.endsWith("/lineups/dvr/channels") ->
                    """{"MediaContainer":{"Channel":[{"channelIdentifier":"ch1","vcn":"4.1","title":"NBC"}]}}"""
                "/grid?" in request.url ->
                    """{"MediaContainer":{"Metadata":[{"title":"News","Media":[{"beginsAt":$startSec,"endsAt":$endSec,"channelIdentifier":"ch1"}]}]}}"""
                else -> throw IOException("Unexpected ${request.url}")
            }
        }
        val config = LocalTunerConfig(LocalTunerKind.PLEX, "http://192.168.1.10:32400", "secret-token")

        val read = source.read(config)
        assertEquals(1, read.channels.size)
        assertEquals("NBC", read.channels[0].name)
        assertEquals("News", read.channels[0].programs.single().title)

        val cached = source.saved(config)
        assertNotNull(cached)
        assertEquals(read, cached)
        assertNull(source.saved(config.copy(url = "http://192.168.1.99:32400")))
    }

    @Test
    fun `added local guide exposes channels, live search items, and failures`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        var shouldFail = false
        val source = object : LocalGuideSource(context, UnconfinedTestDispatcher(testScheduler), { now }) {
            override fun fetch(kind: LocalTunerKind, request: PersonalLibrary.Request): String {
                if (shouldFail) throw IOException("offline")
                return """[{"GuideNumber":"2.1","GuideName":"CBS","URL":"http://192.168.1.50:5004/auto/v2.1"}]"""
            }
        }
        val cfgFlow = MutableStateFlow<LocalTunerConfig?>(LocalTunerConfig(LocalTunerKind.HDHOMERUN, "http://hdhomerun.local"))
        val added = AddedLocalGuide(source, cfgFlow, backgroundScope, { now })

        added.refresh(UnconfinedTestDispatcher(testScheduler))
        val channels = added.channels.value
        assertNotNull(channels)
        assertEquals(1, channels!!.size)
        assertEquals("CBS", channels[0].channel.name)
        assertTrue(channels[0].channel.id <= LocalLiveTv.FIRST_ID)

        val live = added.live(now)
        assertEquals(1, live.size)
        assertEquals("CBS", live[0].name)

        // Switching to an unreachable Tvheadend server emits a failure for TVHEADEND.
        shouldFail = true
        cfgFlow.value = LocalTunerConfig(LocalTunerKind.TVHEADEND, "http://192.168.1.30:9981")
        added.refresh(UnconfinedTestDispatcher(testScheduler))
        assertEquals(LocalTunerKind.TVHEADEND, added.failed.first())
    }

    @Test
    fun `preserves cached programs and emits failure when EPG request fails on refresh`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        var clock = now
        var failPrograms = false
        val source = object : LocalGuideSource(context, UnconfinedTestDispatcher(testScheduler), { clock }) {
            override fun fetch(kind: LocalTunerKind, request: PersonalLibrary.Request): String = when {
                "/LiveTv/Channels" in request.url ->
                    """{"Items":[{"Id":"bbc1","Name":"BBC One","Number":"101","ChannelType":"TV"}]}"""
                "/LiveTv/Programs" in request.url -> {
                    if (failPrograms) throw IOException("EPG endpoint down")
                    """{"Items":[{"ChannelId":"bbc1","Name":"Doctor Who","StartDate":"2025-12-28T13:00:00Z","EndDate":"2025-12-28T14:00:00Z"}]}"""
                }
                else -> throw IOException("Unexpected ${request.url}")
            }
        }
        val config = LocalTunerConfig(LocalTunerKind.JELLYFIN, "http://192.168.1.20:8096", "jf-token")
        val added = AddedLocalGuide(source, MutableStateFlow(config), backgroundScope, { clock })

        // First refresh succeeds and caches the program.
        added.refresh(UnconfinedTestDispatcher(testScheduler))
        assertEquals("Doctor Who", added.channels.value!!.single().programs!!.single().title)

        // Advance past freshness window and fail only the EPG request.
        clock += LocalLiveTv.FRESH + 1_000L
        failPrograms = true
        added.refresh(UnconfinedTestDispatcher(testScheduler))

        // Cached program must still be present, cache must not be overwritten, and failure must be emitted.
        assertEquals("Doctor Who", added.channels.value!!.single().programs!!.single().title)
        assertEquals("Doctor Who", source.saved(config)!!.channels.single().programs.single().title)
        assertEquals(LocalTunerKind.JELLYFIN, added.failed.first())
    }
}
