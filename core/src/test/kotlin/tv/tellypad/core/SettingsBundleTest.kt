package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class SettingsBundleTest {
    @Test
    fun `encode and decode round-trip portable settings and normalize values`() {
        val raw = SettingsBundle(
            searchesTitles = true,
            tmdbKey = " tmdb-abc ",
            omdbKey = " omdb-123 ",
            youtubeKey = " yt-999 ",
            ukListings = " https://example.com/epg.xml ",
            australianListings = " https://example.com/au.xml ",
            moreListings = mapOf("nz" to " https://example.com/nz.xml ", "pbs" to "http://example.com/pbs.xml"),
            notMyServices = setOf("hulu"),
            serviceOrder = listOf(" prime ", "netflix", "prime"),
            myChannels = setOf("prime-max"),
            myPlans = setOf("youtube-premium"),
            dock = (1..8).map { "com.example.app$it" } + listOf("com.example.app1", "  "),
            shownApps = setOf(" com.example.shown ", "com.example.both", " "),
            hiddenApps = setOf("com.example.hidden", "com.example.both", Home.LIVE_TV, ""),
            homeOrder = listOf(HomeSection.DOCK, HomeSection.APPS, HomeSection.CONTINUE_WATCHING),
            hiddenSections = setOf(HomeSection.APPS, HomeSection.CONTINUE_WATCHING),
            appSort = AppSort.NAME,
            activeMediaServer = MediaServerKind.JELLYFIN,
            mediaServers = mapOf(
                MediaServerKind.JELLYFIN to MediaServerConfig(MediaServerKind.JELLYFIN, "192.0.2.10:8096/", " tok "),
            ),
            checksForUpdates = false,
            regionBadgeStyle = RegionBadgeStyle.ICON_AND_NAME,
            gameTitleStyle = GameTitleStyle.HOME_V_AWAY,
            openingRows = false,
            showShorts = false,
            hideScrolledVideos = true,
            hideScrolledMode = HideScrolledMode.RIGHT_AWAY,
            tmdbRecommendations = true,
        )
        val json = SettingsBundle.encode(raw)
        val decoded = SettingsBundle.decode(json)
        assertNotNull(decoded)
        assertEquals("tmdb-abc", decoded!!.tmdbKey)
        assertEquals("omdb-123", decoded.omdbKey)
        assertEquals("yt-999", decoded.youtubeKey)
        assertEquals(listOf("prime", "netflix"), decoded.serviceOrder)
        assertEquals("https://example.com/epg.xml", decoded.ukListings)
        assertEquals("https://example.com/au.xml", decoded.australianListings)
        assertEquals(mapOf("nz" to "https://example.com/nz.xml"), decoded.moreListings)
        assertEquals((1..8).map { "com.example.app$it" }, decoded.dock)
        assertEquals(setOf("com.example.shown", "com.example.both"), decoded.shownApps)
        assertEquals(setOf("com.example.hidden"), decoded.hiddenApps)
        assertEquals(setOf(HomeSection.CONTINUE_WATCHING), decoded.hiddenSections)
        assertEquals(AppSort.NAME, decoded.appSort)
        assertEquals(RegionBadgeStyle.ICON_AND_NAME, decoded.regionBadgeStyle)
        assertEquals(GameTitleStyle.HOME_V_AWAY, decoded.gameTitleStyle)
        assertEquals(false, decoded.openingRows)
        assertEquals(false, decoded.showShorts)
        assertEquals(true, decoded.hideScrolledVideos)
        assertEquals(HideScrolledMode.RIGHT_AWAY, decoded.hideScrolledMode)
        assertEquals(true, decoded.tmdbRecommendations)
        assertTrue(SettingsSync.hasConfiguredValues(SettingsBundle(openingRows = true)))
        assertTrue(SettingsSync.hasConfiguredValues(SettingsBundle(showShorts = false)))
        assertTrue(SettingsSync.hasConfiguredValues(SettingsBundle(hideScrolledVideos = false)))
        assertTrue(SettingsSync.hasConfiguredValues(SettingsBundle(hideScrolledMode = HideScrolledMode.RIGHT_AWAY)))
        assertTrue(SettingsSync.hasConfiguredValues(SettingsBundle(tmdbRecommendations = true)))
        assertEquals("http://192.0.2.10:8096", decoded.mediaServers?.get(MediaServerKind.JELLYFIN)?.url)
        assertEquals("tok", decoded.mediaServers?.get(MediaServerKind.JELLYFIN)?.token)
    }

    @Test
    fun `decode rejects malformed JSON, unrelated objects, empty bundles, and future versions`() {
        assertNull(SettingsBundle.decode(""))
        assertNull(SettingsBundle.decode("not json"))
        assertNull(SettingsBundle.decode("{}"))
        assertNull(SettingsBundle.decode("""{"hello": "world"}"""))
        assertNull(SettingsBundle.decode("""{"version": 1}"""))
        assertNull(SettingsBundle.decode("""{"tmdbKey": "missing-version"}"""))
        assertNull(SettingsBundle.decode("""{"version": 999, "tmdbKey": "k"}"""))
    }

    @Test
    fun `PhoneEntryServer serves JSON download and validates uploaded settings JSON`() {
        val exported = SettingsBundle.encode(SettingsBundle(tmdbKey = "exported-key"))
        val received = CompletableFuture<String>()
        val server = PhoneEntryServer(
            bindAddress = InetAddress.getByName("127.0.0.1"),
            title = "Transfer settings",
            secret = false,
            maxBodyBytes = 64 * 1024,
            downloadFilename = SettingsBundle.DEFAULT_FILENAME,
            exportContent = { exported },
            multiline = true,
            validate = { if (SettingsBundle.decode(it) == null) "Invalid settings" else null },
            onSubmit = { received.complete(it) },
        )
        val baseUrl = server.start()
        try {
            // GET form includes download link and textarea.
            val formConn = URL(baseUrl).openConnection() as HttpURLConnection
            assertEquals(200, formConn.responseCode)
            val formHtml = formConn.inputStream.bufferedReader().readText()
            assertTrue(formHtml.contains("/download"))
            assertTrue(formHtml.contains("<textarea"))

            // GET /download serves JSON attachment.
            val dlConn = URL("$baseUrl/download").openConnection() as HttpURLConnection
            assertEquals(200, dlConn.responseCode)
            assertTrue(dlConn.getHeaderField("Content-Disposition").orEmpty().contains("tellypad-settings.json"))
            val downloaded = dlConn.inputStream.bufferedReader().readText()
            assertEquals("exported-key", SettingsBundle.decode(downloaded)?.tmdbKey)

            // POST invalid JSON returns 400.
            val badConn = (URL(baseUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                outputStream.use { it.write("value=not-json".encodeToByteArray()) }
            }
            assertEquals(400, badConn.responseCode)
            assertFalse(received.isDone)

            // POST valid JSON returns 200 and delivers payload.
            val payload = SettingsBundle.encode(SettingsBundle(omdbKey = "imported-omdb"))
            val formBody = "value=${URLEncoder.encode(payload, "UTF-8")}"
            val okConn = (URL(baseUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                outputStream.use { it.write(formBody.encodeToByteArray()) }
            }
            assertEquals(200, okConn.responseCode)
            // The phone is answered first, since taking the settings can close the page.
            assertEquals("imported-omdb", SettingsBundle.decode(received.get(5, TimeUnit.SECONDS))?.omdbKey)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `round-trips and normalizes activeLocalTuner and localTuners`() {
        val original = SettingsBundle(
            activeLocalTuner = LocalTunerKind.TVHEADEND,
            localTuners = mapOf(
                LocalTunerKind.HDHOMERUN to LocalTunerConfig(LocalTunerKind.HDHOMERUN, " hdhomerun.local/ "),
                LocalTunerKind.TVHEADEND to LocalTunerConfig(LocalTunerKind.TVHEADEND, "http://192.168.1.30:9981/", " user:pass "),
            ),
        )
        val decoded = SettingsBundle.decode(SettingsBundle.encode(original))!!
        assertEquals(LocalTunerKind.TVHEADEND, decoded.activeLocalTuner)
        assertEquals("http://hdhomerun.local", decoded.localTuners?.get(LocalTunerKind.HDHOMERUN)?.url)
        assertEquals("http://192.168.1.30:9981", decoded.localTuners?.get(LocalTunerKind.TVHEADEND)?.url)
        assertEquals("user:pass", decoded.localTuners?.get(LocalTunerKind.TVHEADEND)?.token)
    }

    @Test
    fun `round-trips and normalizes youtubePlaylistId at top level and per profile`() {
        val original = SettingsBundle(
            youtubePlaylistId = " PL1234567890abcdef ",
            profiles = listOf(
                SyncedProfile(id = "alex", name = "Alex", youtubePlaylistId = " PL1234567890abcdef "),
                SyncedProfile(id = "sam", name = "Sam", youtubePlaylistId = "WL"),
            ),
        )
        val decoded = SettingsBundle.decode(SettingsBundle.encode(original))!!
        assertEquals("PL1234567890abcdef", decoded.youtubePlaylistId)
        assertEquals("PL1234567890abcdef", decoded.profiles?.first { it.id == "alex" }?.youtubePlaylistId)
        assertEquals(null, decoded.profiles?.first { it.id == "sam" }?.youtubePlaylistId)
    }

    @Test
    fun `SyncedProfile preserves playlist cache when ID matches and clears it when changed or removed`() {
        val cachedVideo = YouTubeChannelVideo(id = "vid12345678", title = "Clip", publishedAtMillis = 500L)
        val existing = UserProfile(
            id = "alex",
            name = "Alex",
            data = ProfileData(
                youtubePlaylistId = "PL1234567890abcdef",
                youtubePlaylistName = "Weekend",
                cachedPlaylistVideos = listOf(cachedVideo),
                youtubePlaylistCheckedAtMillis = 900L,
            ),
        )

        val same = SyncedProfile(id = "alex", name = "Alex", youtubePlaylistId = "PL1234567890abcdef")
            .toUserProfile(existing)
        assertEquals("PL1234567890abcdef", same.data.youtubePlaylistId)
        assertEquals("Weekend", same.data.youtubePlaylistName)
        assertEquals(listOf(cachedVideo), same.data.cachedPlaylistVideos)
        assertEquals(900L, same.data.youtubePlaylistCheckedAtMillis)

        val changed = SyncedProfile(id = "alex", name = "Alex", youtubePlaylistId = "PLfedcba0987654321")
            .toUserProfile(existing)
        assertEquals("PLfedcba0987654321", changed.data.youtubePlaylistId)
        assertEquals(null, changed.data.youtubePlaylistName)
        assertEquals(emptyList<YouTubeChannelVideo>(), changed.data.cachedPlaylistVideos)
        assertEquals(0L, changed.data.youtubePlaylistCheckedAtMillis)

        val cleared = SyncedProfile(id = "alex", name = "Alex", youtubePlaylistId = null)
            .toUserProfile(existing)
        assertEquals(null, cleared.data.youtubePlaylistId)
        assertEquals(null, cleared.data.youtubePlaylistName)
        assertEquals(emptyList<YouTubeChannelVideo>(), cleared.data.cachedPlaylistVideos)
        assertEquals(0L, cleared.data.youtubePlaylistCheckedAtMillis)
    }
}
