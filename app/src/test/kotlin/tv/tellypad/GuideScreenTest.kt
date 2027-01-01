package tv.tellypad

import android.graphics.Color
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.core.ChannelArrangement
import tv.tellypad.core.ChannelChoices
import tv.tellypad.core.Guide
import tv.tellypad.core.GuideChannel
import tv.tellypad.core.GuideFilter
import tv.tellypad.core.GuideProgram
import tv.tellypad.core.LiveChannel
import tv.tellypad.core.OrderedChannels
import tv.tellypad.core.ProgramKind
import tv.tellypad.core.Reminder
import tv.tellypad.core.Reminders
import tv.tellypad.core.Services
import tv.tellypad.core.UkGuide
import tv.tellypad.core.Listings
import tv.tellypad.data.ArtLoader
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.AppArt
import tv.tellypad.ui.AppArtLoader
import tv.tellypad.ui.GuideActions
import tv.tellypad.ui.GuideLoading
import tv.tellypad.ui.GuideMessage
import tv.tellypad.ui.GuideScreen
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.LocalShimmerEnabled
import tv.tellypad.ui.MenuItem
import tv.tellypad.ui.ReminderAccessMenu
import tv.tellypad.ui.TellypadTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuideScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val min = 60_000L

    /** 20:00, on a day that starts at zero. */
    private val eight = 20 * 60 * min

    private fun program(title: String, from: Int, until: Int, description: String? = null, art: String? = null) =
        GuideProgram(title, eight + from * min, eight + until * min, description, art)

    private fun channel(id: Long, number: String?, name: String, app: String?, vararg programs: GuideProgram) =
        GuideChannel(LiveChannel(id, number, name, app), programs.toList())

    private val lineup = listOf(
        channel(
            1, "101", "BBC One", "tuner",
            program("The Harbour", 0, 30, "Nell finds the missing boat, and someone who'd rather she hadn't. The storm closes the only road out of town.", art = "210"),
            program("Kitchen Rivals", 30, 90),
            program("News at Ten", 90, 150),
        ),
        channel(2, "102", "BBC Two", "tuner", program("Gardens of the North", -30, 60), program("Quiz Hour", 60, 120)),
        channel(3, "103", "ITV1", "tuner", program("Coast Road", 0, 60), program("The Long Shift", 60, 120)),
        channel(4, "104", "Channel 4", "tuner", program("Sold in a Day", -15, 45), program("Grand Sheds", 45, 105)),
        channel(5, "105", "5", "tuner"),
        channel(6, "200", "Pluto Sci-Fi", "pluto", program("Star Harbor", -45, 15), program("Moonbase", 15, 75), program("Rocket Repair", 75, 135)),
        channel(7, null, "ABC 7", "newyork", program("Morning Show", 0, 120)),
        channel(8, "301", "Movies", "pluto", program("The Last Ferry", -60, 60)),
        channel(9, "302", "Movies 2", "pluto", program("Two Trains", -60, 60)),
    )

    private var channels by mutableStateOf(lineup)
    private var now by mutableLongStateOf(eight + 14 * min)
    private var cameUpAt by mutableLongStateOf(eight + 14 * min)
    private var choices by mutableStateOf(ChannelChoices())
    private var loading by mutableStateOf(true)
    private var full = false
    private var canFollow = false
    private var reminders by mutableStateOf(emptyList<Reminder>())
    private var filter by mutableStateOf(GuideFilter.ALL)
    private val did = mutableListOf<String>()
    private var watched: String? = null

    private val actions = object : GuideActions {
        override fun watch(channel: LiveChannel, title: String?) {
            did += "watch ${channel.name}"
            watched = title
        }
        override fun setFavorite(channel: GuideChannel, favorite: Boolean) {
            choices = choices.copy(favorites = (choices.favorites - channel.key) + listOf(channel.key).filter { favorite })
            channels = Guide.arrange(lineup, choices)
        }
        override suspend fun move(channel: GuideChannel, beside: GuideChannel, after: Boolean): Boolean {
            if (full) return false
            choices = Guide.move(choices, lineup, channel.key, beside.key, after)
            channels = Guide.arrange(lineup, choices)
            return true
        }
        override fun hide(channel: GuideChannel) { channels = channels - channel }
        override fun showHidden() { channels = lineup }
        override fun filter(filter: GuideFilter) {
            did += "filter $filter"
            this@GuideScreenTest.filter = filter
            channels = Guide.filter(lineup, ChannelArrangement(choices), filter, cameUpAt)
        }
        override fun follow(program: GuideProgram) { did += "follow ${program.showName}" }
        override fun remind(channel: GuideChannel, program: GuideProgram) { reminders = Reminders.set(reminders, Reminders.of(channel, program)) }
        override fun cancelReminder(channel: GuideChannel, program: GuideProgram) { reminders = Reminders.cancel(reminders, channel.key, program.startMillis) }
    }

    private val pictures = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
        override suspend fun load(address: String) =
            createBitmap(320, 180).apply { eraseColor(Color.HSVToColor(floatArrayOf(address.toFloat(), 0.6f, 0.6f))) }.asImageBitmap()

        // As on a TV, some have one and some don't, in any shape.
        override suspend fun loadLogo(channelId: Long) = when (channelId) {
            1L, 4L -> logo(96, 54, channelId)
            2L, 6L -> logo(80, 80, channelId)
            else -> null
        }

        private fun logo(width: Int, height: Int, hue: Long) =
            createBitmap(width, height).apply { eraseColor(Color.HSVToColor(floatArrayOf(hue * 50f, 0.5f, 0.8f))) }.asImageBitmap()
    }

    private var installed by mutableStateOf(setOf<String>())
    private val asked = mutableListOf<String>()

    private val appPictures = object : AppArtLoader(ApplicationProvider.getApplicationContext()) {
        override suspend fun load(packageName: String): AppArt {
            asked += packageName
            return AppArt(createBitmap(320, 180).apply { eraseColor(Color.HSVToColor(floatArrayOf((packageName.hashCode() and 0xffff) % 360f, 0.7f, 0.6f))) }.asImageBitmap(), isBanner = true)
        }
    }

    private fun time(at: Long) = "%02d:%02d".format(java.util.Locale.ROOT, at / (60 * min) % 24, at / min % 60)

    private fun show(actions: GuideActions = this.actions) {
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalArt provides pictures, LocalAppArt provides appPictures, LocalShimmerEnabled provides false) {
                    GuideScreen(remember(channels) { OrderedChannels(channels) }, cameUpAt, now, ::time, actions, Services.names + mapOf("pluto" to "Pluto TV", "newyork" to "New York"), Services.installedFor(installed), remember(choices) { ChannelArrangement(choices) }, channels.size < lineup.size && filter == GuideFilter.ALL, loading = loading, filter = filter, canFollow = canFollow, reminders = remember(reminders) { Reminders.byChannel(reminders) })
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertSelected(cell: String) = compose.onNodeWithContentDescription(cell).assertIsFocused()

    @Test
    fun screenshot() {
        show()
        compose.captureNow("live-tv-guide")
    }

    @Test
    fun `UK channels screenshot`() {
        val listed = mapOf(
            "BBCOneLondonHD.uk" to listOf(program("The Harbour", 0, 30, "Nell finds the missing boat, and someone who'd rather she hadn't."), program("Kitchen Rivals", 30, 90)),
            "BBCTwoHD.uk" to listOf(program("Gardens of the North", -30, 60), program("Quiz Hour", 60, 120)),
            "ITV1London.uk" to listOf(program("Coast Road", 0, 60), program("The Long Shift", 60, 120)),
            "Channel4London.uk" to listOf(program("Sold in a Day", -15, 45), program("Grand Sheds", 45, 105)),
            "5.uk" to listOf(program("Storm Watch", -30, 30), program("The Last Ferry", 30, 150)),
            "ITV2.uk" to listOf(program("Two Trains", -60, 60)),
        )
        channels = UkGuide.guide(Listings("", now, listed), now, reading = false)
        installed = setOf("bbc.iplayer.android", "com.itv.itvplayer", "com.channel4.ondemand")
        show()
        compose.captureNow("live-tv-guide-uk")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("watch ITV1"), did)
    }

    @Test
    fun `a channel with no logo has its app's picture, if that app is here`() {
        installed = setOf("pluto")
        show()
        // Of Pluto TV's two in sight, one has a logo of its own. The tuner and New York aren't apps that are here.
        assertEquals(listOf("pluto"), asked)
    }

    @Test
    fun `OK says which program was selected, now or later`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("The Harbour", watched)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Kitchen Rivals", watched)
    }

    @Test
    fun `a tap watches what's tapped, not what was selected`() {
        show()
        compose.onNodeWithText("Quiz Hour").performClick()
        assertEquals(listOf("watch BBC Two"), did)
        assertEquals("Quiz Hour", watched)
    }

    @Test
    fun `later screenshot`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        compose.captureNow("live-tv-guide-later")
    }

    @Test
    fun `menu screenshot`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.captureNow("live-tv-guide-menu")
    }

    @Test
    fun `reminder access screenshot`() = compose.capture("live-tv-reminder-access") {
        ReminderAccessMenu(onAllow = {}, onDecline = {}, onDismiss = {})
    }

    @Test
    fun `favorites screenshot`() {
        choices = ChannelChoices(favorites = listOf(lineup[5].key, lineup[2].key))
        channels = Guide.arrange(lineup, choices)
        show()
        compose.captureNow("live-tv-guide-favorites")
    }

    @Test
    fun `moving screenshot`() {
        show()
        choose("Move")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.captureNow("live-tv-guide-moving")
    }

    @Test
    fun `no channels screenshot`() {
        compose.setContent {
            TellypadTheme {
                val app = compose.activity
                GuideMessage(
                    app.getString(R.string.no_channels),
                    app.getString(R.string.no_channels_about),
                    listOf(MenuItem(app.getString(R.string.play_store)) { did += "play" }, MenuItem(app.getString(R.string.tv_settings)) { did += "settings" }, MenuItem(app.getString(R.string.more_channels)) { did += "more" }),
                )
            }
        }
        compose.captureNow("live-tv-no-channels")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("play", "settings", "more"), did)
    }

    @Test
    fun `starts on what's on now, and OK watches the channel`() {
        show()
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        compose.onNodeWithText("BBC One · 20:00–20:30 · 16 min left").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("watch BBC One"), did)
    }

    @Test
    fun `up and down stay at the same time, whatever the programs' lengths`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSelected("BBC One, Kitchen Rivals, 20:30–21:30")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("BBC Two, Gardens of the North, 19:30–21:00")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        assertSelected("Channel 4, Sold in a Day, 19:45–20:45")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("5, No listings")
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 4)
        assertSelected("BBC One, Kitchen Rivals, 20:30–21:30")
        // Back to what's on is back to now, not to when it began.
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 5)
        assertSelected("Pluto Sci-Fi, Star Harbor, 19:15–20:15")
    }

    @Test
    fun `the edges hold the selection, and the guide scrolls to what's selected`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 9)
        // The last box is the rest of the day, with nothing listed.
        assertSelected("BBC One, No listings")
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSelected("BBC One, News at Ten, 21:30–22:30")
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT, 9)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 20)
        compose.onNodeWithContentDescription("Movies 2, Two Trains, 19:00–21:00").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun `the minute passing leaves the selection and the guide where they were`() {
        show()
        now = eight + 40 * min
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        compose.onNodeWithText("BBC One · 20:00–20:30").assertIsDisplayed()
        // Coming back to it starts from now, on the same channel.
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        cameUpAt = now
        assertSelected("ITV1, Coast Road, 20:00–21:00")
        compose.onNodeWithText("ITV1 · 20:00–21:00 · 20 min left").assertIsDisplayed()
    }

    private fun choose(item: String) {
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        repeat(6) {
            if (compose.onNodeWithText(item).fetchSemanticsNode().config.getOrElse(SemanticsProperties.Focused) { false }) return@repeat
            compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        compose.onNodeWithText(item).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    private fun names() = channels.map { it.channel.name }

    @Test
    fun `a favorite goes first with a star, stays selected, and goes back`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 8)
        choose("Add to favorites")
        assertEquals("Movies 2", names().first())
        assertSelected("Movies 2, Two Trains, 19:00–21:00")
        compose.onNodeWithContentDescription("Favorite").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        choose("Remove from favorites")
        assertEquals(lineup, channels)
        compose.onNodeWithContentDescription("Movies 2, Two Trains, 19:00–21:00").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun `a channel moves with up and down until OK`() {
        show()
        choose("Move")
        compose.onNodeWithText("Press up or down to move it, then OK.").assertIsDisplayed()
        // Neither the edge nor left and right do anything.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 7)
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        assertEquals("Nothing's saved until it's placed", lineup, channels)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("BBC Two", "ITV1", "Channel 4", "5", "Pluto Sci-Fi", "ABC 7", "Movies", "BBC One", "Movies 2"), names())
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        compose.onNodeWithText("Press up or down to move it, then OK.").assertDoesNotExist()
        // The arrows move the selection again, and OK watches.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        assertSelected("Movies, The Last Ferry, 19:00–21:00")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("watch Movies"), did)
        choose("Move")
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 20)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Movies", names().first())
    }

    @Test
    fun `Back while moving a channel puts it back`() {
        show()
        choose("Move")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.press(KeyEvent.KEYCODE_BACK)
        assertEquals(lineup, channels)
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("BBC Two, Gardens of the North, 19:30–21:00")
        assertFalse(compose.activity.isFinishing)
    }

    @Test
    fun `a move that can't be saved goes back`() {
        full = true
        show()
        choose("Move")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("BBC Two, Gardens of the North, 19:30–21:00")
    }

    @Test
    fun `favorites and the rest are moved separately`() {
        show()
        choices = ChannelChoices(favorites = listOf(lineup[2].key, lineup[3].key))
        channels = Guide.arrange(lineup, choices)
        compose.waitForIdle()
        assertSelected("BBC One, The Harbour, 20:00–20:30")
        choose("Move")
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 3)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("ITV1", "Channel 4", "BBC One"), names().take(3))
        compose.press(KeyEvent.KEYCODE_DPAD_UP, 2)
        choose("Move")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 5)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("Channel 4", "ITV1", "BBC One"), names().take(3))
    }

    @Test
    fun `a channel that goes away while it's moved leaves the guide usable`() {
        show()
        choose("Move")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        channels = lineup.drop(1)
        compose.waitForIdle()
        compose.onNodeWithText("Press up or down to move it, then OK.").assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, did.size)
    }

    @Test
    fun `holding OK while looking ahead leaves the guide where it is`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        assertSelected("5, No listings")
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_BACK)
        assertSelected("5, No listings")
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        assertSelected("Channel 4, Grand Sheds, 20:45–21:45")
    }

    @Test
    fun `hiding a channel selects the one that takes its place, and hidden ones can come back`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithText("Hide channel").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertSelected("ITV1, Coast Road, 20:00–21:00")
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        compose.onNodeWithText("Show hidden channels").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(lineup, channels)
        assertSelected("ITV1, Coast Road, 20:00–21:00")
    }

    @Test
    fun `loading screenshot`() {
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalShimmerEnabled provides false) {
                    GuideLoading(cameUpAt = cameUpAt, now = now, formatTime = ::time)
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Live TV").assertIsDisplayed()
        compose.onNodeWithText("Loading…").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.captureNow("live-tv-loading")
    }

    @Test
    fun `listings that come in later don't take the selection away`() {
        channels = lineup.map { it.copy(programs = null) }
        loading = true
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("BBC Two, Loading…")
        // Loading… appears once at the top, never repeated in every row.
        compose.onNodeWithText("Loading…").assertIsDisplayed()
        compose.captureNow("live-tv-loading-listings")
        loading = false
        assertSelected("BBC Two, No listings")
        channels = lineup
        assertSelected("BBC Two, Gardens of the North, 19:30–21:00")
    }

    @Test
    fun `loading text does not shift layout when it disappears`() {
        var showSkeleton by mutableStateOf(true)
        channels = lineup.map { it.copy(programs = null) }
        loading = true
        compose.setContent {
            TellypadTheme {
                CompositionLocalProvider(LocalArt provides pictures, LocalAppArt provides appPictures, LocalShimmerEnabled provides false) {
                    if (showSkeleton) {
                        GuideLoading(cameUpAt = cameUpAt, now = now, formatTime = ::time)
                    } else {
                        GuideScreen(remember(channels) { OrderedChannels(channels) }, cameUpAt, now, ::time, actions, Services.names + mapOf("pluto" to "Pluto TV", "newyork" to "New York"), Services.installedFor(installed), remember(choices) { ChannelArrangement(choices) }, channels.size < lineup.size && filter == GuideFilter.ALL, loading = loading, filter = filter, canFollow = canFollow, reminders = remember(reminders) { Reminders.byChannel(reminders) })
                    }
                }
            }
        }
        compose.waitForIdle()
        val loadingClock = compose.onNodeWithText("20:14").getBoundsInRoot()
        val loadingTime = compose.onNodeWithText("20:00").getBoundsInRoot()

        showSkeleton = false
        compose.waitForIdle()
        compose.onNodeWithText("Loading…").assertIsDisplayed()
        assertEquals(loadingClock, compose.onNodeWithText("20:14").getBoundsInRoot())
        assertEquals(loadingTime, compose.onNodeWithText("20:00").getBoundsInRoot())
        val loadingRow = compose.onNodeWithText("BBC Two").getBoundsInRoot()

        channels = lineup
        loading = false
        compose.waitForIdle()
        compose.onNodeWithText("Loading…").assertDoesNotExist()
        assertEquals(loadingClock, compose.onNodeWithText("20:14").getBoundsInRoot())
        assertEquals(loadingTime, compose.onNodeWithText("20:00").getBoundsInRoot())
        assertEquals(loadingRow, compose.onNodeWithText("BBC Two").getBoundsInRoot())
    }

    @Test
    fun `loading respects disabled system animations`() {
        val resolver = ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver
        val previous = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        try {
            compose.setContent {
                TellypadTheme {
                    CompositionLocalProvider(LocalShimmerEnabled provides true) {
                        GuideLoading(cameUpAt = cameUpAt, now = now, formatTime = ::time)
                    }
                }
            }
            compose.waitForIdle()
            compose.onNodeWithText("Loading…").assertIsDisplayed()
        } finally {
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, previous)
        }
    }

    private fun isFilm(program: GuideProgram) = program.title in setOf("The Long Shift", "The Last Ferry", "Two Trains")

    private fun withFilms() = lineup.map { channel ->
        channel.copy(programs = channel.programs?.map { if (isFilm(it)) it.copy(kind = ProgramKind.FILM) else it })
    }

    @Test
    fun `hiding a channel when showing films selects the next channel's film`() {
        filter = GuideFilter.FILMS
        channels = Guide.filter(withFilms(), ChannelArrangement(choices), filter, cameUpAt)
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("Movies 2, Two Trains, 19:00–21:00")
        choose("Hide channel")
        assertSelected("ITV1, The Long Shift, 21:00–22:00")
        // The channel's still selected at its film when coming back.
        cameUpAt = now + min
        compose.waitForIdle()
        assertSelected("ITV1, The Long Shift, 21:00–22:00")
    }

    @Test
    fun `up from the first channel filters to films, each selected at its film`() {
        val films = withFilms()
        channels = films
        val filtering = object : GuideActions by actions {
            override fun filter(filter: GuideFilter) {
                this@GuideScreenTest.filter = filter
                channels = Guide.filter(films, ChannelArrangement(choices), filter, cameUpAt)
            }
        }
        show(filtering)
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithText("All channels").assertIsFocused()
        // Nothing's past it, and down goes back to what was selected.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithText("All channels").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertSelected("BBC One, The Harbour, 20:00–20:30")

        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        // The minute passing leaves the filter selected.
        now += min
        compose.waitForIdle()
        compose.onNodeWithText("All channels").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.captureNow("live-tv-guide-filter-menu")
        // A channel is called that too.
        compose.onNode(androidx.compose.ui.test.hasText("Movies") and androidx.compose.ui.test.hasClickAction()).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertSelected("Movies, The Last Ferry, 19:00–21:00")
        compose.captureNow("live-tv-guide-films")
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        assertSelected("ITV1, The Long Shift, 21:00–22:00")
        // Coming back from a channel, too.
        cameUpAt = now
        compose.waitForIdle()
        assertSelected("ITV1, The Long Shift, 21:00–22:00")
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        assertSelected("Movies 2, Two Trains, 19:00–21:00")

        // Films are in the order they start, so there's no moving them.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Move").assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithText("Filter").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(GuideFilter.ALL, filter)
        assertSelected("BBC One, The Harbour, 20:00–20:30")
    }

    @Test
    fun `Back from the filters leaves the filter selected and the guide as it was`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("All channels").assertIsFocused()
        assertEquals(emptyList<String>(), did)
    }

    @Test
    fun `the channel buttons move a screenful`() {
        show()
        compose.press(KeyEvent.KEYCODE_CHANNEL_DOWN)
        assertSelected("Movies, The Last Ferry, 19:00–21:00")
        compose.press(KeyEvent.KEYCODE_CHANNEL_DOWN)
        assertSelected("Movies 2, Two Trains, 19:00–21:00")
        compose.press(KeyEvent.KEYCODE_CHANNEL_DOWN)
        assertSelected("Movies 2, Two Trains, 19:00–21:00")
        compose.press(KeyEvent.KEYCODE_CHANNEL_UP)
        assertSelected("BBC Two, Gardens of the North, 19:30–21:00")
        compose.press(KeyEvent.KEYCODE_CHANNEL_UP)
        assertSelected("BBC One, The Harbour, 20:00–20:30")
    }

    @Test
    fun `holding OK sets a reminder for what's still to come, and cancels it`() {
        show()
        // On now.
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Remind me").assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Remind me").assertIsFocused()
        compose.captureNow("live-tv-guide-remind-menu")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertSelected("BBC One, Kitchen Rivals, 20:30–21:30, Reminder set")
        compose.captureNow("live-tv-guide-reminder")
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Cancel reminder").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertSelected("BBC One, Kitchen Rivals, 20:30–21:30")
        // Too close for a reminder to be sure to come first.
        now = eight + 21 * min
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Remind me").assertDoesNotExist()
    }

    @Test
    fun `holding OK follows a series, but not a film or what isn't listed`() {
        canFollow = true
        channels = withFilms()
        show()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Follow series").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("follow The Harbour"), did)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 4)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Follow series").assertDoesNotExist()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Follow series").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `on a phone, swiping vertically scrolls to lower channels and taps watch them`() {
        show()
        compose.captureNow("live-tv-guide-phone")
        compose.onNodeWithText("Two Trains").assertDoesNotExist()
        repeat(3) {
            compose.onRoot().performTouchInput {
                swipeUp(startY = bottom * 0.9f, endY = bottom * 0.4f)
            }
            compose.waitForIdle()
        }
        compose.onNodeWithText("Two Trains").assertIsDisplayed()
        compose.onNodeWithText("Two Trains").performClick()
        assertEquals(listOf("watch Movies 2"), did)
        assertEquals("Two Trains", watched)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `on a phone, swiping horizontally scrolls later programs and times into view`() {
        channels = listOf(
            channel(
                1, "101", "BBC One", "tuner",
                program("The Harbour", 0, 30, "Nell finds the missing boat."),
                program("Kitchen Rivals", 30, 90),
                program("News at Ten", 90, 150),
                program("Midnight Film", 150, 270),
            ),
            channel(2, "102", "BBC Two", "tuner", program("Gardens of the North", -30, 60), program("Quiz Hour", 60, 120), program("Late Debate", 120, 180)),
            channel(3, "103", "ITV1", "tuner", program("Coast Road", 0, 60), program("The Long Shift", 60, 120), program("Night Watch", 120, 180)),
            channel(4, "104", "Channel 4", "tuner", program("Sold in a Day", -15, 45), program("Grand Sheds", 45, 105), program("After Hours", 105, 165)),
            channel(5, "105", "5", "tuner"),
            channel(6, "200", "Pluto Sci-Fi", "pluto", program("Star Harbor", -45, 15), program("Moonbase", 15, 75), program("Rocket Repair", 75, 135)),
        )
        show()
        val beforeLeft = compose.onNodeWithText("Midnight Film").getUnclippedBoundsInRoot().left
        val beforeTimeLeft = compose.onNodeWithText("22:30").getUnclippedBoundsInRoot().left
        compose.onRoot().performTouchInput {
            swipeLeft(startX = right * 0.85f, endX = right * 0.25f, durationMillis = 600)
        }
        compose.waitForIdle()
        val afterLeft = compose.onNodeWithText("Midnight Film").getUnclippedBoundsInRoot().left
        val afterTimeLeft = compose.onNodeWithText("22:30").getUnclippedBoundsInRoot().left
        assertTrue("Expected Midnight Film to scroll left ($afterLeft < $beforeLeft)", afterLeft < beforeLeft)
        assertTrue("Expected time header 22:30 to scroll left ($afterTimeLeft < $beforeTimeLeft)", afterTimeLeft < beforeTimeLeft)
        compose.captureNow("live-tv-guide-phone-scrolled")
        compose.onNodeWithText("Midnight Film").assertIsDisplayed().performClick()
        assertEquals(listOf("watch BBC One"), did)
        assertEquals("Midnight Film", watched)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `on a phone, OK and arrow keys work immediately and scroll off-screen channels into view`() {
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("watch BBC One"), did)
        assertEquals("The Harbour", watched)

        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Hide channel").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_BACK)

        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 8)
        compose.waitForIdle()
        assertSelected("Movies 2, Two Trains, 19:00–21:00")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("watch BBC One", "watch Movies 2"), did)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `on a phone, cell focus follows when incoming listings replace a loading placeholder`() {
        channels = listOf(
            lineup[0],
            GuideChannel(LiveChannel(2, "102", "BBC Two", "tuner"), programs = null),
        )
        show()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        assertSelected("BBC Two, Loading…")

        // Listings arrive with a program starting at 20:10 (after a 20:00–20:10 gap) covering `now` (20:14).
        channels = listOf(
            lineup[0],
            channel(2, "102", "BBC Two", "tuner", program("Arrived Show", 10, 60)),
        )
        compose.waitForIdle()
        assertSelected("BBC Two, Arrived Show, 20:10–21:00")
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("watch BBC Two"), did)
        assertEquals("Arrived Show", watched)
    }
}
