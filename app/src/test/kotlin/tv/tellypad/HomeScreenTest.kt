package tv.tellypad

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.core.AudioDevice
import tv.tellypad.core.Home
import tv.tellypad.core.HomeApps
import tv.tellypad.core.TvApp
import tv.tellypad.core.WatchItem
import tv.tellypad.data.ArtLoader
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.AppArt
import tv.tellypad.ui.AppArtLoader
import tv.tellypad.ui.HomeActions
import tv.tellypad.ui.HomeScreen
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.TellypadTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val dockNames = listOf("YouTube", "Netflix", "BBC iPlayer", "Prime Video", "Disney+", "Apple TV", "Hulu")
    private val otherNames = listOf("Plex", "Spotify", "HBO Max", "ITVX", "Channel 4", "ABC iview", "Paramount+", "Paramount+ (US)", "9Now", "Twitch", "VLC", "Tellyport")
    private var home by mutableStateOf<HomeApps?>(HomeApps(dockNames.map { TvApp(it, it) }, otherNames.map { TvApp(it, it) }))
    private var watching by mutableStateOf(emptyList<WatchItem>())
    private var homePresses by mutableIntStateOf(0)
    private val did = mutableListOf<String>()

    private val actions = object : HomeActions {
        override fun open(app: TvApp) { did += "open ${app.label}" }
        override fun resume(item: WatchItem) { did += "resume ${item.title}" }
        override fun openChannel(item: WatchItem) { did += "channel:${item.channel}" }
        override fun hide(item: WatchItem) { watching = watching - item }
        override fun followWatching(item: WatchItem) { did += "follow-watch:${item.title}" }
        override fun followYouTubeChannel(item: WatchItem) { did += "follow-yt:${item.channel ?: item.title}" }
        override fun openYouTubeUpload(update: tv.tellypad.core.FollowedYouTubeUpdate) { did += "yt-upload:${update.video.id}" }
        override fun openYouTubeChannel(channel: tv.tellypad.core.FollowedYouTubeChannel) { did += "yt-channel:${channel.name}" }
        override fun unfollowYouTubeChannel(channel: tv.tellypad.core.FollowedYouTubeChannel) { did += "unfollow-yt:${channel.name}" }
        override fun hideYouTubeVideo(videoId: String) { did += "hide-yt:$videoId" }
        override fun openRecommendation(item: tv.tellypad.core.RecommendedTitle) { did += "rec:${item.title}" }
        override fun openRecommendationInRegion(item: tv.tellypad.core.RecommendedTitle, profileId: String?) {
            did += "rec:${item.title}:$profileId"
        }
        override fun followRecommendation(item: tv.tellypad.core.RecommendedTitle) { did += "follow-rec:${item.title}" }
        override fun hideRecommendation(item: tv.tellypad.core.RecommendedTitle) { did += "hide-rec:${item.title}" }
        override fun openSettings() { did += "settings" }
        override fun openSearch() { did += "search" }
        override fun openVoiceSearch() { did += "voice" }
        override fun openTvSettings() { did += "TV settings" }
        override fun openTvSetting(setting: tv.tellypad.core.TvSetting) { did += "setting ${setting.name}" }
        override fun openAudio() { did += "audio" }
        override fun openAppInfo(app: TvApp) { did += "info ${app.label}" }
        override fun openPlayStore(app: TvApp) { did += "play ${app.label}" }
        override fun addToDock(app: TvApp) { did += "add ${app.label}" }
        override fun removeFromDock(app: TvApp) {
            home = home!!.let { HomeApps(it.dock - app, listOf(app) + it.others) }
        }
        override fun moveInDock(app: TvApp, by: Int) {
            val dock = home!!.dock.map { it.packageName }
            home = home!!.copy(dock = Home.moveInDock(dock, dock.toSet(), app.packageName, by).map { TvApp(it, it) })
        }
    }

    /** Made-up banners for all but the last two, which have only an icon or nothing at all. */
    private val art = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
        override suspend fun load(packageName: String): AppArt? {
            if (packageName == "Tellyport") return null
            val banner = packageName != "VLC"
            val color = Color.HSVToColor(floatArrayOf((packageName.hashCode() and 0xffff) % 360f, 0.7f, 0.5f))
            val bitmap = if (banner) createBitmap(320, 180) else createBitmap(96, 96)
            return AppArt(bitmap.apply { eraseColor(color) }.asImageBitmap(), banner)
        }
    }

    private val pictures = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
        override suspend fun load(address: String) =
            createBitmap(320, 180).apply { eraseColor(Color.HSVToColor(floatArrayOf(address.toFloat(), 0.6f, 0.6f))) }.asImageBitmap()

        /** A hue and a shape, such as `220 round`. */
        override suspend fun loadBadge(addresses: List<String>) = addresses.firstOrNull()?.let {
            val (hue, shape) = it.split(" ")
            val height = if (shape == "round") 200 else 100
            createBitmap(200, height).apply {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.8f, 0.9f)) }
                if (shape == "round") Canvas(this).drawCircle(100f, 100f, 100f, paint) else Canvas(this).drawPaint(paint)
            }.asImageBitmap()
        }
    }

    private val partWatched = listOf(
        WatchItem("Apple TV", "An Office of Spies", 27, 45, 9, art = "220").minutes(),
        WatchItem("Hulu", "The Kitchen", 21, 30, 8, art = "20").minutes(),
        WatchItem("BBC iPlayer", "The Long Way Round the Whole Planet", 21, 94, 7, art = "180").minutes(),
        WatchItem("VLC", "Home Movie", 5, 11, 6).minutes(),
        WatchItem("ABC iview", "Cartoon Dogs", at = 5, isNew = true, art = "120"),
        WatchItem("Plex", "One More", 5, 60, 4, art = "60").minutes(),
    )

    private fun WatchItem.minutes() = copy(positionMillis = positionMillis * 60_000, durationMillis = durationMillis * 60_000)

    private fun show(
        audio: AudioDevice? = null,
        tvSettings: List<tv.tellypad.core.QuickTvSetting> = emptyList(),
        openingRows: Boolean = false,
    ) {
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(home?.let { HomeState(watching, it) }, audio, "20:14", actions, homePresses, tvSettings = tvSettings, openingRows = openingRows)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertSelected(app: String) = compose.onNodeWithContentDescription(app).assertIsFocused()

    @Test
    fun screenshot() {
        watching = partWatched
        show(AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5"))
        compose.captureNow("home")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `fits a TV's worth on a phone, fills screen width, and opens what's tapped`() {
        val phoneDensity = androidx.compose.ui.unit.Density(2.625f)
        val scale = tv.tellypad.ui.phoneFitScale((915 * 2.625f).toInt(), (412 * 2.625f).toInt(), phoneDensity)
        org.junit.Assert.assertTrue("Phone scale should exceed old TV-height scale (0.763), got $scale", scale > 1.0f)

        watching = partWatched
        show()
        compose.captureNow("phone-home")
        compose.onNodeWithContentDescription("Paramount+").performScrollTo()
        // Verify the first row of Apps fills across the screen width on a phone.
        val rootBounds = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val firstGridTile = compose.onNodeWithContentDescription("Plex").fetchSemanticsNode().boundsInRoot
        val lastFirstRowTile = compose.onNodeWithContentDescription("Paramount+").fetchSemanticsNode().boundsInRoot
        val trailingGap = rootBounds.right - lastFirstRowTile.right
        org.junit.Assert.assertTrue(
            "App grid should fill phone width (left=${firstGridTile.left}, trailingGap=$trailingGap, rootRight=${rootBounds.right})",
            trailingGap <= firstGridTile.left * 1.5f,
        )
        compose.onNodeWithContentDescription("Netflix").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("open Netflix"), did)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `settings side panel starts near the top on a phone`() {
        watching = partWatched
        show()
        compose.onNodeWithContentDescription("Settings").performClick()
        val focusedItem = compose.onNode(
            androidx.compose.ui.test.hasText("Tellypad settings") and androidx.compose.ui.test.isFocused(),
        )
        focusedItem.assertIsDisplayed()
        compose.captureNow("phone-settings-menu")
        val rootBounds = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val firstItem = focusedItem.fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(
            "Settings side panel should start near the top (firstItemTop=${firstItem.top}, rootHeight=${rootBounds.height})",
            firstItem.top < rootBounds.height * 0.35f,
        )
    }

    @Test
    fun `Live TV is in the dock, and its menu has nothing about apps`() {
        val live = TvApp(Home.LIVE_TV, "Live TV")
        home = home!!.let { it.copy(dock = listOf(live) + it.dock.dropLast(1), others = listOf(it.dock.last()) + it.others) }
        watching = partWatched
        show()
        compose.captureNow("home-live-tv")
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        assertSelected("Live TV")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("open Live TV"), did)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Move right").assertIsFocused()
        compose.onNodeWithText("Remove from dock").assertIsDisplayed()
        compose.onNodeWithText("App info").assertDoesNotExist()
        compose.onNodeWithText("Play Store").assertDoesNotExist()
    }

    @Test
    fun `menu screenshot`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.captureNow("home-app-menu")
    }

    @Test
    fun `the first app in the dock is selected to begin with, and OK opens it`() {
        show()
        assertSelected("YouTube")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("open YouTube"), did)
    }

    @Test
    fun `the arrows reach the apps, the settings and the top bar`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Plex")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("9Now")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 4)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("settings", "TV settings", "audio"), did)
    }

    @Test
    fun `selecting something off the screen scrolls it into view`() {
        home = home!!.copy(others = (1..60).map { TvApp("app$it", "App $it") })
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 7)
        compose.onNodeWithContentDescription("App 49").assertIsFocused()
        compose.onNodeWithContentDescription("App 49").assertIsDisplayed()
    }

    @Test
    fun `Home and Back go to the top`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        homePresses++
        compose.waitForIdle()
        assertSelected("YouTube")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_BACK)
        assertSelected("YouTube")
    }

    @Test
    fun `holding OK opens the menu without opening the app or picking from the menu`() {
        show()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(emptyList<String>(), did)
        compose.onNodeWithText("Move right").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithText("Move right").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        assertSelected("YouTube")
    }

    @Test
    fun `moving an app along the dock keeps it selected`() {
        show()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Netflix", home!!.dock.first().label)
        assertSelected("YouTube")
    }

    @Test
    fun `removing an app from the dock keeps it selected among the apps`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Netflix", home!!.others.first().label)
        assertSelected("Netflix")
    }

    @Test
    fun `apps out of the dock can be added to it, or looked up`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("add Plex", "info Plex"), did)
    }

    @Test
    fun `something is selected even with no apps`() {
        home = HomeApps(emptyList(), emptyList())
        show()
        assertSelected("Tellypad settings")
    }

    @Test
    fun `Continue watching comes first, and OK goes back to it`() {
        watching = partWatched
        show()
        assertSelected("An Office of Spies, Apple TV · 18 min left")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("resume An Office of Spies"), did)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 4)
        assertSelected("Cartoon Dogs, ABC iview · New")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithContentDescription("One More, Plex · 55 min left").assertIsDisplayed()
    }

    @Test
    fun `a settings tile stays selected when Home is drawn again`() {
        home = HomeApps(emptyList(), listOf(TvApp("Plex", "Plex")))
        show()
        assertSelected("Plex")
        listOf("Tellypad settings", "TV settings").forEach { tile ->
            compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
            assertSelected(tile)
            // As when switching profile, which leaves Home empty for a moment.
            val shown = home
            home = null
            compose.waitForIdle()
            home = shown
            compose.waitForIdle()
            assertSelected(tile)
        }
    }

    @Test
    fun `removing from Continue watching selects what took its place`() {
        watching = partWatched
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Remove").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertSelected("The Long Way Round the Whole Planet, BBC iPlayer · 1 hr 13 min left")
    }

    @Test
    fun `search is up from the first row`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("search"), did)
    }

    @Test
    fun `the selected app stays selected when the order changes`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        home = home!!.copy(others = home!!.others.reversed())
        compose.waitForIdle()
        assertSelected("Plex")
    }

    @Test
    fun `an app being removed leaves something selected`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        home = home!!.copy(others = home!!.others.drop(1))
        compose.waitForIdle()
        assertSelected("Spotify")
    }

    @Test
    fun `a dot on Settings says there's an update, and its menu opens it`() {
        watching = partWatched
        var updateAvailable by mutableStateOf(false)
        var tvSettings by mutableStateOf(
            listOf(
                tv.tellypad.core.QuickTvSetting.NETWORK,
                tv.tellypad.core.QuickTvSetting.DISPLAY,
                tv.tellypad.core.QuickTvSetting.SOUND,
                tv.tellypad.core.QuickTvSetting.APPS,
            ),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(watching, it) },
                        AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5"),
                        "20:14",
                        object : HomeActions by actions {
                            override fun openUpdate() { did += "update" }
                        },
                        updateAvailable = updateAvailable,
                        tvSettings = tvSettings,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 3)
        compose.onNodeWithContentDescription("Settings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        // Found while the menu is open: its choices stay where they are.
        updateAvailable = true
        tvSettings = emptyList()
        compose.waitForIdle()
        compose.onNodeWithText("Update available").assertDoesNotExist()
        compose.onNodeWithText("Network").assertIsDisplayed()
        tvSettings = listOf(
            tv.tellypad.core.QuickTvSetting.NETWORK,
            tv.tellypad.core.QuickTvSetting.DISPLAY,
            tv.tellypad.core.QuickTvSetting.SOUND,
            tv.tellypad.core.QuickTvSetting.APPS,
        )
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithContentDescription("Settings, update available").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.captureNow("home-update")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.captureNow("home-update-menu")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Update available").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("update"), did)
    }

    @Test
    fun `shows app regions and active region pill that opens Tellyport`() {
        watching = listOf(partWatched[1])
        val regions = mapOf(
            "Hulu" to listOf(tv.tellypad.apps.Tellyport.Region("US", "New York", "ny")),
            "Netflix" to listOf(
                tv.tellypad.apps.Tellyport.Region("GB", "London", "ldn"),
                tv.tellypad.apps.Tellyport.Region("US", "New York", "ny"),
            ),
        )
        val active = tv.tellypad.apps.Tellyport.Region("GB", "London")
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(watching, it) },
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun openTellyport() { did += "tellyport" }
                            override fun openInRegion(app: TvApp, profileId: String?) { did += "region:${app.packageName}:$profileId" }
                        },
                        regions = regions,
                        activeRegion = active,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("🇺🇸").fetchSemanticsNodes().let { assertEquals(2, it.size) }
        compose.onNodeWithText("🇬🇧 🇺🇸").assertIsDisplayed()
        compose.onNodeWithText("Hulu · New York · 9 min left").assertDoesNotExist()
        compose.onNodeWithContentDescription("The Kitchen, Hulu · New York · 9 min left").assertIsDisplayed()
        compose.onNodeWithText("🇬🇧").assertIsDisplayed()
        compose.onNodeWithContentDescription("London").assertIsDisplayed()

        // Navigate to Netflix in the dock and Hold OK to pick a specific region.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Open in 🇬🇧 London").assertIsDisplayed()
        compose.onNodeWithText("Open in 🇺🇸 New York").assertIsDisplayed()
        compose.captureNow("home-multi-region")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("region:Netflix:ny"), did)
    }

    @Test
    fun `respects RegionBadgeStyle preference and custom profile icons`() {
        var style by mutableStateOf(tv.tellypad.core.RegionBadgeStyle.ICON)
        val regions = mapOf(
            "Hulu" to listOf(tv.tellypad.apps.Tellyport.Region("US", "New York", "ny", icon = "🗽")),
        )
        val active = tv.tellypad.apps.Tellyport.Region("GB", "Home UK", "home", icon = "🏠")
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(emptyList(), it) },
                        audio = null,
                        time = "20:14",
                        actions = actions,
                        regions = regions,
                        activeRegion = active,
                        regionBadgeStyle = style,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("🗽").assertIsDisplayed()
        compose.onNodeWithText("🏠").assertIsDisplayed()
        compose.onNodeWithContentDescription("Hulu, New York").assertIsDisplayed()

        style = tv.tellypad.core.RegionBadgeStyle.ICON_AND_NAME
        compose.waitForIdle()
        compose.onNodeWithText("🗽 New York").assertIsDisplayed()
        compose.onNodeWithText("🏠 Home UK").assertIsDisplayed()

        style = tv.tellypad.core.RegionBadgeStyle.NAME
        compose.waitForIdle()
        compose.onNodeWithText("New York").assertIsDisplayed()
        compose.onNodeWithText("Home UK").assertIsDisplayed()
    }

    @Test
    fun `expanded multi-region menu scrolls to App info with the remote`() {
        val manyRegions = (1..8).map { tv.tellypad.apps.Tellyport.Region("US", "City $it", "p$it") }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(emptyList(), it) },
                        audio = null,
                        time = "20:14",
                        actions = actions,
                        regions = mapOf("Netflix" to manyRegions),
                    )
                }
            }
        }
        compose.waitForIdle()
        // Focus Netflix in the dock (second tile) and Hold OK.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Open in 🇺🇸 City 1").assertIsFocused()
        // 8 region items + Move left + Move right + Remove from dock + Hide from Home -> 12 presses reach App info.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 12)
        compose.onNodeWithText("App info").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("info Netflix"), did)
    }

    @Test
    fun `holding OK on a multi-region Continue watching item lets you pick a region to resume in`() {
        watching = listOf(WatchItem("Netflix", "Global Show", 300_000, 1_800_000))
        val regions = mapOf(
            "Netflix" to listOf(
                tv.tellypad.apps.Tellyport.Region("GB", "London", "ldn"),
                tv.tellypad.apps.Tellyport.Region("US", "New York", "ny"),
            ),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(watching, it) },
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun resumeInRegion(item: WatchItem, profileId: String?) {
                                did += "resume:${item.title}:$profileId"
                            }
                        },
                        regions = regions,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Open in 🇬🇧 London").assertIsFocused()
        compose.onNodeWithText("Open in 🇺🇸 New York").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Open in 🇺🇸 New York").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("resume:Global Show:ny"), did)
    }

    @Test
    fun `hiding the dock keeps its apps in the Apps grid`() {
        val layout = tv.tellypad.core.HomeLayout(
            order = listOf(tv.tellypad.core.HomeSection.APPS, tv.tellypad.core.HomeSection.DOCK, tv.tellypad.core.HomeSection.CONTINUE_WATCHING),
            hidden = setOf(tv.tellypad.core.HomeSection.DOCK, tv.tellypad.core.HomeSection.CONTINUE_WATCHING),
        )
        watching = partWatched
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(home?.let { HomeState(watching, it, layout = layout) }, null, "20:14", actions)
                }
            }
        }
        compose.waitForIdle()
        assertSelected("YouTube")
        compose.onNodeWithContentDescription("Plex").assertIsDisplayed()
    }

    @Test
    fun `shows headphone battery level when reported`() {
        watching = partWatched
        show(AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", batteryPercent = 80))
        compose.onNodeWithText("WH-1000XM5 · 80%").assertIsDisplayed()
        compose.captureNow("home-headphone-battery")
    }

    @Test
    fun `top-right settings gear opens a menu for Tellypad settings and TV settings`() {
        show(
            tvSettings = listOf(
                tv.tellypad.core.QuickTvSetting.NETWORK,
                tv.tellypad.core.QuickTvSetting.DISPLAY,
                tv.tellypad.core.QuickTvSetting.SOUND,
                tv.tellypad.core.QuickTvSetting.APPS,
            ),
        )
        // Up to Search, Right to Headphones, Right to Settings gear.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 3)
        assertSelected("Settings")
        // OK opens Settings menu with Tellypad settings focused; Back returns to the gear.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNode(androidx.compose.ui.test.hasText("Tellypad settings") and androidx.compose.ui.test.isFocused()).assertExists()
        compose.captureNow("home-settings-menu")
        compose.press(KeyEvent.KEYCODE_BACK)
        assertSelected("Settings")
        // Picking Tellypad settings, direct TV shortcuts, and All TV settings opens each page.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Network").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        compose.onNode(androidx.compose.ui.test.hasText("Apps") and androidx.compose.ui.test.isFocused()).assertExists()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 5)
        compose.onNodeWithText("All TV settings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("settings", "setting NETWORK", "setting APPS", "TV settings"), did)
    }

    @Test
    fun `settings menu shows Display and sound when combined and omits unavailable TV shortcuts`() {
        show(tvSettings = listOf(tv.tellypad.core.QuickTvSetting.DISPLAY_AND_SOUND))
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Network").assertDoesNotExist()
        compose.onNodeWithText("Display and sound").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Display and sound").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("setting DISPLAY"), did)
    }

    @Test
    fun `long audio device name and active region still leave room for settings gear and clock`() {
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(watching, it) },
                        AudioDevice(AudioDevice.Kind.BLUETOOTH, "Living Room Soundbar With Very Long Bluetooth Name", batteryPercent = 85),
                        "20:14",
                        actions,
                        activeRegion = tv.tellypad.apps.Tellyport.Region("US", "United States - New York", "ny"),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Settings").assertIsDisplayed().assertWidthIsAtLeast(44.dp)
        compose.onNodeWithText("20:14").assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        compose.captureNow("home-headphone-battery-tight")
    }

    @Test
    fun `top bar drops active profile prefix only when tight and keeps focus navigation working`() {
        val alex = tv.tellypad.core.UserProfile(id = "alex", name = "Alex", colorIndex = 0)
        val sam = tv.tellypad.core.UserProfile(id = "sam", name = "Sam", colorIndex = 1)
        var badgeStyle by androidx.compose.runtime.mutableStateOf(tv.tellypad.core.RegionBadgeStyle.ICON)
        var audioState by androidx.compose.runtime.mutableStateOf(
            AudioDevice(AudioDevice.Kind.BLUETOOTH, "Alex's AirPods", batteryPercent = 92),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(watching, it) },
                        audioState,
                        "20:14",
                        actions,
                        activeRegion = tv.tellypad.apps.Tellyport.Region("US", "United States - New York", "ny"),
                        regionBadgeStyle = badgeStyle,
                        userProfiles = listOf(alex, sam),
                        activeUserProfile = alex,
                    )
                }
            }
        }
        compose.waitForIdle()
        // Compact flag region badge leaves room for the full name and battery.
        compose.onNodeWithText("Alex's AirPods · 92%").assertIsDisplayed()

        // Switching to a wide named region badge makes the middle row tight, dropping "Alex's ".
        badgeStyle = tv.tellypad.core.RegionBadgeStyle.NAME
        compose.waitForIdle()
        compose.onNodeWithText("AirPods · 92%").assertIsDisplayed()
        compose.onNodeWithText("Alex's AirPods · 92%").assertDoesNotExist()

        // D-Pad navigation still reaches and activates the shortened audio chip.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.onNodeWithText("AirPods · 92%").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("audio"), did)

        // Another profile's prefix is never stripped even when space is tight.
        audioState = AudioDevice(AudioDevice.Kind.BLUETOOTH, "Sam's AirPods", batteryPercent = 92)
        compose.waitForIdle()
        compose.onNodeWithText("Sam's AirPods · 92%").assertIsDisplayed()
    }

    @Test
    fun `pressing down from the top search bar goes to the first tile in each row`() {
        watching = partWatched
        show()
        assertSelected("An Office of Spies, Apple TV · 18 min left")
        // Up to the top search bar, then Down through Continue watching -> Dock -> Apps.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("An Office of Spies, Apple TV · 18 min left")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("YouTube")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Plex")
    }

    @Test
    fun `Pick for me is first in each row, and picks what's in it`() {
        val picked = mutableListOf<tv.tellypad.core.PickKind>()
        val picking = object : HomeActions by actions {
            override fun pickForMe(kind: tv.tellypad.core.PickKind) { picked += kind }
        }
        var layout by mutableStateOf(tv.tellypad.core.HomeLayout())
        val clip = tv.tellypad.core.WatchLater.from(tv.tellypad.core.YouTubeVideo("abcdefghijk", "Clip", "Channel", null))
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(HomeState(partWatched, home!!, searchesTitles = true, layout = layout, later = listOf(clip)), null, "20:14", picking)
                }
            }
        }
        listOf("Videos", "Shows", "Movies").forEach { row ->
            compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
            assertSelected("Pick for me, $row")
            compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        }
        assertEquals(tv.tellypad.core.PickKind.entries.toList(), picked)
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        compose.captureNow("home-kinds")

        // Hiding a row hides its dice too, and the others stay.
        layout = layout.setVisible(tv.tellypad.core.HomeSection.SHOWS, false)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Pick for me, Shows").assertDoesNotExist()
        compose.onNodeWithContentDescription("Pick for me, Movies").assertExists()
    }

    @Test
    fun `Pick for me isn't there with nothing to pick from but Continue watching`() {
        watching = partWatched
        show()
        compose.onNodeWithContentDescription("Pick for me", substring = true).assertDoesNotExist()
    }

    @Test
    fun `pressing down from the top search bar while Home is loading does not crash`() {
        home = null
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Search apps and settings").assertIsDisplayed()
    }

    @Test
    fun `setup banner offers Set up and Dismiss, and rebind banner offers Fix`() {
        var prompt by mutableStateOf<tv.tellypad.core.SetupPrompt?>(tv.tellypad.core.SetupPrompt.FINISH_SETUP)
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(watching, it) },
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun openSetup() { did += "setup" }
                            override fun openAccessibility() { did += "accessibility" }
                            override fun dismissSetup() {
                                did += "dismiss"
                                prompt = null
                            }
                        },
                        setupPrompt = prompt,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Finish setting up Tellypad").assertIsDisplayed()
        compose.captureNow("home-setup-banner")
        // Up from dock reaches the setup banner; OK opens Setup; Right + OK dismisses it.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithText("Set up").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Dismiss").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("setup", "dismiss"), did)
        assertSelected("YouTube")

        // When accessibility is unbound, REBIND_BUTTONS shows Fix with no Dismiss.
        prompt = tv.tellypad.core.SetupPrompt.REBIND_BUTTONS
        compose.waitForIdle()
        compose.onNodeWithText("The remote's buttons aren't opening Tellypad. In Accessibility, turn it off, then on.").assertIsDisplayed()
        compose.onNodeWithText("Dismiss").assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithText("Fix").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("setup", "dismiss", "accessibility"), did)
    }

    @Test
    fun `moving focus around Home does not recompose tiles`() {
        var cachedReads = 0
        val countingArt = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override fun cached(packageName: String): AppArt? {
                cachedReads++
                return art.cached(packageName)
            }
            override suspend fun load(packageName: String): AppArt? = art.load(packageName)
        }
        watching = partWatched
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides countingArt, LocalArt provides pictures) {
                    HomeScreen(home?.let { HomeState(watching, it) }, null, "20:14", actions, openingRows = false)
                }
            }
        }
        compose.waitForIdle()
        val afterInitial = cachedReads
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT, 2)
        assertEquals("D-pad navigation should not recompose tiles", afterInitial, cachedReads)
    }

    @Test
    fun `Up from the first tile focuses Voice search, OK launches it, and Right reaches Search`() {
        watching = partWatched
        val first = partWatched.first().title
        show()
        compose.onNodeWithContentDescription(first, substring = true).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithContentDescription("Voice search").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("voice"), did)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithContentDescription(first, substring = true).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Search", substring = true).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("voice", "search"), did)
    }

    @Test
    fun `Hold OK on an app offers picking a different Tellyport profile`() {
        val chosen = mutableListOf<Pair<String, String?>>()
        val customActions = object : HomeActions by actions {
            override fun setRegion(app: TvApp, profileId: String?) {
                chosen += app.packageName to profileId
            }
        }
        val profiles = listOf(
            tv.tellypad.apps.Tellyport.Region("GB", "London", "ldn"),
            tv.tellypad.apps.Tellyport.Region("US", "New York", "ny"),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(watching, it) },
                        null,
                        "20:14",
                        customActions,
                        regions = mapOf("YouTube" to listOf(profiles[0])),
                        profiles = profiles,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        // Dock actions come first (Move right, Remove from dock), then Tellyport profile.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Tellyport profile (🇬🇧 London)").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("🇬🇧 London ✓").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("🇺🇸 New York").assertIsFocused()
        compose.captureNow("home-region-picker")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("YouTube" to "ny"), chosen)
    }

    /** Home with YouTube first in the dock, then Tellyport itself; returns the apps whose Tellyport settings opened. */
    private fun showWithTellyport(
        regions: List<tv.tellypad.apps.Tellyport.Region> = emptyList(),
        profiles: List<tv.tellypad.apps.Tellyport.Region> = emptyList(),
        installed: Boolean = true,
    ): List<String> {
        val opened = mutableListOf<String>()
        val apps = HomeApps(dock = listOf(TvApp("YouTube", "YouTube"), TvApp("tv.tellyport", "Tellyport")), others = emptyList())
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), apps),
                        null,
                        "20:14",
                        object : HomeActions by actions {
                            override fun openTellyportSettings(app: TvApp) { opened += app.packageName }
                        },
                        regions = mapOf("YouTube" to regions).filterValues { it.isNotEmpty() },
                        profiles = profiles,
                        tellyportInstalled = installed,
                    )
                }
            }
        }
        compose.waitForIdle()
        return opened
    }

    private val london = tv.tellypad.apps.Tellyport.Region("GB", "London", "ldn")
    private val newYork = tv.tellypad.apps.Tellyport.Region("US", "New York", "ny")

    @Test
    fun `Hold OK offers Tellyport settings when Tellyport hasn't said what profiles it has`() {
        val opened = showWithTellyport()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        // After Move right and Remove from dock.
        repeat(2) { compose.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        compose.onNodeWithText("Tellyport settings").assertIsFocused()
        compose.captureNow("home-tellyport-settings")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("YouTube"), opened)

        // Not for Tellyport itself.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Move left").assertIsFocused()
        compose.onNodeWithText("Tellyport settings").assertDoesNotExist()
    }

    @Test
    fun `Hold OK offers Tellyport settings for an app with several profiles`() {
        val opened = showWithTellyport(regions = listOf(london, newYork), profiles = listOf(london, newYork))
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        // After Open in for each profile, Move right and Remove from dock.
        repeat(4) { compose.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        compose.onNodeWithText("Tellyport settings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("YouTube"), opened)
    }

    @Test
    fun `the list of Tellyport profiles ends with Tellyport settings`() {
        val opened = showWithTellyport(regions = listOf(london), profiles = listOf(london, newYork))
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        repeat(2) { compose.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        compose.onNodeWithText("Tellyport settings").assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        // After London, New York and None.
        repeat(3) { compose.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        compose.onNodeWithText("Tellyport settings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("YouTube"), opened)
    }

    @Test
    fun `Hold OK doesn't mention Tellyport without it`() {
        showWithTellyport(installed = false)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("App info").assertIsDisplayed()
        compose.onNodeWithText("Tellyport", substring = true).assertDoesNotExist()
    }

    @Test
    fun `Hold OK hides Tellyport profile for multi-region apps and for Tellyport itself`() {
        val profiles = listOf(
            tv.tellypad.apps.Tellyport.Region("GB", "London", "ldn"),
            tv.tellypad.apps.Tellyport.Region("US", "New York", "ny"),
        )
        val apps = HomeApps(
            dock = listOf(TvApp("YouTube", "YouTube"), TvApp("tv.tellyport", "Tellyport")),
            others = emptyList(),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), apps),
                        null,
                        "20:14",
                        actions,
                        regions = mapOf("YouTube" to profiles),
                        profiles = profiles,
                    )
                }
            }
        }
        compose.waitForIdle()
        // Multi-region YouTube: shows Open in 🇬🇧 London / Open in 🇺🇸 New York, never single-profile picker.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Open in 🇬🇧 London").assertIsFocused()
        compose.onNodeWithText("Tellyport profile", substring = true).assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_BACK)

        // Tellyport itself: never shows Tellyport profile picker.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Move left").assertIsFocused()
        compose.onNodeWithText("Tellyport profile", substring = true).assertDoesNotExist()
    }

    @Test
    fun `headphone button is icon-only when disconnected and keeps focus across connection changes`() {
        var audioState by androidx.compose.runtime.mutableStateOf<AudioDevice?>(null)
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(home?.let { HomeState(watching, it) }, audioState, "20:14", actions)
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Headphones").assertDoesNotExist()
        compose.onNodeWithContentDescription("Headphones").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.onNodeWithContentDescription("Headphones").assertIsFocused()

        // Connecting headphones expands the label without losing focus.
        audioState = AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", batteryPercent = 80)
        compose.waitForIdle()
        compose.onNodeWithText("WH-1000XM5 · 80%").assertIsFocused()

        // Disconnecting collapses back to icon-only without losing focus.
        audioState = null
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Headphones").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("audio"), did)
    }

    @Test
    fun `Hold OK on an app offers Play Store and opens it with OK`() {
        show()
        // First dock app (YouTube): Move right, Remove from dock, Hide from Home, App info, Play Store.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        compose.onNodeWithText("Play Store").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("play YouTube"), did)
    }

    @Test
    fun `Hold OK on a streaming service offers Browse catalog and opens it with OK`() {
        val hbo = TvApp("com.wbd.stream", "HBO Max")
        var browsed: TvApp? = null
        val customActions = object : tv.tellypad.ui.HomeActions {
            override fun open(app: TvApp) {}
            override fun resume(item: WatchItem) {}
            override fun hide(item: WatchItem) {}
            override fun openSettings() {}
            override fun openSearch() {}
            override fun openVoiceSearch() {}
            override fun openTvSettings() {}
            override fun openAudio() {}
            override fun openAppInfo(app: TvApp) {}
            override fun openPlayStore(app: TvApp) {}
            override fun openCatalog(app: TvApp) { browsed = app }
            override fun addToDock(app: TvApp) {}
            override fun removeFromDock(app: TvApp) {}
            override fun moveInDock(app: TvApp, by: Int) {}
        }
        val state = HomeState(emptyList(), HomeApps(dock = listOf(hbo), others = emptyList()))
        compose.setContent {
            tv.tellypad.ui.TellypadTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    tv.tellypad.ui.LocalAppArt provides art,
                    tv.tellypad.data.LocalArt provides pictures,
                ) {
                    HomeScreen(state, null, "12:00", customActions)
                }
            }
        }
        // Single dock app: Remove from dock, Browse catalog, App info, Play Store.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Browse catalog").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(hbo, browsed)
    }

    @Test
    fun `Hold OK offers Browse catalog for an app with on-TV shared programs`() {
        val plex = TvApp("com.plexapp.android", "Plex")
        var browsed: TvApp? = null
        val customActions = object : tv.tellypad.ui.HomeActions {
            override fun open(app: TvApp) {}
            override fun resume(item: WatchItem) {}
            override fun hide(item: WatchItem) {}
            override fun openSettings() {}
            override fun openSearch() {}
            override fun openVoiceSearch() {}
            override fun openTvSettings() {}
            override fun openAudio() {}
            override fun openAppInfo(app: TvApp) {}
            override fun openPlayStore(app: TvApp) {}
            override fun openCatalog(app: TvApp) { browsed = app }
            override fun addToDock(app: TvApp) {}
            override fun removeFromDock(app: TvApp) {}
            override fun moveInDock(app: TvApp, by: Int) {}
        }
        val state = HomeState(emptyList(), HomeApps(dock = listOf(plex), others = emptyList()))
        compose.setContent {
            tv.tellypad.ui.TellypadTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    tv.tellypad.ui.LocalAppArt provides art,
                    tv.tellypad.data.LocalArt provides pictures,
                ) {
                    HomeScreen(state, null, "12:00", customActions, sharedCatalogPackages = setOf("com.plexapp.android"))
                }
            }
        }
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Browse catalog").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(plex, browsed)
    }

    @Test
    fun `a game's team badges show while its competition's logo is still loading`() {
        val slow = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun loadBadge(addresses: List<String>) =
                if (addresses == listOf("logo")) awaitCancellation() else pictures.loadBadge(addresses)
        }
        val sport = tv.tellypad.core.FollowedSport("soccer/eng.1", "Premier League")
        val event = tv.tellypad.core.SportEvent(
            id = "701",
            leagueId = sport.leagueId,
            leagueName = sport.leagueName,
            name = "Arsenal at Chelsea",
            startMillis = 0,
            state = tv.tellypad.core.SportEvent.State.LIVE,
            homeLogos = listOf("240 flag"),
            awayLogos = listOf("120 flag"),
            leagueLogos = listOf("logo"),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides slow) {
                    tv.tellypad.ui.GameCard(tv.tellypad.core.FollowedGame(event, sport)) {}
                }
            }
        }
        val card = compose.onNodeWithContentDescription("Chelsea v Arsenal", substring = true).captureToImage().asAndroidBitmap()
        fun hueAt(across: Float) = FloatArray(3)
            .also { Color.colorToHSV(card.getPixel((card.width * across).toInt(), card.height * 58 / 100), it) }[0]
        assertEquals("Chelsea, named first, is on the left", 240f, hueAt(0.3f), 2f)
        assertEquals(120f, hueAt(0.7f), 2f)
    }

    @Test
    fun `a game's title changes with the setting`() {
        val sport = tv.tellypad.core.FollowedSport("soccer/eng.1", "Premier League")
        val event = tv.tellypad.core.SportEvent(
            id = "701",
            leagueId = sport.leagueId,
            leagueName = sport.leagueName,
            name = "Arsenal at Chelsea",
            startMillis = 0,
            state = tv.tellypad.core.SportEvent.State.LIVE,
            homeLogos = listOf("240 flag"),
            awayLogos = listOf("120 flag"),
        )
        var style by mutableStateOf(tv.tellypad.core.GameTitleStyle.AUTO)
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    tv.tellypad.ui.GameCard(tv.tellypad.core.FollowedGame(event, sport), titleStyle = style) {}
                }
            }
        }
        compose.onNodeWithText("Chelsea v Arsenal").assertExists()
        compose.onNodeWithText("v").assertExists()
        style = tv.tellypad.core.GameTitleStyle.VISITOR_AT_HOME
        compose.onNodeWithText("Arsenal at Chelsea").assertExists()
        compose.onNodeWithText("@").assertExists()
    }

    @Test
    fun `Following row shows new and upcoming episodes, opens on OK, and unfollows from Hold OK`() {
        val lastOfUs = tv.tellypad.core.FollowedSeries(
            tmdbId = "tv/100088",
            name = "The Last of Us",
            art = "155",
            packageName = "com.wbd.stream",
            serviceName = "HBO Max",
            regionName = "New York",
            lastEpisode = tv.tellypad.core.EpisodeInfo(2, 4, "Day One", "2026-12-24"),
        )
        val severance = tv.tellypad.core.FollowedSeries(
            tmdbId = "tv/95396",
            name = "Severance",
            art = "215",
            packageName = "com.apple.atve.androidtv.appletv",
            serviceName = "Apple TV",
            nextEpisode = tv.tellypad.core.EpisodeInfo(2, 9, "The After Hours", "2026-12-29"),
        )
        val updates = listOf(
            tv.tellypad.core.FollowedUpdate(lastOfUs, tv.tellypad.core.FollowedUpdate.Kind.NEW, lastOfUs.lastEpisode!!),
            tv.tellypad.core.FollowedUpdate(severance, tv.tellypad.core.FollowedUpdate.Kind.UPCOMING, severance.nextEpisode!!),
        )
        val arsenal = tv.tellypad.core.FollowedSport("soccer/eng.1", "Premier League", teamId = "359", teamName = "Arsenal")
        val liveGame = tv.tellypad.core.FollowedGame(
            event = tv.tellypad.core.SportEvent(
                id = "701",
                leagueId = "soccer/eng.1",
                leagueName = "Premier League",
                name = "Arsenal at Chelsea",
                shortName = "ARS @ CHE",
                startMillis = java.time.Instant.parse("2026-12-25T15:00:00Z").toEpochMilli(),
                state = tv.tellypad.core.SportEvent.State.LIVE,
                homeLogos = listOf("220 round"),
                awayLogos = listOf("0 round"),
                leagueLogos = listOf("280 round"),
            ),
            followed = arsenal,
            liveChannel = tv.tellypad.core.LiveChannel(99L, "401", "Sky Sports"),
        )
        val now = tv.tellypad.core.WatchOption("NOW", "com.bskyb.nowtv.beta", "GB", included = true)
        val test = tv.tellypad.core.FollowedGame(
            event = liveGame.event.copy(
                id = "702",
                leagueId = "cricket/test",
                leagueName = "Test cricket",
                name = "Australia v New Zealand",
                homeLogos = listOf("230 flag"),
                awayLogos = listOf("200 flag"),
                leagueLogos = listOf("10 round"),
                stumps = tv.tellypad.core.SportEvent.Stumps(2),
            ),
            followed = tv.tellypad.core.FollowedSport("cricket/test", "International Test matches"),
            watchOption = now,
        )
        val race = tv.tellypad.core.FollowedGame(
            event = liveGame.event.copy(
                id = "703",
                leagueId = "racing/f1",
                leagueName = "Formula 1",
                name = "Australian Grand Prix",
                homeLogos = emptyList(),
                awayLogos = emptyList(),
                leagueLogos = listOf("0 flag"),
            ),
            followed = tv.tellypad.core.FollowedSport("racing/f1", "Formula 1"),
            watchOption = now,
        )
        var following by mutableStateOf(updates)
        var followingGames by mutableStateOf(listOf(liveGame, test, race))
        val opened = mutableListOf<String>()
        val customActions = object : HomeActions {
            override fun open(app: TvApp) {}
            override fun resume(item: WatchItem) {}
            override fun hide(item: WatchItem) {}
            override fun openFollowed(update: tv.tellypad.core.FollowedUpdate) { opened += update.series.name }
            override fun unfollow(series: tv.tellypad.core.FollowedSeries) {
                following = following.filterNot { it.series.tmdbId == series.tmdbId }
            }
            override fun openGame(game: tv.tellypad.core.FollowedGame) { opened += game.event.name }
            override fun unfollowSport(sport: tv.tellypad.core.FollowedSport) {
                followingGames = followingGames.filterNot { it.followed.key == sport.key }
            }
            override fun openSettings() {}
            override fun openSearch() {}
            override fun openVoiceSearch() {}
            override fun openTvSettings() {}
            override fun openAudio() {}
            override fun openAppInfo(app: TvApp) {}
            override fun openPlayStore(app: TvApp) {}
            override fun addToDock(app: TvApp) {}
            override fun removeFromDock(app: TvApp) {}
            override fun moveInDock(app: TvApp, by: Int) {}
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!, following = following),
                        AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5"),
                        "20:14",
                        customActions,
                        followingGames = followingGames,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.captureNow("home-following")
        compose.onNodeWithText("Test cricket · NOW").assertExists()
        compose.onNodeWithContentDescription("Australia v New Zealand, Stumps, day 2, Test cricket, NOW").assertExists()
        compose.onNodeWithText("Premier League · Sky Sports").assertExists()
        compose.onNodeWithContentDescription("Chelsea v Arsenal, Live, Premier League, Sky Sports").assertExists()
        // The chips change where they are as the games go on.
        followingGames = listOf(liveGame.copy(event = liveGame.event.copy(halfTime = true)), test, race)
        compose.waitForIdle()
        compose.captureNow("home-following-half-time")
        compose.onNodeWithContentDescription("Chelsea v Arsenal, Half time", substring = true).assertExists()
        val over = tv.tellypad.core.SportEvent.State.FINAL
        followingGames = listOf(
            liveGame.copy(event = liveGame.event.copy(state = over)),
            test.copy(event = test.event.copy(state = over, stumps = null, calledOff = true)),
            race.copy(event = race.event.copy(state = over)),
        )
        compose.waitForIdle()
        compose.captureNow("home-following-over")
        compose.onNodeWithContentDescription("Chelsea v Arsenal, Full time", substring = true).assertExists()
        compose.onNodeWithContentDescription("Australia v New Zealand, Called off", substring = true).assertExists()
        compose.onNodeWithContentDescription("Australian Grand Prix, Finished", substring = true).assertExists()
        followingGames = listOf(liveGame)
        compose.waitForIdle()

        // Shows come first, then Sports and Live, which puts Live TV first with no Pick for me dice.
        assertSelected("Pick for me, Shows")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Live TV, Sports and Live")
        compose.onNodeWithContentDescription("Pick for me, Sports and Live").assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithContentDescription("Chelsea v Arsenal", substring = true).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("Arsenal at Chelsea"), opened)

        // Hold OK on the live game -> Unfollow Arsenal removes it, and with it the row, and moves focus to the row above.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Unfollow Arsenal").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("Chelsea v Arsenal", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Sports and Live").assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 4)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Pick for me, Shows")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithContentDescription("The Last of Us", substring = true).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("Arsenal at Chelsea", "The Last of Us"), opened)

        // Right moves to upcoming show; Hold OK -> Unfollow removes it.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithContentDescription("Severance", substring = true).assertIsFocused()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Unfollow").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("Severance", substring = true).assertDoesNotExist()
    }

    @Test
    fun `Sports and Live puts Live TV first and mixes live news, weather, and breakfast with games`() {
        val opened = mutableListOf<String>()
        val liveGame = tv.tellypad.core.FollowedGame(
            tv.tellypad.core.SportEvent(
                "g1", "soccer/eng.1", "Premier League", "Arsenal at Chelsea", "ARS @ CHE",
                homeTeamName = "Chelsea", awayTeamName = "Arsenal",
                startMillis = 1_000_000L, state = tv.tellypad.core.SportEvent.State.LIVE,
                homeLogos = listOf("220 round"), awayLogos = listOf("0 round"), leagueLogos = listOf("270 square"),
            ),
            tv.tellypad.core.FollowedSport("soccer/eng.1", "Premier League", "359", "Arsenal"),
            watchOption = tv.tellypad.core.WatchOption("Sky Sports", "com.sky.sports", "GB", included = true),
        )
        val breakfast = tv.tellypad.core.LiveChannel(1L, "101", "BBC One", nowPlaying = "BBC Breakfast", art = "200")
        val weather = tv.tellypad.core.LiveChannel(2L, "202", "The Weather Channel", nowPlaying = "Local Forecast", art = "180")
        val news = tv.tellypad.core.LiveChannel(3L, "201", "BBC News", nowPlaying = "BBC News at Six")
        val liveActions = object : HomeActions by actions {
            override fun openLiveTv() { opened += "live-tv" }
            override fun openLiveChannel(channel: tv.tellypad.core.LiveChannel) { opened += "channel:${channel.name}" }
            override fun openGame(game: tv.tellypad.core.FollowedGame) { opened += "game:${game.event.name}" }
        }
        val liveApp = TvApp(Home.LIVE_TV, "Live TV")
        val apps = home!!.let { it.copy(dock = listOf(liveApp) + it.dock.dropLast(1), others = listOf(it.dock.last()) + it.others) }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), apps),
                        audio = null,
                        time = "08:15",
                        actions = liveActions,
                        followingGames = listOf(liveGame),
                        liveChannels = listOf(breakfast, weather, news),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Sports and Live").assertExists()
        compose.captureNow("home-sports-and-live")

        // First tile in Sports and Live is Live TV; OK opens Live TV.
        assertSelected("Live TV, Sports and Live")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("live-tv"), opened)

        // Right moves to live game, then live TV channel; OK opens channel, Hold OK opens Watch / Live TV menu.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithContentDescription("Chelsea v Arsenal", substring = true).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithContentDescription("BBC Breakfast, Live, BBC One").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("live-tv", "channel:BBC One"), opened)

        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNode(androidx.compose.ui.test.hasText("Live TV") and androidx.compose.ui.test.isFocused()).assertExists()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("live-tv", "channel:BBC One", "live-tv"), opened)
    }

    @Test
    fun `shows Tellyport icon between headphones and settings when installed with no active profile`() {
        watching = partWatched
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(watching, it) },
                        AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5"),
                        "20:14",
                        object : HomeActions by actions {
                            override fun openTellyport() { did += "tellyport" }
                        },
                        tellyportInstalled = true,
                    )
                }
            }
        }
        compose.waitForIdle()
        // Up to Voice search, Right to Search, Right to Headphones, Right to Tellyport button.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 3)
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Tellyport") and androidx.compose.ui.test.isFocused()).assertExists()
        compose.captureNow("home-tellyport-idle")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("tellyport"), did)
        // Right from Tellyport reaches the Settings gear.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelected("Settings")
    }

    @Test
    fun `More expands hidden apps and Hold OK shows or hides an app on Home`() {
        val visibleApps = listOf(TvApp("com.netflix.ninja", "Netflix"), TvApp("vlc", "VLC"))
        val notes = TvApp("com.example.notes", "Notes", hasTvIcon = false)
        val calc = TvApp("com.example.calc", "Calculator", hasTvIcon = false)
        var current by mutableStateOf(HomeApps(listOf(visibleApps.first()), listOf(visibleApps.last()), hidden = listOf(calc, notes)))
        val customActions = object : HomeActions by actions {
            override fun setAppVisible(app: TvApp, visible: Boolean) {
                did += "${if (visible) "show" else "hide"} ${app.label}"
                current = if (visible) {
                    current.copy(others = current.others + app, hidden = current.hidden - app)
                } else {
                    current.copy(dock = current.dock - app, others = current.others - app, hidden = current.hidden + app)
                }
            }
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(HomeState(emptyList(), current), null, "20:14", customActions, openingRows = false)
                }
            }
        }
        compose.waitForIdle()

        // Hidden apps stay collapsed until More is pressed.
        compose.onNodeWithContentDescription("Calculator").assertDoesNotExist()
        compose.onNodeWithText("More").assertIsDisplayed()

        // Down from Dock to VLC, Right to More, OK expands Other apps.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("VLC")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("More").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Less").assertIsDisplayed()
        compose.onNodeWithText("More apps").assertIsDisplayed()
        compose.onNodeWithContentDescription("Calculator").assertIsDisplayed()
        compose.captureNow("home-more-apps")

        // Down from Less (col 1) reaches Notes (col 1); Left moves to Calculator (col 0).
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Notes")
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelected("Calculator")
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Move to Main").assertIsFocused()
        compose.captureNow("home-hidden-app-menu")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("show Calculator"), did)
        assertSelected("Calculator")

        // Hold OK on a visible app offers Move to More.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Add to dock").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Move to More").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("show Calculator", "hide Calculator"), did)
    }

    @Test
    fun `non-TV icons hide text labels while keeping accessible names`() {
        val adaptiveArt = tv.tellypad.ui.renderIconArt(
            android.graphics.drawable.AdaptiveIconDrawable(
                android.graphics.drawable.ColorDrawable(Color.rgb(0x1D, 0x4E, 0xD8)),
                object : android.graphics.drawable.Drawable() {
                    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.WHITE
                    }
                    override fun draw(canvas: android.graphics.Canvas) {
                        val cx = bounds.exactCenterX()
                        val cy = bounds.exactCenterY()
                        canvas.drawCircle(cx, cy, bounds.width() * 0.22f, paint)
                    }
                    override fun setAlpha(alpha: Int) {}
                    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
                    @Deprecated("Deprecated in Java")
                    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
                },
            ),
        )
        val mixedArt = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(packageName: String): AppArt? = when (packageName) {
                "adaptive" -> adaptiveArt
                "legacy" -> AppArt(createBitmap(128, 128).apply { eraseColor(Color.rgb(0x16, 0xA3, 0x4A)) }.asImageBitmap(), isBanner = false, fillsTile = false)
                "noart" -> null
                else -> art.load(packageName)
            }
        }
        val sampleHome = HomeApps(
            dock = listOf(TvApp("YouTube", "YouTube"), TvApp("adaptive", "Adaptive App"), TvApp("legacy", "Legacy App"), TvApp("noart", "No Art App")),
            others = listOf(TvApp("Netflix", "Netflix")),
        )
        val sampleRegions = mapOf(
            "adaptive" to listOf(tv.tellypad.apps.Tellyport.Region("US", "United States", "us", "🇺🇸")),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides mixedArt, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), sampleHome),
                        null,
                        "20:14",
                        actions,
                        regions = sampleRegions,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Adaptive and legacy icons omit text labels while keeping accessible names; missing art falls back to text.
        compose.onNodeWithContentDescription("Adaptive App, United States").assertIsDisplayed()
        compose.onNodeWithText("Adaptive App").assertDoesNotExist()
        compose.onNodeWithContentDescription("Legacy App").assertIsDisplayed()
        compose.onNodeWithText("Legacy App").assertDoesNotExist()
        compose.onNodeWithText("No Art App").assertIsDisplayed()
        compose.captureNow("home-adaptive-icons")
    }

    @Test
    fun `apps with the same name keep their labels`() {
        val sameArt = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(packageName: String) =
                AppArt(createBitmap(128, 128).apply { eraseColor(Color.rgb(0x16, 0xA3, 0x4A)) }.asImageBitmap(), isBanner = false, fillsTile = packageName == "com.cbs.ca")
        }
        val apps = tv.tellypad.core.disambiguateApps(
            listOf(TvApp("com.cbs.ott", "Paramount+"), TvApp("com.cbs.ca", "Paramount+"), TvApp("legacy", "Legacy App")),
        )
        val moreApps = tv.tellypad.core.disambiguateApps(
            listOf(TvApp("com.netflix.ninja", "Netflix"), TvApp("com.netflix.mediaclient", "Netflix")),
            phoneApps = setOf("com.netflix.mediaclient"),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides sameArt, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), HomeApps(dock = apps, others = moreApps)),
                        null,
                        "20:14",
                        actions,
                        regions = mapOf("com.cbs.ca" to listOf(tv.tellypad.apps.Tellyport.Region("CA", "Canada", "ca", "🇨🇦"))),
                        openingRows = false,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.captureNow("home-same-name-apps")
        compose.onNodeWithText("Paramount+ (International)", useUnmergedTree = true).assertIsDisplayed()
        for (label in listOf("Paramount+ (US)", "Netflix (phone)")) {
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            val node = compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
            node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(layouts)
            org.junit.Assert.assertFalse("$label is cut off", layouts.single().hasVisualOverflow)
        }
        compose.onNodeWithText("Legacy App").assertDoesNotExist()

        // Each opens its own app from the remote.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("open Paramount+ (US)", "open Paramount+ (International)"), did)
    }

    @Test
    fun `recommendations row opens titles with D-Pad, supports multi-region Hold OK, and can be reordered or hidden`() {
        val recs = listOf(
            tv.tellypad.core.RecommendedTitle(
                key = "rec/shared/tv/bbc/blue-planet/2017",
                tmdbId = "tv/74313",
                title = "Blue Planet II",
                packageName = "BBC iPlayer",
                serviceName = "BBC iPlayer",
                art = "190",
                directLink = "https://www.bbc.co.uk/iplayer/episode/1",
                year = "2017",
                regionCountry = "GB",
                regionName = "London",
                regionIcon = "🇬🇧",
                profileId = "gb",
            ),
            tv.tellypad.core.RecommendedTitle(
                tmdbId = "movie/438631",
                key = "rec/shared/movie/netflix/dune/2021",
                title = "Dune",
                packageName = "Netflix",
                serviceName = "Netflix",
                art = "30",
                directLink = "https://www.netflix.com/title/81199139",
                year = "2021",
            ),
            tv.tellypad.core.RecommendedTitle(
                tmdbId = "tv/95396",
                key = "rec/shared/tv/apple/severance/2022",
                title = "Severance",
                packageName = "Apple TV",
                serviceName = "Apple TV",
                art = "260",
                directLink = "https://tv.apple.com/show/1",
                year = "2022",
            ),
        )
        var layout by mutableStateOf(tv.tellypad.core.HomeLayout())
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(emptyList(), it, layout = layout) },
                        null,
                        "20:14",
                        actions,
                        regions = mapOf(
                            "BBC iPlayer" to listOf(tv.tellypad.apps.Tellyport.Region("GB", "London", "gb", "🇬🇧")),
                            "Netflix" to listOf(
                                tv.tellypad.apps.Tellyport.Region("GB", "London", "gb", "🇬🇧"),
                                tv.tellypad.apps.Tellyport.Region("US", "New York", "us", "🇺🇸"),
                            ),
                        ),
                        recommendations = recs,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Shows").assertIsDisplayed()
        compose.captureNow("home-recommendations")

        // With Continue watching empty, Shows is the first row so focus starts on its dice, then Blue Planet II.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("rec:Blue Planet II"), did)

        // Dune is in Movies (multi-region Netflix), Hold OK opens menu with Watch later first, then region options.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Open in 🇬🇧 London").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Open in 🇺🇸 New York").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("rec:Blue Planet II", "rec:Dune:us"), did)

        layout = layout.setVisible(tv.tellypad.core.HomeSection.MOVIES, false)
        compose.waitForIdle()
        compose.onNodeWithText("Movies").assertDoesNotExist()
    }

    @Test
    fun `Hold OK offers Follow series on Continue watching and Follow series plus Hide on recommendations`() {
        val watch = WatchItem("Netflix", "Slow Horses", positionMillis = 600_000L, durationMillis = 3_600_000L)
        val recs = listOf(
            tv.tellypad.core.RecommendedTitle(
                key = "rec/tmdb/tv/95480",
                title = "Dark",
                packageName = "Netflix",
                serviceName = "Netflix",
                year = "2017",
                tmdbId = "tv/95480",
            ),
            tv.tellypad.core.RecommendedTitle(
                key = "rec/tmdb/movie/438631",
                title = "Dune",
                packageName = "Netflix",
                serviceName = "Netflix",
                year = "2021",
                tmdbId = "movie/438631",
            ),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(listOf(watch), it) },
                        null,
                        "20:14",
                        actions,
                        recommendations = recs,
                        canFollowFromHome = true,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Hold OK on Continue watching offers Watch later first, then Open Netflix, Follow series, Remove.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Follow series").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("follow-watch:Slow Horses"), did)

        // Down moves to Shows, with a TV recommendation ("Dark"): Hold OK offers Watch later, Open Netflix, Follow series, Hide.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Follow series").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("follow-watch:Slow Horses", "follow-rec:Dark"), did)

        // Down moves to Movies ("Dune"): Hold OK offers Watch later, Open Netflix, and Hide (not Follow series).
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Hide").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("follow-watch:Slow Horses", "follow-rec:Dark", "hide-rec:Dune"), did)
    }

    @Test
    fun `Hold OK on YouTube Continue watching offers Open channel, Open YouTube, and Follow channel without Follow series`() {
        val youtubeApp = TvApp("com.google.android.youtube.tv", "YouTube")
        val video = WatchItem(
            packageName = youtubeApp.packageName,
            title = "Big Buck Bunny 4K",
            positionMillis = 120_000L,
            durationMillis = 900_000L,
            channel = "Blender Studio",
        )
        home = home!!.copy(dock = listOf(youtubeApp) + home!!.dock.drop(1))
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(listOf(video), it) },
                        null,
                        "20:14",
                        actions,
                        canFollowFromHome = true,
                        canFollowYouTubeChannel = true,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Hold OK offers Watch later first, then Open Blender Studio, Open YouTube, Follow channel, Remove (no Follow series).
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.onNodeWithText("Open Blender Studio").assertIsDisplayed()
        compose.onNodeWithText("Open YouTube").assertIsDisplayed()
        compose.onNodeWithText("Follow channel").assertIsDisplayed()
        compose.onNodeWithText("Follow series").assertDoesNotExist()
        compose.captureNow("home-youtube-menu")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Open Blender Studio").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("channel:Blender Studio"), did)

        // Hold OK again -> Down x2 -> OK opens YouTube itself.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Open YouTube").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("channel:Blender Studio", "open YouTube"), did)

        // Hold OK again -> Down x3 -> OK follows the YouTube channel.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithText("Follow channel").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("channel:Blender Studio", "open YouTube", "follow-yt:Blender Studio"), did)
    }

    @Test
    fun `Videos shows followed YouTube uploads with OK to watch and Hold OK menu`() {
        val youtubeApp = TvApp("com.google.android.youtube.tv", "YouTube")
        val nowMillis = java.time.OffsetDateTime.parse("2026-12-30T18:00:00Z").toInstant().toEpochMilli()
        val channel = tv.tellypad.core.FollowedYouTubeChannel("UC0intLFzLaudFG-xAvUEO-A", "Blender Studio")
        val freshUpload = tv.tellypad.core.FollowedYouTubeUpdate(
            channel,
            tv.tellypad.core.YouTubeChannelVideo("aqz-KE-bpKQ", "Big Buck Bunny 4K", nowMillis - 3_600_000L, "210"),
        )
        val earlierUpload = tv.tellypad.core.FollowedYouTubeUpdate(
            channel,
            tv.tellypad.core.YouTubeChannelVideo("YE7VzlLtp-4", "Sintel Behind the Scenes", nowMillis - 5L * 24 * 60 * 60 * 1000L, "30"),
        )
        home = home!!.copy(dock = listOf(youtubeApp) + home!!.dock.drop(1))
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let {
                            HomeState(
                                watching = emptyList(),
                                apps = it,
                                youtubeUpdates = listOf(freshUpload, earlierUpload),
                                snapshotAtMillis = nowMillis,
                            )
                        },
                        null,
                        "20:14",
                        actions,
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Videos").assertIsDisplayed()
        compose.onNodeWithText("Big Buck Bunny 4K").assertIsDisplayed()
        compose.onNodeWithText("New").assertDoesNotExist()
        assertTrue(compose.onAllNodesWithText("Dec", substring = true).fetchSemanticsNodes().isEmpty())
        compose.captureNow("home-videos")

        // OK opens the video directly.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("yt-upload:aqz-KE-bpKQ"), did)

        // Hold OK offers Watch later first, then Open channel, Open YouTube, Unfollow channel, Hide.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.onNodeWithText("Open Blender Studio").assertIsDisplayed()
        compose.onNodeWithText("Open YouTube").assertIsDisplayed()
        compose.onNodeWithText("Unfollow Blender Studio").assertIsDisplayed()
        compose.onNodeWithText("Hide").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithText("Unfollow Blender Studio").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("yt-upload:aqz-KE-bpKQ", "unfollow-yt:Blender Studio"), did)
    }

    @Test
    fun `bluetooth audio overlay lists paired devices, toggles on OK without reordering, and restores focus on Back`() {
        val sony = tv.tellypad.core.PairedBluetoothAudio(
            "AA:BB:CC:DD:EE:01",
            "WH-1000XM5",
            tv.tellypad.core.PairedBluetoothAudio.ConnectionState.CONNECTED,
            batteryPercent = 85,
        )
        val buds = tv.tellypad.core.PairedBluetoothAudio(
            "AA:BB:CC:DD:EE:02",
            "Pixel Buds Pro",
            tv.tellypad.core.PairedBluetoothAudio.ConnectionState.DISCONNECTED,
        )
        var overlay by mutableStateOf(tv.tellypad.ui.AudioOverlayState())
        val overlayActions = object : HomeActions by actions {
            override fun openAudio() {
                did += "open-audio"
                overlay = tv.tellypad.ui.AudioOverlayState(visible = true, devices = listOf(buds, sony))
            }

            override fun closeAudio() {
                did += "close-audio"
                overlay = overlay.copy(visible = false)
            }

            override fun toggleBluetoothDevice(device: tv.tellypad.core.PairedBluetoothAudio) {
                did += "toggle:${device.name}:${device.state}"
                overlay = overlay.copy(
                    devices = overlay.devices.map { d ->
                        if (d.address == device.address) {
                            d.copy(
                                state = if (d.state == tv.tellypad.core.PairedBluetoothAudio.ConnectionState.CONNECTED) {
                                    tv.tellypad.core.PairedBluetoothAudio.ConnectionState.DISCONNECTED
                                } else {
                                    tv.tellypad.core.PairedBluetoothAudio.ConnectionState.CONNECTED
                                },
                                batteryPercent = if (d.state == tv.tellypad.core.PairedBluetoothAudio.ConnectionState.CONNECTED) null else 70,
                            )
                        } else {
                            d
                        }
                    },
                )
            }
        }
        watching = partWatched
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(watching, it) },
                        AudioDevice(AudioDevice.Kind.BLUETOOTH, "WH-1000XM5", batteryPercent = 85),
                        "20:14",
                        overlayActions,
                        audioOverlay = overlay,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Navigate with D-pad to Headphones and press OK to open the overlay.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.onNodeWithText("WH-1000XM5 · 85%").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)

        compose.onNodeWithText("Bluetooth audio").assertIsDisplayed()
        compose.onNodeWithText("Connected · 85%").assertIsDisplayed()
        compose.onNodeWithText("Not connected").assertIsDisplayed()
        compose.onNode(androidx.compose.ui.test.hasText("WH-1000XM5") and androidx.compose.ui.test.isFocused()).assertExists()
        compose.captureNow("home-audio-menu")

        // Move down to Pixel Buds Pro and press OK to connect: it updates in place without jumping above WH-1000XM5.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNode(androidx.compose.ui.test.hasText("Pixel Buds Pro") and androidx.compose.ui.test.isFocused()).assertExists()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Connected · 70%").assertIsDisplayed()
        compose.onNode(androidx.compose.ui.test.hasText("Pixel Buds Pro") and androidx.compose.ui.test.isFocused()).assertExists()

        // Down reaches Pair new device and TV settings at the bottom.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Pair new device").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNode(androidx.compose.ui.test.hasText("TV settings") and androidx.compose.ui.test.isFocused()).assertExists()

        // Back closes the overlay and returns focus to the Headphones button.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Bluetooth audio").assertDoesNotExist()
        compose.onNodeWithText("WH-1000XM5 · 85%").assertIsFocused()

        // Opening again and choosing Pair new device closes the overlay and opens PAIR.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Pair new device").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(
            listOf("open-audio", "toggle:Pixel Buds Pro:DISCONNECTED", "close-audio", "open-audio", "close-audio", "setting PAIR"),
            did,
        )
    }

    @Test
    fun `bluetooth audio overlay asks for Nearby devices when ungranted and focuses Pair new device when empty`() {
        var overlay by mutableStateOf(
            tv.tellypad.ui.AudioOverlayState(visible = true, needsPermission = true),
        )
        val overlayActions = object : HomeActions by actions {
            override fun requestBluetoothPermission() {
                did += "request-bt"
                overlay = tv.tellypad.ui.AudioOverlayState(visible = true, needsPermission = false, devices = emptyList())
            }
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(home?.let { HomeState(watching, it) }, null, "20:14", overlayActions, audioOverlay = overlay)
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Allow Nearby devices").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("request-bt"), did)

        // With permission granted and zero paired audio devices, note shows and Pair new device gets focus.
        compose.onNodeWithText("No paired audio devices").assertIsDisplayed()
        compose.onNodeWithText("Pair new device").assertIsFocused()
    }

    @Test
    fun `bluetooth audio overlay pins devices discovered after initial snapshot so connecting them does not reorder rows`() {
        val a = tv.tellypad.core.PairedBluetoothAudio(
            "AA:BB:CC:DD:EE:01",
            "Alpha Cans",
            tv.tellypad.core.PairedBluetoothAudio.ConnectionState.CONNECTED,
        )
        val b = tv.tellypad.core.PairedBluetoothAudio(
            "AA:BB:CC:DD:EE:02",
            "Beta Buds",
            tv.tellypad.core.PairedBluetoothAudio.ConnectionState.DISCONNECTED,
        )
        val c = tv.tellypad.core.PairedBluetoothAudio(
            "AA:BB:CC:DD:EE:03",
            "Gamma Speaker",
            tv.tellypad.core.PairedBluetoothAudio.ConnectionState.DISCONNECTED,
        )
        var overlay by mutableStateOf(tv.tellypad.ui.AudioOverlayState(visible = true, devices = listOf(a)))
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(home?.let { HomeState(watching, it) }, null, "20:14", actions, audioOverlay = overlay)
                }
            }
        }
        compose.waitForIdle()

        // Refresh discovers Beta Buds and Gamma Speaker after the initial cached snapshot.
        overlay = overlay.copy(devices = listOf(a, b, c))
        compose.waitForIdle()

        // Focus Gamma Speaker (3rd row), then connect it: it must stay below Beta Buds, not jump above it.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNode(androidx.compose.ui.test.hasText("Gamma Speaker") and androidx.compose.ui.test.isFocused()).assertExists()

        overlay = overlay.copy(
            devices = listOf(
                a,
                b,
                c.copy(state = tv.tellypad.core.PairedBluetoothAudio.ConnectionState.CONNECTED, batteryPercent = 90),
            ),
        )
        compose.waitForIdle()

        compose.onNode(androidx.compose.ui.test.hasText("Gamma Speaker") and androidx.compose.ui.test.isFocused()).assertExists()
        val betaTop = compose.onNodeWithText("Beta Buds").fetchSemanticsNode().boundsInRoot.top
        val gammaTop = compose.onNodeWithText("Gamma Speaker").fetchSemanticsNode().boundsInRoot.top
        org.junit.Assert.assertTrue("Expected Beta Buds ($betaTop) above Gamma Speaker ($gammaTop)", betaTop < gammaTop)
    }

    @Test
    fun `Hold OK saves something for later, in the row for its kind`() {
        val slowHorses = WatchItem("Apple TV", "Slow Horses", 600_000L, 3_600_000L, art = "260", isMovie = false)
        val dune = tv.tellypad.core.LaterItem("title:movie/1", "Dune", tmdbId = "movie/1", art = "30", packageName = "Netflix", serviceName = "Netflix")
        var state by mutableStateOf(
            HomeState(listOf(slowHorses), home!!, later = listOf(dune)),
        )
        val later = object : HomeActions by actions {
            override fun watchLater(item: tv.tellypad.core.LaterItem) {
                did += "later:${item.title}"
                state = state.copy(watching = emptyList(), later = listOf(item) + state.later)
            }
            override fun openLater(item: tv.tellypad.core.LaterItem, profileId: String?) { did += "open-later:${item.title}" }
            override fun removeFromWatchLater(item: tv.tellypad.core.LaterItem) { did += "remove-later:${item.title}" }
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) { HomeScreen(state, null, "20:14", later) }
            }
        }
        compose.waitForIdle()

        // Continue watching: Watch later, Open Apple TV, Remove.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNode(androidx.compose.ui.test.hasText("Watch later") and androidx.compose.ui.test.hasClickAction()).assertIsFocused()
        compose.captureNow("home-watch-later-menu")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        assertEquals(listOf("later:Slow Horses"), did)

        // Continue watching is empty now, so the dice in Shows is selected, and what's saved is after it.
        assertSelected("Pick for me, Shows")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.captureNow("home-watch-later")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("open-later:Slow Horses", did.last())
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Remove from Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("remove-later:Slow Horses", did.last())
    }

    @Test
    fun `top-right profile circle wraps left from mic, switches via compact dropdown, and offers Move to profile`() {
        val alex = tv.tellypad.core.UserProfile(id = "alex", name = "Alex", colorIndex = 0)
        val sam = tv.tellypad.core.UserProfile(id = "sam", name = "Sam", colorIndex = 1)
        val kids = tv.tellypad.core.UserProfile(id = "kids", name = "Kids", colorIndex = 2)
        val profiles = listOf(alex, sam, kids)
        watching = listOf(partWatched.first())
        compose.setContent {
            TellypadTheme(profileColorSlot = alex.colorSlot) {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(watching, it) },
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun switchUserProfile(profileId: String) { did += "switch:$profileId" }
                            override fun openProfiles() { did += "manage-profiles" }
                            override fun moveWatchingToProfile(item: WatchItem, profile: tv.tellypad.core.UserProfile) {
                                did += "move:${item.title}:${profile.id}"
                            }
                        },
                        userProfiles = profiles,
                        activeUserProfile = alex,
                    )
                }
            }
        }
        compose.waitForIdle()

        // First tile is Continue watching; Hold OK offers Watch later, Open <app>, Move to profile, Remove.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.onNodeWithText("Move to profile").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Move to profile").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Move to profile").assertIsDisplayed()
        compose.onNodeWithText("Sam").assertIsFocused()
        compose.onNodeWithText("Kids").assertIsDisplayed()
        // Back returns to the item's Hold OK menu.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Move to profile").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Move to profile").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Sam").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("move:${partWatched.first().title}:sam"), did)

        // Up from top-left tile lands on Mic; Left from Mic wraps directly to the top-right Profile pill.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithContentDescription("Voice search").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithContentDescription("Profile: Alex").assertIsFocused()
        compose.onNodeWithText("Alex").assertIsDisplayed()

        // OK opens the compact Switch profile dropdown.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Switch profile").assertIsDisplayed()
        assertEquals(2, compose.onAllNodesWithText("Alex").fetchSemanticsNodes().size)
        compose.onAllNodesWithText("Alex")[1].assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Sam").assertIsFocused()
        compose.captureNow("home-profiles-dropdown")

        // Selecting Sam switches profiles and returns focus to the profile circle.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("move:${partWatched.first().title}:sam", "switch:sam"), did)
        compose.onNodeWithContentDescription("Profile: Alex").assertIsFocused()

        // Reopen dropdown and choose Manage profiles.
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithText("Manage profiles").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("move:${partWatched.first().title}:sam", "switch:sam", "manage-profiles"), did)
    }

    @Test
    fun `active profile shades background and surfaces and updates when switching profiles`() {
        val kids = tv.tellypad.core.UserProfile(id = "kids", name = "Kids", colorIndex = 2) // Amber
        val sam = tv.tellypad.core.UserProfile(id = "sam", name = "Sam", colorIndex = 1) // Teal
        val profiles = listOf(kids, sam)
        var active by mutableStateOf(kids)
        var seenBackground: androidx.compose.ui.graphics.Color? = null
        var seenSurface: androidx.compose.ui.graphics.Color? = null
        watching = listOf(partWatched.first())
        compose.setContent {
            TellypadTheme(profileColorSlot = active.colorSlot) {
                seenBackground = tv.tellypad.ui.TellypadColors.Background
                seenSurface = tv.tellypad.ui.TellypadColors.Surface
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        home?.let { HomeState(watching, it) },
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun switchUserProfile(profileId: String) {
                                active = profiles.first { it.id == profileId }
                            }
                        },
                        userProfiles = profiles,
                        activeUserProfile = active,
                    )
                }
            }
        }
        compose.waitForIdle()

        val amberPalette = tv.tellypad.core.ProfileTheme.paletteFor(kids.colorSlot)
        assertEquals(androidx.compose.ui.graphics.Color(amberPalette.background), seenBackground)
        assertEquals(androidx.compose.ui.graphics.Color(amberPalette.surface), seenSurface)
        compose.captureNow("home-profile-amber")

        // Switch from Kids (Amber) to Sam (Teal) via the top-bar profile picker.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithContentDescription("Profile: Kids").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Sam").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()

        val tealPalette = tv.tellypad.core.ProfileTheme.paletteFor(sam.colorSlot)
        assertEquals(androidx.compose.ui.graphics.Color(tealPalette.background), seenBackground)
        assertEquals(androidx.compose.ui.graphics.Color(tealPalette.surface), seenSurface)
    }

    @Test
    fun `Hold OK keeps Move to profile available on followed shows and recommendations`() {
        val alex = tv.tellypad.core.UserProfile(id = "alex", name = "Alex", colorIndex = 0)
        val sam = tv.tellypad.core.UserProfile(id = "sam", name = "Sam", colorIndex = 1)
        val series = tv.tellypad.core.FollowedSeries("tv/10", "Severance", packageName = "Apple TV")
        val followedUpdate = tv.tellypad.core.FollowedUpdate(
            series = series,
            kind = tv.tellypad.core.FollowedUpdate.Kind.NEW,
            episode = tv.tellypad.core.EpisodeInfo(2, 1, "Ep 1", "2026-01-17"),
        )
        val rec = tv.tellypad.core.RecommendedTitle(
            key = "rec/movie/42",
            title = "Arrival",
            packageName = "Apple TV",
            serviceName = "Apple TV",
            tmdbId = "movie/42",
        )
        val moved = mutableListOf<String>()
        val moveActions = object : HomeActions by actions {
            override fun moveFollowedSeriesToProfile(series: tv.tellypad.core.FollowedSeries, profile: tv.tellypad.core.UserProfile) {
                moved += "series:${series.tmdbId}:${profile.id}"
            }
            override fun moveRecommendationToProfile(item: tv.tellypad.core.RecommendedTitle, profile: tv.tellypad.core.UserProfile) {
                moved += "rec:${item.tmdbId}:${profile.id}"
            }
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(
                            emptyList(),
                            home!!,
                            searchesTitles = true,
                            following = listOf(followedUpdate),
                        ),
                        null,
                        "20:14",
                        moveActions,
                        homePresses,
                        recommendations = listOf(rec),
                        userProfiles = listOf(alex, sam),
                        activeUserProfile = alex,
                    )
                }
            }
        }

        // Shows row starts on "Pick for me, Shows"; Right lands on Severance (FollowedUpdate).
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.onNodeWithText("Move to profile").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Move to profile").assertIsFocused()
        compose.captureNow("home-move-to-profile-menu")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Move to profile").assertIsDisplayed()
        compose.onNodeWithText("Sam").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("series:tv/10:sam"), moved)

        // Move down to Movies -> Arrival (RecommendedTitle) -> Hold OK still offers Move to profile.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.onNodeWithText("Move to profile").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Move to profile").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Sam").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("series:tv/10:sam", "rec:movie/42:sam"), moved)
    }

    private var openingRows by mutableStateOf(true)
    private var savedClips by mutableStateOf(9)

    private fun showOpeningRows(extra: List<WatchItem> = emptyList()) {
        val saved = (1..12).map {
            tv.tellypad.core.LaterItem("title:movie/$it", "Movie $it", tmdbId = "movie/$it", art = "${it * 25}", packageName = "Netflix", serviceName = "Netflix")
        }
        val clips = (1..9).map { tv.tellypad.core.WatchLater.from(tv.tellypad.core.YouTubeVideo("abcdefghij$it", "Clip $it", "Channel", null)) }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(HomeState(partWatched + extra, home!!, searchesTitles = true, later = saved + clips.take(savedClips)), null, "20:14", actions, homePresses, openingRows = openingRows)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertSelectedStarts(text: String) {
        compose.onNode(androidx.compose.ui.test.isFocused()).assert(androidx.compose.ui.test.hasContentDescription(text, substring = true))
    }

    private fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun `with rows that open, each goes to the same place at the top of the screen, and the first keeps the top bar`() {
        showOpeningRows()
        compose.onNodeWithText("20:14").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("20:14").assertIsNotDisplayed()
        val place = top("Videos")
        compose.captureNow("home-open-rows")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(place, top("Movies"), 1f)
        // The dock is last, and gets there too.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("YouTube")
        compose.onNodeWithText("Movies").assertIsNotDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals(place, top("Movies"), 1f)
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 3)
        compose.onNodeWithText("20:14").assertIsDisplayed()
    }

    private fun hasCard(text: String) = compose.onAllNodesWithContentDescription(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `going right past the end of a row opens the rest on a page, and Left or Back returns`() {
        showOpeningRows()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        val place = top("Movies")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 5)
        assertSelectedStarts("Movie 5")
        assertFalse(hasCard("Movie 12"))
        compose.onNodeWithContentDescription("More, Movies").assertIsDisplayed()
        compose.captureNow("home-row-end")

        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelectedStarts("Movie 6")
        compose.onNodeWithContentDescription("Movie 12", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        // Home isn't there for a screen reader.
        assertFalse(hasCard("Movie 5"))
        compose.captureNow("home-row-page")

        // Up and Down stay on it, and so does Left until the start of a line.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        assertSelectedStarts("Movie 6")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelectedStarts("Movie 12")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelectedStarts("Movie 12")
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelectedStarts("Movie 6")
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelectedStarts("Movie 5")
        assertFalse(hasCard("Movie 12"))
        assertEquals(place, top("Movies"), 1f)

        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_BACK)
        assertSelectedStarts("Movie 5")
        assertFalse(hasCard("Movie 12"))
        assertEquals(place, top("Movies"), 1f)

        // Back on Home still goes to the top.
        compose.press(KeyEvent.KEYCODE_BACK)
        assertSelectedStarts("An Office of Spies")
    }

    @Test
    fun `holding Right or Left stops at the edge, and another press goes past it`() {
        showOpeningRows()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.hold(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 9)
        assertSelectedStarts("Movie 5")
        assertFalse(hasCard("Movie 12"))
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 3)
        assertSelectedStarts("Movie 8")
        compose.hold(KeyEvent.KEYCODE_DPAD_LEFT, repeats = 9)
        assertSelectedStarts("Movie 6")
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelectedStarts("Movie 5")
    }

    /** Presses buttons one after another, before the screen gets to draw again. */
    private fun pressBeforeDrawing(vararg keyCodes: Int) {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            keyCodes.forEach {
                compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, it))
                compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, it))
            }
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun `buttons pressed before a page has been drawn aren't lost`() {
        showOpeningRows()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 5)
        assertSelectedStarts("Movie 5")
        pressBeforeDrawing(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelectedStarts("Movie 7")
        // There and back, and there again.
        pressBeforeDrawing(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelectedStarts("Movie 5")
        pressBeforeDrawing(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelectedStarts("Movie 12")
    }

    @Test
    fun `OK pressed before a page has been drawn opens what's on the page`() {
        showOpeningRows()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, home!!.dock.size - 1)
        pressBeforeDrawing(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)
        assertSelected(home!!.others.first().label)
        assertEquals(listOf("open ${home!!.others.first().label}"), did)
    }

    @Test
    fun `a page is ready by the time it's opened, and can't be reached until then`() {
        showOpeningRows()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 5)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Movie 5")
        assertFalse(hasCard("Movie 6"))
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT))
        }
        // One frame, for what a screen reader sees to change.
        compose.mainClock.advanceTimeByFrame()
        assertSelectedStarts("Movie 6")
        assertTrue(hasCard("Movie 12"))
        compose.mainClock.autoAdvance = true
        compose.press(KeyEvent.KEYCODE_BACK)
        // Right of the top bar is where the page waits.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 9)
        compose.onNodeWithContentDescription("Settings").assertIsFocused()
    }

    @Test
    fun `opening a page that's ready, or closing it, draws none of the tiles again`() {
        var drawn = 0
        val counted = object : tv.tellypad.ui.AppArtLoader(compose.activity) {
            override fun cached(packageName: String): tv.tellypad.ui.AppArt? {
                drawn++
                return null
            }
            override suspend fun load(packageName: String): tv.tellypad.ui.AppArt? = null
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides counted, LocalArt provides pictures) {
                    HomeScreen(HomeState(partWatched, home!!), null, "20:14", actions, openingRows = true)
                }
            }
        }
        compose.waitForIdle()
        while (compose.onAllNodes(androidx.compose.ui.test.isFocused() and androidx.compose.ui.test.hasContentDescription("YouTube")).fetchSemanticsNodes().isEmpty()) {
            compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, home!!.dock.size - 1)
        assertTrue(drawn > home!!.dock.size)
        drawn = 0
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelected(home!!.others.first().label)
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelected(home!!.dock.last().label)
        assertEquals(0, drawn)
    }

    @Test
    fun `a page isn't drawn until Home has finished scrolling to its row`() {
        val drawn = mutableSetOf<String>()
        val noted = object : tv.tellypad.ui.AppArtLoader(compose.activity) {
            override fun cached(packageName: String): tv.tellypad.ui.AppArt? {
                drawn += packageName
                return null
            }
            override suspend fun load(packageName: String): tv.tellypad.ui.AppArt? = null
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides noted, LocalArt provides pictures) {
                    HomeScreen(HomeState(partWatched, home!!, searchesTitles = true), null, "20:14", actions, openingRows = true)
                }
            }
        }
        compose.waitForIdle()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        val onPage = home!!.others.first().packageName
        assertFalse(onPage in drawn)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN))
        }
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        assertSelected("YouTube")
        assertFalse(onPage in drawn)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue(onPage in drawn)
    }

    @Test
    fun `the chevrons work by touch`() {
        showOpeningRows()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithContentDescription("More, Movies").performClick()
        compose.waitForIdle()
        assertSelectedStarts("Movie 6")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertSelectedStarts("Movie 5")
    }

    @Test
    fun `the Home button closes a page and goes to the top`() {
        showOpeningRows()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 6)
        assertSelectedStarts("Movie 6")
        homePresses++
        compose.waitForIdle()
        assertSelectedStarts("An Office of Spies")
        assertFalse(hasCard("Movie 12"))
        compose.onNodeWithText("20:14").assertIsDisplayed()
    }

    @Test
    fun `turning the setting on or off while Home is showing changes how much is in a row`() {
        openingRows = false
        showOpeningRows()
        val seeAll = compose.onNodeWithContentDescription("See all, Watch later, Movies")
        // Off-screen cards at the end of a scrolling row are composed lazily when scrolled into view.
        seeAll.assertDoesNotExist()
        openingRows = true
        compose.waitForIdle()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 6)
        assertSelectedStarts("Movie 6")
        assertTrue(hasCard("Movie 12"))
        // What was selected on the page is in the row now.
        openingRows = false
        compose.waitForIdle()
        assertSelectedStarts("Movie 6")
        assertFalse(hasCard("Movie 12"))
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 5)
        compose.waitForIdle()
        seeAll.assertExists()
        compose.press(KeyEvent.KEYCODE_BACK)
        assertSelectedStarts("An Office of Spies")

        openingRows = true
        compose.waitForIdle()
        assertFalse(hasCard("Movie 12"))
    }

    @Test
    fun `something stays selected as things go from a page, which closes when the row has room for them`() {
        showOpeningRows()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 6)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 3)
        assertSelectedStarts("Clip 9")
        savedClips = 8
        compose.waitForIdle()
        assertSelectedStarts("Clip 8")
        savedClips = 6
        compose.waitForIdle()
        assertSelectedStarts("Clip")
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        compose.onNodeWithText("Shows").assertIsDisplayed()
    }

    @Test
    fun `with rows that open, the top bar is all on the screen from the first row up`() {
        showOpeningRows()
        val place = with(compose.density) { 27.dp.toPx() }
        fun assertTopBarInPlace() = assertEquals(place, compose.onNodeWithContentDescription("Voice search").fetchSemanticsNode().positionInRoot.y, 1f)
        assertTopBarInPlace()
        compose.captureNow("home-open-rows-top")

        // Back from a page, and up.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 6)
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        assertTopBarInPlace()
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT, 5)

        // Without waiting for it to scroll to the first row.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.mainClock.autoAdvance = false
        repeat(2) {
            compose.runOnUiThread {
                compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
                compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP))
            }
            compose.mainClock.advanceTimeBy(50)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Voice search").assertIsFocused()
        assertTopBarInPlace()
    }

    @Test
    fun `Up and Down stop at a row that doesn't reach as far across`() {
        watching = partWatched
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(HomeState(watching, home!!, searchesTitles = true), null, "20:14", actions)
                }
            }
        }
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 5)
        assertSelectedStarts("One More")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Pick for me, Shows")
        // There's nothing further along it.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelected("Pick for me, Shows")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Pick for me, Movies")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 6)
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        assertSelected("Pick for me, Movies")
    }

    @Test
    fun `going right past the end of the dock opens the rest of the apps on a page`() {
        showOpeningRows()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        assertSelected("YouTube")
        compose.onNodeWithText("Tellypad settings").assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, home!!.dock.size - 1)
        assertSelected(home!!.dock.last().label)
        compose.captureNow("home-dock-end")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelected(home!!.others.first().label)
        compose.onNodeWithText("Tellypad settings").assertIsDisplayed()
        compose.captureNow("home-apps-page")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("open ${home!!.others.first().label}"), did)
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelected(home!!.dock.last().label)
        compose.onNodeWithText("Tellypad settings").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `on a phone the apps stay under the dock, and a tap on a row's chevron opens its page`() {
        showOpeningRows()
        compose.onNodeWithText("Tellypad settings").assertExists()
        compose.onNodeWithText("Tellypad settings").performScrollTo()
        compose.onNodeWithContentDescription("More, Movies").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Movie 12", substring = true).assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertFalse(hasCard("Movie 12"))
        compose.onNodeWithText("Tellypad settings").assertExists()
    }

    @Test
    fun `the settings can be reached past the dock even with every app in it`() {
        home = home!!.copy(others = emptyList(), hidden = emptyList())
        showOpeningRows()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, home!!.dock.size)
        compose.onNodeWithText("Tellypad settings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelected(home!!.dock.last().label)
    }

    @Test
    fun `Shows goes from new episodes to what's saved, then what's coming`() {
        fun update(name: String, kind: tv.tellypad.core.FollowedUpdate.Kind) = tv.tellypad.core.FollowedUpdate(
            tv.tellypad.core.FollowedSeries("tv/$name", name, art = "200", packageName = "Netflix", serviceName = "Netflix"),
            kind,
            tv.tellypad.core.EpisodeInfo(1, 2, "Two", "2026-12-25"),
        )
        val later = (1..12).map { tv.tellypad.core.LaterItem("title:tv/$it", "Saved $it", tmdbId = "tv/$it", art = "${it * 25}", packageName = "Netflix", serviceName = "Netflix") }
        var state by mutableStateOf(
            HomeState(
                emptyList(),
                home!!,
                following = listOf(update("Soon", tv.tellypad.core.FollowedUpdate.Kind.UPCOMING), update("Out", tv.tellypad.core.FollowedUpdate.Kind.NEW)),
                later = later.take(10),
            ),
        )
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        state,
                        null,
                        "20:14",
                        object : HomeActions by actions {
                            override fun openWatchLater(section: tv.tellypad.core.HomeSection) { did += "see-all $section" }
                        },
                        openingRows = false,
                    )
                }
            }
        }
        compose.waitForIdle()
        fun next(title: String) {
            compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
            compose.onNode(androidx.compose.ui.test.isFocused()).assert(androidx.compose.ui.test.hasContentDescription(title, substring = true))
        }
        assertSelected("Pick for me, Shows")
        next("Out")
        (1..10).forEach { next("Saved $it, Netflix, Watch later") }
        next("Soon")

        state = state.copy(later = later)
        compose.waitForIdle()
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelected("See all, Watch later, Shows")
        compose.captureNow("home-see-all")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("see-all SHOWS"), did)
        compose.onNodeWithContentDescription("Saved 11", substring = true).assertDoesNotExist()
    }

    @Test
    fun `scrolling rows also move the selected row to the top of the screen`() {
        openingRows = false
        showOpeningRows()
        val firstRowTop = compose.onNodeWithText("Continue watching").fetchSemanticsNode().boundsInRoot.top
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        val secondRowTop = compose.onNodeWithText("Videos").fetchSemanticsNode().boundsInRoot.top
        org.junit.Assert.assertTrue(
            "Expected Videos heading near the top of the screen when selected (secondRowTop=$secondRowTop, firstRowTop=$firstRowTop)",
            secondRowTop < firstRowTop,
        )
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `dragging past a row end on a phone opens its full page when Show more items is Full page`() {
        openingRows = true
        showOpeningRows()
        // On a phone, Full page shows only whole cards that fit alongside the chevron, so the chevron is visible.
        compose.onNodeWithContentDescription("More, Continue watching").assertIsDisplayed()
        compose.onNodeWithContentDescription("One More", substring = true).assertDoesNotExist()
        compose.captureNow("phone-home-open-rows")
        // Swiping left on Continue watching opens its full page with the 6th card ("One More").
        compose.onNodeWithContentDescription("Cartoon Dogs", substring = true).performTouchInput {
            swipeLeft(startX = right, endX = left - 400f)
        }
        compose.waitForIdle()
        assertTrue(hasCard("One More"))
        // Swiping left on the full page stays on it; swiping left-to-right returns to Home without opening the card.
        compose.onNodeWithContentDescription("One More", substring = true).performTouchInput {
            swipeLeft(startX = right, endX = left - 200f)
        }
        compose.waitForIdle()
        assertTrue(hasCard("One More"))
        compose.onNodeWithContentDescription("One More", substring = true).performTouchInput {
            swipeRight(startX = left, endX = right + 400f)
        }
        compose.waitForIdle()
        assertFalse(hasCard("One More"))
        assertEquals(emptyList<String>(), did)
        // Dragging past the end again still opens the page.
        compose.onNodeWithContentDescription("Cartoon Dogs", substring = true).performTouchInput {
            swipeLeft(startX = right, endX = left - 400f)
        }
        compose.waitForIdle()
        assertTrue(hasCard("One More"))
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `dragging past a row end on a phone stays in the row when Show more items is Scroll row`() {
        openingRows = false
        showOpeningRows()
        compose.onNodeWithContentDescription("One More", substring = true).performTouchInput {
            swipeLeft(startX = right, endX = left - 400f)
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test
    fun `going back from a row page returns to Home immediately without recomposing Home tiles`() {
        var cachedReads = 0
        val countingArt = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
            override fun cached(packageName: String): AppArt? {
                cachedReads++
                return art.cached(packageName)
            }
            override suspend fun load(packageName: String): AppArt? = art.load(packageName)
        }
        val saved = (1..12).map {
            tv.tellypad.core.LaterItem("title:movie/$it", "Movie $it", tmdbId = "movie/$it", art = "${it * 25}", packageName = "Netflix", serviceName = "Netflix")
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides countingArt, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(partWatched, home!!, searchesTitles = true, later = saved),
                        null,
                        "20:14",
                        actions,
                        homePresses,
                        openingRows = true,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 5)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Movie 5")
        val beforeOpen = cachedReads

        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelectedStarts("Movie 6")
        assertTrue(hasCard("Movie 12"))

        // Closing the page uncovers Home in one frame without recomposing Home's tiles.
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
        compose.mainClock.advanceTimeByFrame()
        assertSelectedStarts("Movie 5")
        assertFalse(hasCard("Movie 12"))
        compose.onNodeWithContentDescription("Movie 5", substring = true).assertIsDisplayed()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("Opening and closing a row page should not recompose Home tiles", beforeOpen, cachedReads)
    }

    @Test
    fun `saving an item to Watch later from a row page keeps focus on the next item on the page`() {
        var extra by mutableStateOf(
            (1..4).map { WatchItem("Netflix", "Extra $it", 5, 60, 4L - it).minutes() },
        )
        var later by mutableStateOf(emptyList<tv.tellypad.core.LaterItem>())
        val watchLaterActions = object : HomeActions by actions {
            override fun watchLater(item: tv.tellypad.core.LaterItem) {
                later = listOf(item) + later
                extra = extra.filterNot { tv.tellypad.core.WatchLater.key(it) == item.key }
            }
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(partWatched + extra, home!!, later = later),
                        null,
                        "20:14",
                        watchLaterActions,
                        openingRows = true,
                    )
                }
            }
        }
        compose.waitForIdle()
        // Open Continue watching's full page (6 items in row, Extra 1..4 on page).
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 6)
        assertSelectedStarts("Extra 1")

        // Long-press OK on Extra 1 and pick Watch later, removing it from Continue watching.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertExists().performClick()
        compose.waitForIdle()

        // Focus stays on the full page (Extra 2, which took Extra 1's place), never lost behind the page.
        assertSelectedStarts("Extra 2")
        compose.onNodeWithContentDescription("Extra 2", substring = true).assertIsDisplayed()
    }

    @Test
    fun `Watch later Hold OK offers Move to profile when multiple profiles exist`() {
        val alex = tv.tellypad.core.UserProfile(id = "alex", name = "Alex", colorIndex = 0)
        val sam = tv.tellypad.core.UserProfile(id = "sam", name = "Sam", colorIndex = 1)
        val dune = tv.tellypad.core.LaterItem("title:movie/1", "Dune", tmdbId = "movie/1", art = "30", packageName = "Netflix", serviceName = "Netflix")
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!, later = listOf(dune)),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun moveLaterToProfile(item: tv.tellypad.core.LaterItem, profile: tv.tellypad.core.UserProfile) {
                                did += "move-later:${item.title}:${profile.id}"
                            }
                        },
                        userProfiles = listOf(alex, sam),
                        activeUserProfile = alex,
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Past Pick for me.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Remove from Watch later").assertIsFocused()
        compose.onNodeWithText("Move to profile").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Move to profile").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Move to profile").assertIsDisplayed()
        compose.onNodeWithText("Sam").assertIsFocused()
        compose.captureNow("home-watch-later-move-profile")
        // Back returns to LaterMenu.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Remove from Watch later").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Move to profile").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Sam").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("move-later:Dune:sam"), did)
    }

    @Test
    fun `Hide when scrolled past hides horizontal row cards only after they scroll completely off screen`() {
        val channel = tv.tellypad.core.FollowedYouTubeChannel("UC1234567890123456789012", "Tech Talk")
        val allUploads = (1..12).map { i ->
            tv.tellypad.core.FollowedYouTubeUpdate(
                channel = channel,
                video = tv.tellypad.core.YouTubeChannelVideo("vid00000%03d".format(i), "Video $i", 2_000L - i),
            )
        }
        val hiddenIds = mutableListOf<String>()
        val unhiddenIds = mutableListOf<String>()
        val deferredFlags = mutableListOf<Boolean>()
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!, youtubeUpdates = allUploads),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun hideVideos(
                                videoIds: Collection<String>,
                                recommendations: Collection<tv.tellypad.core.RecommendedTitle>,
                                deferInView: Boolean,
                            ) {
                                hiddenIds += videoIds
                                deferredFlags += deferInView
                            }

                            override fun unhideYouTubeVideo(videoId: String) {
                                unhiddenIds += videoId
                            }
                        },
                        openingRows = false,
                        hideScrolledMode = tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Moving right while Video 1 is still visible on screen hides nothing.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelectedStarts("Video 1")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelectedStarts("Video 2")
        assertEquals(emptyList<String>(), hiddenIds)

        // Continuing right until Video 1 scrolls completely off the left edge hides it (deferred in view).
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 6)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Video 8")
        assertTrue("Expected Video 1 to be hidden once scrolled off screen, got $hiddenIds", "vid00000001" in hiddenIds)
        assertTrue("Expected Video 8 (visible) not to be hidden, got $hiddenIds", "vid00000008" !in hiddenIds)
        assertTrue(deferredFlags.all { it })

        // Scrolling back left keeps the marked cards reachable while showing them desaturated, dimmed, and badged.
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT, 7)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Video 1")
        assertTrue(
            "Expected pending-hide trash badge on marked card",
            compose.onAllNodesWithTag("pending-hide-badge", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
        )
        compose.captureNow("home-scrolled-off-dimmed")

        // Holding OK on a marked card offers Unhide instead of Hide and restores it when selected.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        compose.onNodeWithText("Unhide").assertExists()
        compose.onNodeWithText("Hide").assertDoesNotExist()
        compose.onNodeWithText("Unhide").performClick()
        compose.waitForIdle()
        assertEquals(listOf("vid00000001"), unhiddenIds)
        assertEquals(0, compose.onAllNodesWithTag("pending-hide-badge", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `toggling Watch later in When you leave mode keeps card in place, toggles bookmark, and skips scroll-hide`() {
        val channel = tv.tellypad.core.FollowedYouTubeChannel("UC1234567890123456789012", "Tech Talk")
        val allUploads = (1..10).map { i ->
            tv.tellypad.core.FollowedYouTubeUpdate(
                channel = channel,
                video = tv.tellypad.core.YouTubeChannelVideo("vid00000%03d".format(i), "Video $i", 2_000L - i),
            )
        }
        var laterKeys by mutableStateOf(emptySet<String>())
        val hiddenIds = mutableListOf<String>()
        val deferredWatchLaterFlags = mutableListOf<Boolean>()
        var flushedCount = 0
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!, youtubeUpdates = allUploads, laterKeys = laterKeys),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun watchLater(item: tv.tellypad.core.LaterItem, deferInView: Boolean) {
                                deferredWatchLaterFlags += deferInView
                                laterKeys = laterKeys + item.key
                            }

                            override fun removeFromWatchLater(item: tv.tellypad.core.LaterItem, deferInView: Boolean) {
                                deferredWatchLaterFlags += deferInView
                                laterKeys = laterKeys - item.key
                            }

                            override fun hideVideos(
                                videoIds: Collection<String>,
                                recommendations: Collection<tv.tellypad.core.RecommendedTitle>,
                                deferInView: Boolean,
                            ) {
                                hiddenIds += videoIds
                            }

                            override fun flushScrolledHides(includeWatched: Boolean) {
                                flushedCount++
                            }
                        },
                        openingRows = false,
                        hideScrolledMode = tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Focus Video 1 and toggle Watch later on via Hold OK.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelectedStarts("Video 1")
        assertEquals(0, compose.onAllNodesWithTag("watch-later-badge", useUnmergedTree = true).fetchSemanticsNodes().size)

        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        compose.onNodeWithText("Watch later").performClick()
        compose.waitForIdle()

        // Card stays focused in place, bookmark icon appears, deferInView was true, and closing menu did not flush.
        assertSelectedStarts("Video 1")
        assertEquals(listOf(true), deferredWatchLaterFlags)
        assertEquals(0, flushedCount)
        assertEquals(1, compose.onAllNodesWithTag("watch-later-badge", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.captureNow("home-watch-later-toggled-in-place")

        // Scrolling past Video 1 and Video 2 does NOT hide Video 1 because it's saved, while Video 2 is hidden.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 8)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Video 9")
        assertTrue("Expected saved Video 1 not to be hidden, got $hiddenIds", "vid00000001" !in hiddenIds)
        assertTrue("Expected unsaved Video 2 to be hidden, got $hiddenIds", "vid00000002" in hiddenIds)

        // Scrolling back to Video 1 and toggling Watch later off keeps it in place and clears the bookmark icon.
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT, 8)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Video 1")
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        compose.onNodeWithText("Remove from Watch later").assertExists()
        compose.onNodeWithText("Remove from Watch later").performClick()
        compose.waitForIdle()
        assertSelectedStarts("Video 1")
        assertEquals(listOf(true, true), deferredWatchLaterFlags)
        assertEquals(0, compose.onAllNodesWithTag("watch-later-badge", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `Hide when scrolled past hides Home row on page open and page rows only once scrolled off top`() {
        val channel = tv.tellypad.core.FollowedYouTubeChannel("UC1234567890123456789012", "Tech Talk")
        // 5 uploads on Home's row (after Pick, AT_ONCE = 6) + 30 uploads on the Videos page (5 rows of 6).
        val allUploads = (1..35).map { i ->
            tv.tellypad.core.FollowedYouTubeUpdate(
                channel = channel,
                video = tv.tellypad.core.YouTubeChannelVideo("vid00000%03d".format(i), "Video $i", 2_000L - i),
            )
        }
        var uploads by mutableStateOf(allUploads)
        val hiddenIds = mutableListOf<String>()
        var deferredHidden = emptySet<String>()
        var flushed = false
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!, youtubeUpdates = uploads),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun hideVideos(
                                videoIds: Collection<String>,
                                recommendations: Collection<tv.tellypad.core.RecommendedTitle>,
                                deferInView: Boolean,
                            ) {
                                hiddenIds += videoIds
                                if (deferInView) {
                                    deferredHidden = deferredHidden + videoIds
                                } else {
                                    uploads = uploads.filterNot { it.video.id in videoIds }
                                }
                            }

                            override fun flushScrolledHides(includeWatched: Boolean) {
                                flushed = true
                                if (deferredHidden.isNotEmpty()) {
                                    uploads = uploads.filterNot { it.video.id in deferredHidden }
                                    deferredHidden = emptySet()
                                }
                            }
                        },
                        openingRows = true,
                        hideScrolledMode = tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Moving right across Home's Videos row hides nothing until paging to the full page.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 5)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Video 5")
        assertEquals(emptyList<String>(), hiddenIds)

        // Paging from Home to the Videos page hides Home's row (Video 1..5) and lands on Video 6 without skipping.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        assertSelectedStarts("Video 6")
        assertEquals((1..5).map { "vid00000%03d".format(it) }, hiddenIds)

        // Moving down one row while row 0 (Video 6..11) is still visible does NOT hide row 0.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        assertSelectedStarts("Video 12")
        assertEquals((1..5).map { "vid00000%03d".format(it) }, hiddenIds)

        // Scrolling down further until row 0 (Video 6..11) scrolls completely off the top hides row 0.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Video 30")
        assertEquals((1..11).map { "vid00000%03d".format(it) }, hiddenIds.take(11))
        assertTrue("Expected row 4 (Video 30) not to be hidden", "vid00000030" !in hiddenIds)

        // Closing the page flushes deferred hides.
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.waitForIdle()
        assertTrue(flushed)
    }

    @Test
    fun `Hide when scrolled past also hides recommended movies when paging from Home and scrolling off top`() {
        val allMovies = (1..35).map { i ->
            tv.tellypad.core.RecommendedTitle(
                key = "rec/tmdb/movie/$i",
                title = "Movie $i",
                packageName = "com.netflix.ninja",
                serviceName = "Netflix",
                tmdbId = "movie/$i",
            )
        }
        var recs by mutableStateOf(allMovies)
        val hiddenKeys = mutableListOf<String>()
        var homePresses by mutableIntStateOf(0)
        var flushed = false
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!),
                        audio = null,
                        time = "20:14",
                        homePresses = homePresses,
                        actions = object : HomeActions by actions {
                            override fun hideVideos(
                                videoIds: Collection<String>,
                                recommendations: Collection<tv.tellypad.core.RecommendedTitle>,
                                deferInView: Boolean,
                            ) {
                                val keys = recommendations.map { it.key }
                                hiddenKeys += keys
                                if (!deferInView) {
                                    recs = recs.filterNot { it.key in keys }
                                }
                            }

                            override fun flushScrolledHides(includeWatched: Boolean) {
                                flushed = true
                            }
                        },
                        recommendations = recs,
                        openingRows = true,
                        hideScrolledMode = tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Moving right across Home's Movies row hides nothing; paging to the Movies page hides Movie 1..5.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 5)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Movie 5")
        assertEquals(emptyList<String>(), hiddenKeys)

        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        assertSelectedStarts("Movie 6")
        assertEquals((1..5).map { "rec/tmdb/movie/$it" }, hiddenKeys)

        // Pressing Down once keeps row 0 visible and hides nothing.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        assertSelectedStarts("Movie 12")
        assertEquals((1..5).map { "rec/tmdb/movie/$it" }, hiddenKeys)

        // Scrolling down until row 0 scrolls completely off the top hides Movie 6..11.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Movie 30")
        assertEquals((1..11).map { "rec/tmdb/movie/$it" }, hiddenKeys.take(11))

        // Pressing Home closes the page and flushes deferred hides.
        homePresses++
        compose.waitForIdle()
        assertTrue(flushed)
    }

    @Test
    fun `closing Other page after hiding all Home cards restores focus to a surviving Home card`() {
        val allOther = (1..10).map { i ->
            tv.tellypad.core.RecommendedTitle(
                key = "rec/shared/other/com.example.app/$i",
                title = "Other $i",
                packageName = "com.example.app",
                serviceName = "Example",
            )
        }
        var recs by mutableStateOf(allOther)
        val hiddenKeys = mutableListOf<String>()
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun hideVideos(
                                videoIds: Collection<String>,
                                recommendations: Collection<tv.tellypad.core.RecommendedTitle>,
                                deferInView: Boolean,
                            ) {
                                val keys = recommendations.map { it.key }
                                hiddenKeys += keys
                                if (!deferInView) recs = recs.filterNot { it.key in keys }
                            }
                        },
                        recommendations = recs,
                        openingRows = true,
                        hideScrolledMode = tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Other has no Pick card, so its Home row is 6 recommendations (Other 1..6).
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 5)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Other 6")

        // Paging to Other page hides all 6 Home cards and lands on Other 7.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        assertSelectedStarts("Other 7")
        assertEquals((1..6).map { "rec/shared/other/com.example.app/$it" }, hiddenKeys)

        // Pressing Back closes the page and restores focus to a surviving Home card without crashing.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        assertSelectedStarts("Other 10")
    }

    @Test
    fun `Hide when scrolled past Right away removes scrolled-off page items immediately and keeps tail columns aligned`() {
        val channel = tv.tellypad.core.FollowedYouTubeChannel("UC1234567890123456789012", "Tech Talk")
        // 5 uploads on Home's row (after Pick) + 2 uploads on row 0 of the Videos page.
        val allUploads = (1..7).map { i ->
            tv.tellypad.core.FollowedYouTubeUpdate(
                channel = channel,
                video = tv.tellypad.core.YouTubeChannelVideo("vid00000%03d".format(i), "Video $i", 2_000L - i),
            )
        }
        val savedClip = tv.tellypad.core.WatchLater.from(
            tv.tellypad.core.YouTubeVideo("savedclip01", "Saved Clip", "Channel", null),
        )
        // Row 0 on Videos page: [Video 6, Video 7, Saved Clip, Rec 1, Rec 2, Rec 3]
        // Row 1: [Rec 4..9], Row 2: [Rec 10..15], Row 3: [Rec 16..21], Row 4: [Rec 22..27], Row 5: [Rec 28..33]
        val allRecs = (1..33).map { i ->
            tv.tellypad.core.RecommendedTitle(
                key = "rec/yt/$i",
                title = "Rec $i",
                packageName = "com.google.android.youtube.tv",
                serviceName = "YouTube",
            )
        }
        var uploads by mutableStateOf(allUploads)
        var recs by mutableStateOf(allRecs)
        val hiddenVideoIds = mutableListOf<String>()
        val hiddenRecKeys = mutableListOf<String>()
        val deferredFlags = mutableListOf<Boolean>()
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!, youtubeUpdates = uploads, later = listOf(savedClip)),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun hideVideos(
                                videoIds: Collection<String>,
                                recommendations: Collection<tv.tellypad.core.RecommendedTitle>,
                                deferInView: Boolean,
                            ) {
                                deferredFlags += deferInView
                                hiddenVideoIds += videoIds
                                val recKeys = recommendations.map { it.key }
                                hiddenRecKeys += recKeys
                                if (!deferInView) {
                                    uploads = uploads.filterNot { it.video.id in videoIds }
                                    recs = recs.filterNot { it.key in recKeys }
                                }
                            }
                        },
                        recommendations = recs,
                        openingRows = true,
                        hideScrolledMode = tv.tellypad.core.HideScrolledMode.RIGHT_AWAY,
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 5)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Video 5")

        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.waitForIdle()
        assertSelectedStarts("Video 6")

        // Scroll down four rows so row 0 scrolls fully off the top.
        repeat(4) {
            compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
        }
        assertSelectedStarts("Rec 22")
        assertEquals((1..7).map { "vid00000%03d".format(it) }, hiddenVideoIds)
        assertEquals((1..3).map { "rec/yt/$it" }, hiddenRecKeys)
        assertTrue("Right away mode must pass deferInView = false", deferredFlags.all { !it })

        // Because Saved Clip stays in a sparse row above, Rec 22's column is preserved: Up lands on Rec 16.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertSelectedStarts("Rec 16")
    }

    @Test
    fun `Hide when scrolled past Right away removes scroll-row videos immediately once off the left edge`() {
        val channel = tv.tellypad.core.FollowedYouTubeChannel("UC1234567890123456789012", "Tech Talk")
        val allUploads = (1..12).map { i ->
            tv.tellypad.core.FollowedYouTubeUpdate(
                channel = channel,
                video = tv.tellypad.core.YouTubeChannelVideo("vid00000%03d".format(i), "Video $i", 1_000L - i),
            )
        }
        var uploads by mutableStateOf(allUploads)
        val hiddenIds = mutableListOf<String>()
        val deferredFlags = mutableListOf<Boolean>()
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!, youtubeUpdates = uploads),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun hideVideos(
                                videoIds: Collection<String>,
                                recommendations: Collection<tv.tellypad.core.RecommendedTitle>,
                                deferInView: Boolean,
                            ) {
                                deferredFlags += deferInView
                                hiddenIds += videoIds
                                if (!deferInView) {
                                    uploads = uploads.filterNot { it.video.id in videoIds }
                                }
                            }
                        },
                        openingRows = false,
                        hideScrolledMode = tv.tellypad.core.HideScrolledMode.RIGHT_AWAY,
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 8)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertSelectedStarts("Video 8")
        assertTrue("Expected Video 1 to be hidden off the left edge, got $hiddenIds", "vid00000001" in hiddenIds)
        assertFalse("Focused Video 8 must stay visible", "vid00000008" in hiddenIds)
        assertTrue("Right away mode must pass deferInView = false", deferredFlags.all { !it })
    }

    @Test
    fun `Finished uploads and Watch later items show white check-mark badge on dark pill`() {
        val channel = tv.tellypad.core.FollowedYouTubeChannel("UC1234567890123456789012", "Tech Talk")
        val finishedUpload = tv.tellypad.core.FollowedYouTubeUpdate(
            channel = channel,
            video = tv.tellypad.core.YouTubeChannelVideo("vid00000001", "Finished Video", 3_000L),
        )
        val unwatchedUpload = tv.tellypad.core.FollowedYouTubeUpdate(
            channel = channel,
            video = tv.tellypad.core.YouTubeChannelVideo("vid00000002", "Unwatched Video", 2_000L),
        )
        val finishedLater = tv.tellypad.core.LaterItem(
            key = "yt:vid00000003",
            title = "Finished Saved",
            savedAt = 1_500L,
            youTubeId = "vid00000003",
        )
        val unwatchedLater = tv.tellypad.core.LaterItem(
            key = "yt:vid00000004",
            title = "Unwatched Saved",
            savedAt = 1_000L,
            youTubeId = "vid00000004",
        )
        val finishedItems = listOf(
            WatchItem("com.google.android.youtube.tv", "Finished Video", link = "https://www.youtube.com/watch?v=vid00000001"),
            WatchItem("com.google.android.youtube.tv", "Finished Saved", link = "https://www.youtube.com/watch?v=vid00000003"),
        )
        val opened = mutableListOf<String>()
        val uploads = listOf(finishedUpload, unwatchedUpload)
        val later = listOf(finishedLater, unwatchedLater)
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(
                            emptyList(),
                            home!!,
                            youtubeUpdates = uploads,
                            later = later,
                            laterKeys = setOf(finishedLater.key, unwatchedLater.key),
                            watchedUploadIds = tv.tellypad.core.Watching.finishedUploadIds(uploads, finishedItems),
                            watchedLaterKeys = tv.tellypad.core.Watching.finishedLaterKeys(later, finishedItems),
                        ),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun openYouTubeUpload(update: tv.tellypad.core.FollowedYouTubeUpdate) {
                                opened += "upload:${update.video.id}"
                            }

                            override fun openLater(item: tv.tellypad.core.LaterItem, profileId: String?) {
                                opened += "later:${item.key}"
                            }
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        // Both finished cards (kept upload + finished Watch later) show the watched check-mark badge.
        assertEquals(2, compose.onAllNodesWithTag("watched-badge", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.captureNow("home-watched-badges")

        // Drive watched and unwatched cards with D-Pad and OK key events.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelectedStarts("Finished Video")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelectedStarts("Unwatched Video")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelectedStarts("Finished Saved")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelectedStarts("Unwatched Saved")
        assertEquals(listOf("upload:vid00000001", "later:yt:vid00000003"), opened)
    }

    @Test
    fun `Partially scrolled-off card previews pending-trash badge in Immediately mode and clears if scrolled back`() {
        val channel = tv.tellypad.core.FollowedYouTubeChannel("UC1234567890123456789012", "Tech Talk")
        var uploads by mutableStateOf(
            (1..12).map { i ->
                tv.tellypad.core.FollowedYouTubeUpdate(
                    channel = channel,
                    video = tv.tellypad.core.YouTubeChannelVideo("vid00000%03d".format(i), "Video $i", 2_000L - i),
                )
            },
        )
        val hiddenIds = mutableListOf<String>()
        val deferredFlags = mutableListOf<Boolean>()
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!, youtubeUpdates = uploads),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun hideVideos(
                                videoIds: Collection<String>,
                                recommendations: Collection<tv.tellypad.core.RecommendedTitle>,
                                deferInView: Boolean,
                            ) {
                                hiddenIds += videoIds
                                deferredFlags += deferInView
                                if (!deferInView) {
                                    uploads = uploads.filterNot { it.video.id in videoIds }
                                }
                            }
                        },
                        openingRows = false,
                        hideScrolledMode = tv.tellypad.core.HideScrolledMode.RIGHT_AWAY,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Press Right step by step until Video 1 is partially clipped off the left edge (not yet committed).
        var sawPartialPreview = false
        for (step in 1..10) {
            compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
            compose.mainClock.advanceTimeBy(2_000)
            compose.waitForIdle()
            val badgeCount = compose.onAllNodesWithTag("pending-hide-badge", useUnmergedTree = true).fetchSemanticsNodes().size
            if (badgeCount > 0 && hiddenIds.isEmpty()) {
                sawPartialPreview = true
                compose.captureNow("home-scrolled-partial-preview")
                // Scrolling back before it leaves the screen clears the preview without hiding anything.
                compose.press(KeyEvent.KEYCODE_DPAD_LEFT, step)
                compose.mainClock.advanceTimeBy(2_000)
                compose.waitForIdle()
                assertEquals(0, compose.onAllNodesWithTag("pending-hide-badge", useUnmergedTree = true).fetchSemanticsNodes().size)
                assertEquals(emptyList<String>(), hiddenIds)
                break
            }
        }
        assertTrue("Expected pending-trash preview badge while Video 1 was partially off screen", sawPartialPreview)

        // Scrolling all the way past commits and removes Video 1 in Immediately mode.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 8)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertTrue("Expected Video 1 to commit once fully off screen, got $hiddenIds", "vid00000001" in hiddenIds)
        assertTrue("Immediately mode must commit with deferInView = false", deferredFlags.all { !it })
    }

    @Test
    fun `ProfileCycleOverlay captures focus, commits on OK without launching Home tiles, and dismisses on Back`() {
        val alex = tv.tellypad.core.UserProfile("alex", "Alex", 0)
        val sam = tv.tellypad.core.UserProfile("sam", "Sam", 1)
        val kids = tv.tellypad.core.UserProfile("kids", "Kids", 2)
        var cyclingId by mutableStateOf<String?>("sam")
        var committed = 0
        var openedApps = 0
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun open(app: TvApp) {
                                openedApps++
                            }
                        },
                        userProfiles = listOf(alex, sam, kids),
                        activeUserProfile = alex,
                        cyclingProfileId = cyclingId,
                        onCommitProfileCycle = {
                            committed++
                            cyclingId = null
                        },
                        onCancelProfileCycle = { cyclingId = null },
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Switch profile").assertExists()
        compose.onNodeWithText("Sam").assertExists()
        compose.onNodeWithText("Kids").assertExists()
        compose.captureNow("home-profile-cycle-overlay")

        // Pressing arrows and OK interacts with the overlay without launching the underlying Home app.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        assertEquals(1, committed)
        assertEquals(0, openedApps)
        assertEquals(null, cyclingId)

        // Showing the overlay again and pressing Back cancels without committing.
        compose.runOnIdle { cyclingId = "kids" }
        compose.waitForIdle()
        compose.onNodeWithText("Switch profile").assertExists()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        assertEquals(1, committed)
        assertEquals(null, cyclingId)
        compose.onNodeWithText("Switch profile").assertDoesNotExist()
    }

    @Test
    fun `ProfileCycleOverlay dismisses an open menu so it captures focus and scrolls overflowing targets into view`() {
        val profiles = (1..9).map { i ->
            tv.tellypad.core.UserProfile("p$i", "Profile $i", i % 6)
        }
        var cyclingId by mutableStateOf<String?>(null)
        var committed = 0
        var openedApps = 0
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(emptyList(), home!!),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun open(app: TvApp) {
                                openedApps++
                            }
                        },
                        userProfiles = profiles,
                        activeUserProfile = profiles.first(),
                        cyclingProfileId = cyclingId,
                        onCommitProfileCycle = {
                            committed++
                            cyclingId = null
                        },
                        onCancelProfileCycle = { cyclingId = null },
                    )
                }
            }
        }
        compose.waitForIdle()

        // Open a focus-trapping Hold OK menu on the focused app tile.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        compose.onNodeWithText("Move right").assertIsFocused()

        // Trigger profile cycling to an overflowing profile (Profile 9). The menu must dismiss,
        // Profile 9 must scroll into view, and OK must commit the cycle rather than activating the menu.
        compose.runOnIdle { cyclingId = "p9" }
        compose.waitForIdle()
        compose.onNodeWithText("Move right").assertDoesNotExist()
        compose.onNodeWithText("Switch profile").assertIsDisplayed()
        compose.onNodeWithText("Profile 9").assertIsDisplayed()

        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        assertEquals(1, committed)
        assertEquals(0, openedApps)
        assertEquals(null, cyclingId)
    }

    @Test
    fun `Scrolling past a watched card keeps check mark instead of trash badge and commits per setting`() {
        val channel = tv.tellypad.core.FollowedYouTubeChannel("UC1234567890123456789012", "Tech Talk")
        val uploads = (1..10).map { i ->
            tv.tellypad.core.FollowedYouTubeUpdate(
                channel = channel,
                video = tv.tellypad.core.YouTubeChannelVideo("vid00000%03d".format(i), "Video $i", 2_000L - i),
            )
        }
        val hiddenIds = mutableListOf<String>()
        val deferredFlags = mutableListOf<Boolean>()
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides pictures) {
                    HomeScreen(
                        HomeState(
                            emptyList(),
                            home!!,
                            youtubeUpdates = uploads,
                            watchedUploadIds = setOf("vid00000001"),
                        ),
                        audio = null,
                        time = "20:14",
                        actions = object : HomeActions by actions {
                            override fun hideVideos(
                                videoIds: Collection<String>,
                                recommendations: Collection<tv.tellypad.core.RecommendedTitle>,
                                deferInView: Boolean,
                            ) {
                                hiddenIds += videoIds
                                deferredFlags += deferInView
                            }
                        },
                        openingRows = false,
                        hideScrolledMode = tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Scroll past Video 1 (watched) and Video 2 (unwatched) in When you leave mode.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 8)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertTrue("Expected watched Video 1 to commit on scroll-off, got $hiddenIds", "vid00000001" in hiddenIds)
        assertTrue("When you leave mode must commit with deferInView = true", deferredFlags.all { it })

        // Scroll back to Video 1: it still shows the watched check-mark badge, not a stacked trash badge.
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT, 8)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithTag("watched-badge", useUnmergedTree = true).fetchSemanticsNodes().size)
        // Only unwatched scrolled-off cards (not Video 1) carry the pending-hide trash badge.
        val trashCount = compose.onAllNodesWithTag("pending-hide-badge", useUnmergedTree = true).fetchSemanticsNodes().size
        val unwatchedHiddenCount = hiddenIds.distinct().count { it != "vid00000001" }
        assertEquals(unwatchedHiddenCount, trashCount)
    }

    @Test
    fun `scrolling rows compose and load artwork lazily as the user navigates right`() {
        val loadedUrls = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val trackingArt = object : tv.tellypad.data.ArtLoader(ApplicationProvider.getApplicationContext()) {
            override suspend fun load(address: String): androidx.compose.ui.graphics.ImageBitmap? {
                loadedUrls += address
                return null
            }
        }
        val items = (1..20).map { i ->
            WatchItem(
                packageName = "com.netflix.ninja",
                title = "Episode %02d".format(i),
                art = "https://example.com/ep-$i.jpg",
                at = 2_000L - i,
            )
        }
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalAppArt provides art, LocalArt provides trackingArt) {
                    HomeScreen(
                        HomeState(items, home!!),
                        audio = null,
                        time = "20:14",
                        actions = actions,
                        openingRows = false,
                    )
                }
            }
        }
        compose.waitForIdle()

        // First visible card is composed and requested, plus one extra row's worth of thumbnails
        // (e.g. Episode 07) are preloaded ahead; far off-screen Episode 20 is neither composed nor loaded.
        assertSelectedStarts("Episode 01")
        assertTrue("https://example.com/ep-1.jpg" in loadedUrls)
        assertTrue("Expected first off-screen lookahead thumbnail to be preloaded", "https://example.com/ep-7.jpg" in loadedUrls)
        assertFalse(hasCard("Episode 20"))
        assertFalse("https://example.com/ep-20.jpg" in loadedUrls)

        // Navigating right with the D-Pad brings Episode 20 into view and loads its art.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 19)
        compose.waitForIdle()
        assertSelectedStarts("Episode 20")
        assertTrue("https://example.com/ep-20.jpg" in loadedUrls)
        assertFalse(hasCard("Episode 01"))

        // Pressing Up to the top bar, moving to Search, and pressing Down returns cleanly to a composed card in the row.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.waitForIdle()
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT, 5)
        compose.waitForIdle()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        assertSelectedStarts("Episode ")

        // Pressing Back resets the row and restores focus cleanly to Episode 01.
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
        assertSelectedStarts("Episode 01")
    }
}
