package tv.tellypad

import androidx.datastore.core.DataStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.tellypad.core.AppSort
import tv.tellypad.core.ChannelChoices
import tv.tellypad.core.GuideChannel
import tv.tellypad.core.Home
import tv.tellypad.core.LiveChannel
import tv.tellypad.core.TvApp
import tv.tellypad.core.WatchItem
import tv.tellypad.core.Watching
import tv.tellypad.core.WatchLater
import tv.tellypad.data.SavedState
import tv.tellypad.data.SavedStateSerializer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class HomeModelTest {
    private class Memory(state: SavedState = SavedState()) : DataStore<SavedState> {
        val state = MutableStateFlow(state)
        var full = false
        var unreadable = false
        override val data: Flow<SavedState> = this.state.onEach { if (unreadable) throw IOException("bad disk") }
        override suspend fun updateData(transform: suspend (t: SavedState) -> SavedState): SavedState {
            if (full) throw IOException("no space")
            return transform(state.value).also { state.value = it }
        }
    }

    private val netflix = TvApp("com.netflix.ninja", "Netflix")
    private val vlc = TvApp("vlc", "VLC")
    private val zed = TvApp("zed", "Zed")
    private val memory = Memory()
    private val installed = MutableSharedFlow<List<TvApp>>(replay = 1)

    private var shared: List<WatchItem>? = emptyList()
    private var mayRemember = true
    private var slow = 0L
    private val film = WatchItem("vlc", "A Film", 1_200_000, 6_000_000, at = 5)

    private fun TestScope.model(): HomeModel {
        val model = HomeModel(memory, installed, backgroundScope, { shared.also { delay(slow) } }, { mayRemember }, now = { 1000 })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.home.collect {} }
        model.shown()
        runCurrent()
        return model
    }

    @Test
    fun `the last known apps show before Android lists them`() = runTest {
        memory.state.value = SavedState(apps = listOf(vlc))
        val model = model()
        assertEquals(listOf(vlc), model.home.value?.apps?.others)
        installed.emit(listOf(vlc, zed))
        runCurrent()
        assertEquals(listOf(vlc, zed), model.home.value?.apps?.others)
        assertEquals(listOf(vlc, zed), memory.state.value.apps)
    }

    @Test
    fun `opening an app moves it up, but only once Home comes back`() = runTest {
        installed.emit(listOf(vlc, zed))
        val model = model()
        model.opened("zed")
        runCurrent()
        assertEquals(listOf(vlc, zed), model.home.value?.apps?.others)
        model.shown()
        runCurrent()
        assertEquals(listOf(zed, vlc), model.home.value?.apps?.others)
    }

    @Test
    fun `another page opened without Home reads what's saved, and leaves Home's order alone`() = runTest {
        installed.emit(listOf(vlc, zed))
        val model = HomeModel(memory, installed, backgroundScope, { emptyList() }, { true }, now = { 1000 })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.home.collect {} }
        runCurrent()
        assertNull(model.home.value)
        model.needed()
        runCurrent()
        assertEquals(listOf(vlc, zed), model.home.value?.apps?.others)
        model.opened("zed")
        model.needed()
        runCurrent()
        assertEquals(listOf(vlc, zed), model.home.value?.apps?.others)
    }

    @Test
    fun `sorting by name ignores what's been opened`() = runTest {
        installed.emit(listOf(vlc, zed))
        val model = model()
        model.opened("zed")
        runCurrent()
        model.shown()
        runCurrent()
        assertEquals(listOf(zed, vlc), model.home.value?.apps?.others)
        model.setAppSort(AppSort.NAME)
        runCurrent()
        assertEquals(listOf(vlc, zed), model.home.value?.apps?.others)
    }

    @Test
    fun `the first change to the dock starts from what it showed`() = runTest {
        installed.emit(listOf(netflix, vlc, zed))
        val model = model()
        assertTrue(model.addToDock("vlc"))
        runCurrent()
        assertEquals(listOf(netflix, vlc), model.home.value?.apps?.dock)
        model.moveInDock("vlc", -1)
        runCurrent()
        model.removeFromDock("com.netflix.ninja")
        runCurrent()
        assertEquals(listOf(vlc), model.home.value?.apps?.dock)
    }

    @Test
    fun `Live TV is among the apps, but isn't remembered as one`() = runTest {
        val live = TvApp(Home.LIVE_TV, "Live TV")
        installed.emit(listOf(netflix, vlc))
        val model = HomeModel(memory, installed, backgroundScope, { emptyList() }, { true }, now = { 1000 }, builtIn = listOf(live))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.home.collect {} }
        model.shown()
        runCurrent()
        assertEquals(listOf(live, netflix), model.home.value?.apps?.dock)
        assertEquals(listOf(netflix, vlc), memory.state.value.apps)
        model.removeFromDock(Home.LIVE_TV)
        runCurrent()
        assertEquals(listOf(netflix), model.home.value?.apps?.dock)
        assertTrue(live in model.home.value!!.apps.others)
    }

    @Test
    fun `channels become favorites, move, and go out of sight and back`() = runTest {
        val model = model()
        val channels = (1L..3L).map { GuideChannel(LiveChannel(it, "$it", "Channel $it"), null) }
        val (first, second, third) = channels.map { it.key }
        model.moveChannel(channels, third, first, after = false)
        model.setFavoriteChannel("one", true)
        model.setFavoriteChannel("two", true)
        model.moveChannel(channels, "two", "one", after = false)
        runCurrent()
        assertEquals(listOf(third, first, second), memory.state.value.channelOrder)
        assertEquals(listOf("two", "one"), memory.state.value.favoriteChannels)
        model.setFavoriteChannel("one", false)
        model.hideChannel("three")
        runCurrent()
        assertEquals(listOf("two"), memory.state.value.favoriteChannels)
        assertEquals(setOf("three"), memory.state.value.hiddenChannels)
        model.showHiddenChannels()
        runCurrent()
        assertEquals(emptySet<String>(), memory.state.value.hiddenChannels)
    }

    @Test
    fun `channels moved to the top by an earlier version are favorites`() = runTest {
        val saved = """{"topChannels":["two","one"],"hiddenChannels":["three"]}"""
        val choices = SavedStateSerializer.readFrom(ByteArrayInputStream(saved.encodeToByteArray())).channelChoices
        assertEquals(ChannelChoices(favorites = listOf("two", "one"), hidden = setOf("three")), choices)
    }

    @Test
    fun `a full dock says so`() = runTest {
        val seven = (1..7).map { TvApp("app$it", "App $it") }
        memory.state.value = SavedState(dock = seven.map { it.packageName })
        installed.emit(seven + vlc)
        assertFalse(model().addToDock("vlc"))
    }

    @Test
    fun `full storage loses the change, not Home`() = runTest {
        installed.emit(listOf(vlc))
        val model = model()
        memory.full = true
        model.opened("vlc")
        assertTrue(model.addToDock("vlc"))
        assertFalse(model.moveChannel(emptyList(), "one", "two", after = true))
        runCurrent()
        assertEquals(listOf(vlc), model.home.value?.apps?.others)
    }

    @Test
    fun `what apps share is shown, saved, and kept when the TV won't say`() = runTest {
        installed.emit(listOf(vlc))
        shared = listOf(film)
        val model = model()
        assertEquals(listOf(film), model.home.value?.watching)
        assertEquals(listOf(film), memory.state.value.shared)
        shared = null
        model.shown()
        runCurrent()
        assertEquals(listOf(film), model.home.value?.watching)
    }

    @Test
    fun `a slow answer waits for next time, rather than moving what's there`() = runTest {
        installed.emit(listOf(vlc))
        memory.state.value = SavedState(shared = listOf(film))
        shared = listOf(film.copy(title = "Another", at = 9), film)
        slow = 2000
        val model = model()
        advanceTimeBy(400)
        assertEquals(listOf(film), model.home.value?.watching)
        advanceTimeBy(2000)
        assertEquals(listOf(film), model.home.value?.watching)
        assertEquals(shared, memory.state.value.shared)
        slow = 0
        model.shown()
        runCurrent()
        assertEquals(shared, model.home.value?.watching)
    }

    @Test
    fun `taking notification access away forgets what was seen, even if the TV won't say what's shared`() = runTest {
        installed.emit(listOf(vlc))
        memory.state.value = SavedState(seen = listOf(film))
        shared = null
        mayRemember = false
        model()
        assertEquals(emptyList<WatchItem>(), memory.state.value.seen)
    }

    @Test
    fun `something seen playing shows once Home comes back, until notification access goes`() = runTest {
        installed.emit(listOf(vlc))
        val model = model()
        model.sawPlaying(film)
        runCurrent()
        assertEquals(emptyList<WatchItem>(), model.home.value?.watching)
        model.shown()
        runCurrent()
        assertEquals(listOf(film), model.home.value?.watching)
        mayRemember = false
        model.shown()
        runCurrent()
        assertEquals(emptyList<WatchItem>(), model.home.value?.watching)
        assertEquals(emptyList<WatchItem>(), memory.state.value.seen)
    }

    @Test
    fun `removing something hides it at once`() = runTest {
        installed.emit(listOf(vlc))
        shared = listOf(film)
        val model = model()
        model.hide(film)
        runCurrent()
        assertEquals(emptyList<WatchItem>(), model.home.value?.watching)
    }

    @Test
    fun `removing a YouTube video removes it under the name YouTube shares it by too`() = runTest {
        val youTube = vlc.copy(packageName = "com.google.android.youtube.tv")
        installed.emit(listOf(youTube))
        val link = "https://www.youtube.com/watch?v=aaaaaaaaaaa"
        val sharedVideo = film.copy(packageName = youTube.packageName, title = "Bridges", link = link)
        val seenVideo = sharedVideo.copy(title = "Bridges (Full)", at = film.at + 1)
        val anotherAccounts = seenVideo.copy(title = "A long hike", link = "https://www.youtube.com/watch?v=bbbbbbbbbbb")
        memory.state.value = SavedState(seen = listOf(seenVideo, anotherAccounts))
        shared = listOf(sharedVideo)
        val model = model()
        runCurrent()
        assertEquals(setOf(seenVideo, anotherAccounts), model.home.value?.watching?.toSet())
        model.hide(seenVideo)
        runCurrent()
        assertEquals(listOf(anotherAccounts), model.home.value?.watching)
        assertEquals(seenVideo.hideKeys + sharedVideo.hideKeys, memory.state.value.hidden.keys)
    }

    @Test
    fun `a removed YouTube video stays away under its other name once YouTube stops sharing it`() = runTest {
        val youTube = vlc.copy(packageName = "com.google.android.youtube.tv")
        installed.emit(listOf(youTube))
        val sharedVideo = film.copy(packageName = youTube.packageName, title = "Bridges", link = "https://www.youtube.com/watch?v=aaaaaaaaaaa")
        val seenVideo = sharedVideo.copy(title = "Bridges!", at = film.at - 1, link = null)
        memory.state.value = SavedState(seen = listOf(seenVideo))
        shared = listOf(sharedVideo)
        val model = model()
        runCurrent()
        assertEquals(listOf(sharedVideo), model.home.value?.watching)
        model.hide(sharedVideo)
        runCurrent()
        val saved = memory.state.value
        assertEquals(emptyList<WatchItem>(), Watching.row(emptyList(), saved.seen, setOf(youTube.packageName), saved.hidden))
    }

    @Test
    fun `failing storage still shows the apps`() = runTest {
        memory.unreadable = true
        installed.emit(listOf(vlc))
        assertEquals(listOf(vlc), model().home.value?.apps?.others)
    }

    @Test
    fun `something removed stays gone when a later report of it was already saved`() = runTest {
        installed.emit(listOf(vlc))
        shared = listOf(film)
        val model = model()
        shared = listOf(film.copy(at = film.at + 1))
        model.hide(film)
        runCurrent()
        model.shown()
        runCurrent()
        assertEquals(emptyList<WatchItem>(), model.home.value?.watching)
        // Watched again since.
        shared = listOf(film.copy(at = 2000))
        model.shown()
        runCurrent()
        assertEquals(shared, model.home.value?.watching)
    }

    @Test
    fun `removing a second thing doesn't bring back the first, which the TV has since dropped`() = runTest {
        installed.emit(listOf(vlc))
        val other = film.copy(title = "Another", at = 4)
        memory.state.value = SavedState(shared = listOf(film, other))
        shared = listOf(other)
        slow = 2000
        val model = model()
        advanceTimeBy(2500)
        model.hide(film)
        runCurrent()
        model.hide(other)
        runCurrent()
        assertEquals(emptyList<WatchItem>(), model.home.value?.watching)
    }

    @Test
    fun `a last report after notification access goes isn't kept`() = runTest {
        val model = model()
        mayRemember = false
        model.sawPlaying(film)
        runCurrent()
        assertEquals(emptyList<WatchItem>(), memory.state.value.seen)
    }

    @Test
    fun `an earlier visit's slow answer doesn't replace a newer one`() = runTest {
        installed.emit(listOf(vlc))
        shared = listOf(film)
        slow = 2000
        val model = model()
        val newer = listOf(film.copy(title = "Another", at = 9))
        shared = newer
        slow = 0
        model.shown()
        advanceTimeBy(3000)
        assertEquals(newer, memory.state.value.shared)
    }

    @Test
    fun `finishing something counts even while its last report is being saved`() = runTest {
        val model = model()
        model.sawPlaying(film)
        model.sawPlaying(film.copy(positionMillis = film.durationMillis, at = 6))
        runCurrent()
        assertEquals(emptyList<WatchItem>(), memory.state.value.seen)
    }

    @Test
    fun `a recommended video goes once it's watched to the end, until notification access does`() = runTest {
        val youTube = TvApp("com.google.android.youtube.tv", "YouTube")
        installed.emit(listOf(youTube))
        fun clip(id: String, title: String) = tv.tellypad.core.SharedProgram(youTube.packageName, title, link = "https://www.youtube.com/watch?v=$id", isMovie = false, isClip = true)
        val shared = listOf(clip("aaaaaaaaaaa", "A Clip"), clip("bbbbbbbbbbb", "Another"), clip("ccccccccccc", "A Third"))
        val watchable = tv.tellypad.core.Watchable(home = "GB", packages = mapOf("youtube" to youTube.packageName), names = mapOf(youTube.packageName to youTube.label))
        val model = model()
        suspend fun recommended() = recommendedOnHome(model.home.value!!, memory.state.value, watchable, shared).map { it.title }
        model.shown()
        runCurrent()
        assertEquals(listOf("A Clip", "Another", "A Third"), recommended())

        // Two minutes long. YouTube doesn't always say which video it is, and the last is only part-watched.
        model.sawPlaying(WatchItem(youTube.packageName, "A Clip", 119_000, 120_000, at = 10))
        model.sawPlaying(WatchItem(youTube.packageName, "Renamed", 120_000, 120_000, at = 11, link = "https://www.youtube.com/watch?v=bbbbbbbbbbb"))
        model.sawPlaying(WatchItem(youTube.packageName, "A Third", 60_000, 120_000, at = 12))
        model.shown()
        runCurrent()
        assertEquals(listOf("A Third"), recommended())

        mayRemember = false
        model.shown()
        runCurrent()
        assertEquals(listOf("A Clip", "Another", "A Third"), recommended())
    }

    @Test
    fun `a recommended film goes once it's watched to the end, but not for an episode of the same name`() = runTest {
        installed.emit(listOf(vlc))
        fun recommended(title: String, isMovie: Boolean = true) =
            tv.tellypad.core.SharedProgram(vlc.packageName, title, link = "https://example.com/${title.length}", isMovie = isMovie)
        val catalog = listOf(recommended("A Film"), recommended("Short Episode"), recommended("Long Episode"), recommended("Left Early"), recommended("A Film", isMovie = false))
        val watchable = tv.tellypad.core.Watchable(home = "GB", packages = mapOf("vlc" to vlc.packageName), names = mapOf(vlc.packageName to vlc.label))
        val minute = 60_000L
        // The app has told the TV that this one's a show.
        shared = listOf(WatchItem(vlc.packageName, "Long Episode", minute, 70 * minute, at = 1, isMovie = false))
        val model = model()
        model.shown()
        runCurrent()
        shared = emptyList()
        for ((title, watched, length) in listOf(Triple("A Film", 99, 100), Triple("Short Episode", 50, 50), Triple("Long Episode", 70, 70), Triple("Left Early", 60, 100))) {
            model.sawPlaying(WatchItem(vlc.packageName, title, watched * minute, length * minute, at = 10))
        }
        runCurrent()
        val state = memory.state.value.copy(seen = emptyList(), shared = emptyList())
        val home = model.home.value!!.copy(watching = emptyList())
        val (movies, shows) = recommendedOnHome(home, state, watchable, catalog).partition(tv.tellypad.core.Recommendations::isMovie)
        assertEquals(setOf("Short Episode", "Long Episode", "Left Early"), movies.mapTo(HashSet()) { it.title })
        assertEquals("a show isn't finished with its episode", listOf("A Film"), shows.map { it.title })
    }

    @Test
    fun `saved state survives being written and read`() = runTest {
        val state = SavedState(dock = listOf("a"), apps = listOf(vlc))
        val bytes = ByteArrayOutputStream().also { SavedStateSerializer.writeTo(state, it) }.toByteArray()
        assertEquals(state, SavedStateSerializer.readFrom(ByteArrayInputStream(bytes)))
    }

    @Test
    fun `legacy saved state without defaultsVersion keeps Full page and Off while fresh installs default to Scroll row and When you leave`() = runTest {
        val fresh = SavedStateSerializer.defaultValue
        assertFalse(fresh.openingRows)
        assertEquals(tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE, fresh.effectiveHideScrolledMode)

        // Legacy file written when openingRows=true and hideScrolledVideos=false were omitted defaults.
        val legacyDefault = SavedStateSerializer.readFrom(ByteArrayInputStream("""{"dock":["a"]}""".encodeToByteArray()))
        assertTrue(legacyDefault.openingRows)
        assertFalse(legacyDefault.hideScrolledVideos)
        assertEquals(tv.tellypad.core.HideScrolledMode.OFF, legacyDefault.effectiveHideScrolledMode)

        // Re-saving a migrated legacy state preserves Full page and Off on subsequent reads.
        val resavedBytes = ByteArrayOutputStream().also { SavedStateSerializer.writeTo(legacyDefault, it) }.toByteArray()
        val reread = SavedStateSerializer.readFrom(ByteArrayInputStream(resavedBytes))
        assertTrue(reread.openingRows)
        assertFalse(reread.hideScrolledVideos)
        assertEquals(tv.tellypad.core.HideScrolledMode.OFF, reread.effectiveHideScrolledMode)

        // Legacy file with explicit Scroll row and Immediately preserves those choices.
        val legacyExplicit = SavedStateSerializer.readFrom(
            ByteArrayInputStream("""{"openingRows":false,"hideScrolledMode":"RIGHT_AWAY"}""".encodeToByteArray()),
        )
        assertFalse(legacyExplicit.openingRows)
        assertTrue(legacyExplicit.hideScrolledVideos)
        assertEquals(tv.tellypad.core.HideScrolledMode.RIGHT_AWAY, legacyExplicit.effectiveHideScrolledMode)

        // Legacy file with explicit OFF mode keeps hideScrolledVideos false too.
        val legacyExplicitOff = SavedStateSerializer.readFrom(
            ByteArrayInputStream("""{"hideScrolledMode":"OFF"}""".encodeToByteArray()),
        )
        assertTrue(legacyExplicitOff.openingRows)
        assertFalse(legacyExplicitOff.hideScrolledVideos)
        assertEquals(tv.tellypad.core.HideScrolledMode.OFF, legacyExplicitOff.effectiveHideScrolledMode)
    }

    @Test
    fun `following a series saves it, holds Home still during refresh, and unfollow removes it immediately`() = runTest {
        val todayMillis = java.time.LocalDate.of(2026, 12, 25)
            .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        val series = tv.tellypad.core.FollowedSeries(
            tmdbId = "tv/100088",
            name = "The Last of Us",
            packageName = "com.wbd.stream",
            serviceName = "HBO Max",
        )
        val details = tv.tellypad.core.TitleDetails(
            lastEpisode = tv.tellypad.core.EpisodeInfo(2, 4, "Day One", "2026-12-24"),
            wikidataId = "Q100",
        )
        val source = object : tv.tellypad.data.TitleSource {
            override suspend fun search(query: String) = emptyList<tv.tellypad.core.Title>()
            override suspend fun details(id: String) = details
        }
        val watchable = tv.tellypad.core.Watchable(home = "US")

        installed.emit(listOf(vlc))
        val model = HomeModel(memory, installed, backgroundScope, { emptyList() }, { true }, now = { todayMillis })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.home.collect {} }
        model.shown()
        runCurrent()
        assertEquals(emptyList<tv.tellypad.core.FollowedUpdate>(), model.home.value?.following)

        // Follow the series and run refresh; Home holds still until next shown().
        model.toggleFollow(series, source = null, watchable = null)
        runCurrent()
        assertEquals(listOf("tv/100088"), memory.state.value.followedSeries.map { it.tmdbId })

        model.refreshFollowing(source, watchable, dispatcher = UnconfinedTestDispatcher(testScheduler))
        runCurrent()
        assertEquals(listOf("2026-12-24"), memory.state.value.followedSeries.map { it.lastEpisode?.airDate })
        assertEquals(emptyList<tv.tellypad.core.FollowedUpdate>(), model.home.value?.following)

        // Next visit to Home surfaces the new episode.
        model.shown()
        runCurrent()
        assertEquals(listOf("The Last of Us"), model.home.value?.following?.map { it.series.name })

        // Unfollowing from Home removes it immediately.
        model.unfollowSeries("tv/100088")
        runCurrent()
        assertEquals(emptyList<tv.tellypad.core.FollowedUpdate>(), model.home.value?.following)
        assertEquals(emptyList<tv.tellypad.core.FollowedSeries>(), memory.state.value.followedSeries)
    }

    @Test
    fun `following refresh fills missing episode dates from TVmaze without overwriting TMDB`() = runTest {
        val todayMillis = java.time.Instant.parse("2026-12-25T12:00:00Z").toEpochMilli()
        val series = tv.tellypad.core.FollowedSeries(tmdbId = "tv/95396", name = "Severance")
        val tmdbLast = tv.tellypad.core.EpisodeInfo(2, 4, "TMDB Last", "2026-12-24")
        val tvmazeNext = tv.tellypad.core.EpisodeInfo(2, 5, "TVmaze Next", "2026-12-29")
        val lookedUp = mutableListOf<String>()
        val source = object : tv.tellypad.data.TitleSource {
            override suspend fun search(query: String) = emptyList<tv.tellypad.core.Title>()
            override suspend fun details(id: String) = tv.tellypad.core.TitleDetails(
                imdbId = "tt11280740",
                lastEpisode = tmdbLast,
                nextEpisode = null,
            )
        }
        val fallback = object : tv.tellypad.data.EpisodeFallbackSource {
            override suspend fun episodes(imdbId: String): tv.tellypad.core.TvMazeEpisodes {
                lookedUp += imdbId
                return tv.tellypad.core.TvMazeEpisodes(
                    lastEpisode = tv.tellypad.core.EpisodeInfo(2, 4, "TVmaze Last", "2026-12-23"),
                    nextEpisode = tvmazeNext,
                )
            }
        }
        val model = HomeModel(memory, installed, backgroundScope, { emptyList() }, { true }, now = { todayMillis })
        model.toggleFollow(series)
        runCurrent()

        model.refreshFollowing(source, tv.tellypad.core.Watchable(home = "US"), episodeFallback = fallback, dispatcher = UnconfinedTestDispatcher(testScheduler))
        runCurrent()

        assertEquals(listOf("tt11280740"), lookedUp)
        val updated = memory.state.value.followedSeries.single()
        assertEquals(tmdbLast, updated.lastEpisode)
        assertEquals(tvmazeNext, updated.nextEpisode)
    }

    @Test
    fun `following a sport refreshes ESPN in background, holds Home still, and unfollow removes it`() = runTest {
        val nowMillis = java.time.Instant.parse("2026-12-25T15:30:00Z").toEpochMilli()
        val arsenal = tv.tellypad.core.FollowedSport("soccer/eng.1", "Premier League", teamId = "359", teamName = "Arsenal")
        val liveEvent = tv.tellypad.core.SportEvent(
            id = "701",
            leagueId = "soccer/eng.1",
            leagueName = "Premier League",
            name = "Arsenal at Chelsea",
            shortName = "ARS @ CHE",
            homeTeamId = "363",
            homeTeamName = "Chelsea",
            awayTeamId = "359",
            awayTeamName = "Arsenal",
            startMillis = java.time.Instant.parse("2026-12-25T15:00:00Z").toEpochMilli(),
            state = tv.tellypad.core.SportEvent.State.LIVE,
        )
        val savedGiven = mutableListOf<List<String>>()
        val source = object : tv.tellypad.data.SportsSource {
            override suspend fun scoreboard(
                league: tv.tellypad.core.SportLeague,
                saved: List<tv.tellypad.core.SportEvent>,
            ): List<tv.tellypad.core.SportEvent> {
                savedGiven += saved.map { it.id }
                return listOf(liveEvent)
            }
            override suspend fun current(league: tv.tellypad.core.SportLeague) = emptyList<tv.tellypad.core.SportEvent>()
            override suspend fun teams(league: tv.tellypad.core.SportLeague) = emptyList<tv.tellypad.core.SportTeam>()
        }

        installed.emit(listOf(vlc))
        val model = HomeModel(memory, installed, backgroundScope, { emptyList() }, { true }, now = { nowMillis })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.home.collect {} }
        model.shown()
        runCurrent()

        model.toggleFollowSport(arsenal)
        runCurrent()
        assertEquals(listOf(arsenal.key), memory.state.value.followedSports.map { it.key })

        model.refreshSports(source, dispatcher = UnconfinedTestDispatcher(testScheduler))
        runCurrent()
        assertEquals(listOf("701"), memory.state.value.cachedSportEvents.map { it.id })
        // Home holds still until the next shown().
        assertEquals(emptyList<tv.tellypad.core.SportEvent>(), model.home.value?.sportEvents)

        // The next refresh hands over the saved games, for the source to keep where a day fails.
        model.refreshSports(source, force = true, dispatcher = UnconfinedTestDispatcher(testScheduler))
        runCurrent()
        assertEquals(listOf(emptyList(), listOf("701")), savedGiven)

        model.shown()
        runCurrent()
        assertEquals(listOf("701"), model.home.value?.sportEvents?.map { it.id })
        assertEquals(listOf(arsenal.key), model.home.value?.followedSports?.map { it.key })

        model.unfollowSport(arsenal.key)
        runCurrent()
        assertEquals(emptyList<tv.tellypad.core.FollowedSport>(), model.home.value?.followedSports)
        assertEquals(emptyList<tv.tellypad.core.SportEvent>(), memory.state.value.cachedSportEvents)
    }

    @Test
    fun `a game doesn't stay at half time if there's no more news of it`() = runTest {
        val start = java.time.Instant.parse("2026-12-25T15:00:00Z").toEpochMilli()
        val sport = tv.tellypad.core.FollowedSport("soccer/eng.1", "Premier League")
        val event = tv.tellypad.core.SportEvent(
            "1", sport.leagueId, sport.leagueName, "Game",
            startMillis = start - 50 * 60_000,
            state = tv.tellypad.core.SportEvent.State.LIVE,
            halfTime = true,
        )
        memory.updateData {
            it.copy(cachedSportEvents = listOf(event), sportsCheckedAtMillis = mapOf(sport.leagueId to start))
        }
        val model = HomeModel(memory, installed, backgroundScope, now = { start + testScheduler.currentTime })
        val seen = mutableListOf<tv.tellypad.core.SportEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            model.progress(listOf(tv.tellypad.core.FollowedGame(event, sport))).collect { seen += it.single().event }
        }
        testScheduler.advanceTimeBy(5 * 60_000)
        assertEquals(listOf(event), seen)
        testScheduler.advanceTimeBy(2 * 60_000)
        assertEquals(listOf(event, event.copy(halfTime = false)), seen)
        assertTrue(seen.last().isLive)
    }

    @Test
    fun `half time stays while the small checks still have the game, and not if they leave it out`() = runTest {
        val start = java.time.Instant.parse("2026-12-25T15:00:00Z").toEpochMilli()
        val sport = tv.tellypad.core.FollowedSport("soccer/eng.1", "Premier League")
        val events = listOf("1", "left out").map { id ->
            tv.tellypad.core.SportEvent(
                id, sport.leagueId, sport.leagueName, "Game $id",
                startMillis = start - 50 * 60_000,
                state = tv.tellypad.core.SportEvent.State.LIVE,
                halfTime = true,
            )
        }
        var everything = events
        val source = object : tv.tellypad.data.SportsSource {
            override suspend fun scoreboard(
                league: tv.tellypad.core.SportLeague,
                saved: List<tv.tellypad.core.SportEvent>,
            ) = everything
            override suspend fun current(league: tv.tellypad.core.SportLeague) =
                if (everything == events) events.take(1) else everything
            override suspend fun teams(league: tv.tellypad.core.SportLeague) = emptyList<tv.tellypad.core.SportTeam>()
        }
        memory.updateData { it.copy(followedSports = listOf(sport)) }
        val model = HomeModel(memory, installed, backgroundScope, now = { start + testScheduler.currentTime })
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        backgroundScope.launch(dispatcher) { model.keepSportsFresh(source, dispatcher) }
        val seen = mutableListOf<List<Boolean>>()
        backgroundScope.launch(dispatcher) {
            model.progress(events.map { tv.tellypad.core.FollowedGame(it, sport) })
                .collect { games -> seen += games.map { it.event.halfTime } }
        }
        testScheduler.advanceTimeBy(14 * 60_000)
        assertEquals(listOf(listOf(true, true), listOf(true, false)), seen)

        // Everything's refreshed after 15 minutes, now without the other one too.
        everything = events.takeLast(1)
        testScheduler.advanceTimeBy(8 * 60_000)
        assertEquals(everything.map { it.id }, memory.state.value.cachedSportEvents.map { it.id })
        assertEquals(listOf(false, true), seen.last())
    }

    @Test
    fun `checks on a game being played every couple of minutes while Home shows, and the rest every 15`() = runTest {
        val start = java.time.Instant.parse("2026-12-25T15:00:00Z").toEpochMilli()
        fun event(id: String, leagueId: String, startMillis: Long, state: tv.tellypad.core.SportEvent.State) =
            tv.tellypad.core.SportEvent(id, leagueId, "League", "Game $id", startMillis = startMillis, state = state)
        val live = event("1", "soccer/eng.1", start, tv.tellypad.core.SportEvent.State.LIVE)
        val tomorrow = event("2", "soccer/sco.1", start + 86_400_000, tv.tellypad.core.SportEvent.State.UPCOMING)
        var over = false
        val asked = mutableListOf<String>()
        val source = object : tv.tellypad.data.SportsSource {
            override suspend fun scoreboard(
                league: tv.tellypad.core.SportLeague,
                saved: List<tv.tellypad.core.SportEvent>,
            ): List<tv.tellypad.core.SportEvent> {
                asked += "all ${league.id}"
                return listOf(live, tomorrow).filter { it.leagueId == league.id }
            }
            override suspend fun current(league: tv.tellypad.core.SportLeague): List<tv.tellypad.core.SportEvent> {
                asked += "current ${league.id}"
                val finished = live.copy(state = tv.tellypad.core.SportEvent.State.FINAL)
                return listOf(if (over) finished else live, live.copy(id = "new"))
            }
            override suspend fun teams(league: tv.tellypad.core.SportLeague) = emptyList<tv.tellypad.core.SportTeam>()
        }
        memory.updateData {
            it.copy(
                followedSports = listOf(
                    tv.tellypad.core.FollowedSport("soccer/sco.1", "Scottish Premiership"),
                    tv.tellypad.core.FollowedSport("soccer/eng.1", "Premier League"),
                ),
            )
        }
        val model = HomeModel(memory, installed, backgroundScope, now = { start + testScheduler.currentTime })
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val showing = backgroundScope.launch(dispatcher) { model.keepSportsFresh(source, dispatcher) }
        runCurrent()
        assertEquals(listOf("all soccer/sco.1", "all soccer/eng.1"), asked)

        asked.clear()
        testScheduler.advanceTimeBy(60_001)
        assertEquals(emptyList<String>(), asked)
        over = true
        testScheduler.advanceTimeBy(60_000)
        assertEquals(listOf("current soccer/eng.1"), asked)
        assertEquals(
            mapOf("1" to tv.tellypad.core.SportEvent.State.FINAL, "2" to tv.tellypad.core.SportEvent.State.UPCOMING),
            memory.state.value.cachedSportEvents.associate { it.id to it.state },
        )

        // Over, so there's nothing to check until everything's due.
        asked.clear()
        testScheduler.advanceTimeBy(12 * 60_000)
        assertEquals(emptyList<String>(), asked)
        testScheduler.advanceTimeBy(60_000)
        assertEquals(setOf("all soccer/sco.1", "all soccer/eng.1"), asked.toSet())

        showing.cancel()
        asked.clear()
        testScheduler.advanceTimeBy(60 * 60_000)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `hides non-TV apps unless VPN-mapped, and toggles visibility and dock cleanly`() = runTest {
        val notes = TvApp("com.example.notes", "Notes", hasTvIcon = false)
        val regional = TvApp("com.example.regional", "Regional", hasTvIcon = false)
        val mapped = MutableStateFlow(setOf(regional.packageName))
        installed.emit(listOf(netflix, vlc, notes, regional))
        val model = HomeModel(
            memory,
            installed,
            backgroundScope,
            { emptyList() },
            { true },
            now = { 1000 },
            vpnMappedPackages = mapped,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.home.collect {} }
        model.shown()
        runCurrent()

        assertEquals(listOf(netflix), model.home.value?.apps?.dock)
        assertEquals(listOf(regional, vlc), model.home.value?.apps?.others)
        assertEquals(listOf(notes), model.home.value?.apps?.hidden)

        // Showing a hidden app moves it into others and persists shownApps.
        model.setAppVisible(notes, true)
        runCurrent()
        assertTrue(notes in model.home.value!!.apps.others)
        assertTrue(notes.packageName in memory.state.value.shownApps)

        // Hiding a docked app removes it from the dock and puts it in hiddenApps.
        model.setAppVisible(netflix, false)
        runCurrent()
        assertTrue(netflix in model.home.value!!.apps.hidden)
        assertFalse(netflix in model.home.value!!.apps.dock)
        assertTrue(netflix.packageName in memory.state.value.hiddenApps)

        // Adding a hidden app to the dock unhides it.
        assertTrue(model.addToDock(netflix.packageName))
        runCurrent()
        assertTrue(netflix in model.home.value!!.apps.dock)
        assertFalse(netflix.packageName in memory.state.value.hiddenApps)
    }

    @Test
    fun `refreshYouTubeThumbnails fills missing YouTube art once and caches both hits and misses`() = runTest {
        val youtubeApp = TvApp("com.google.android.youtube.tv", "YouTube")
        val videoHit = WatchItem(youtubeApp.packageName, "Big Buck Bunny 4K", 120_000, 900_000, 200)
        val videoMiss = WatchItem(youtubeApp.packageName, "Private Unlisted Clip", 120_000, 900_000, 100)
        val memory = Memory(
            SavedState(
                apps = listOf(youtubeApp),
                seen = listOf(videoHit, videoMiss),
            ),
        )
        val installed = MutableStateFlow(listOf(youtubeApp))
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val model = HomeModel(memory, installed, backgroundScope, { emptyList() }, { true }, now = { 1000 })
        backgroundScope.launch(dispatcher) { model.home.collect {} }
        model.shown()
        runCurrent()

        val lookups = mutableListOf<String>()
        val fakeYouTube = object : tv.tellypad.data.YouTubeSource {
            override suspend fun search(query: String): List<tv.tellypad.core.YouTubeVideo> {
                lookups += query
                return if (query == videoHit.title) {
                    listOf(tv.tellypad.core.YouTubeVideo("dQw4w9WgXcQ", query, "Blender", "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"))
                } else {
                    emptyList()
                }
            }
        }

        model.refreshYouTubeThumbnails(fakeYouTube, dispatcher = dispatcher)
        runCurrent()

        assertEquals(listOf(videoHit.title, videoMiss.title), lookups)
        val thumbUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg"
        assertEquals(thumbUrl, model.home.value!!.watching.first { it.title == videoHit.title }.art)
        assertEquals(null, model.home.value!!.watching.first { it.title == videoMiss.title }.art)
        assertEquals(thumbUrl, memory.state.value.watchingYouTubeThumbs["big buck bunny 4k"])
        assertEquals("", memory.state.value.watchingYouTubeThumbs["private unlisted clip"])

        // A second non-forced refresh must not call the YouTube API again for either the hit or the cached miss.
        model.refreshYouTubeThumbnails(fakeYouTube, dispatcher = dispatcher)
        runCurrent()
        assertEquals(2, lookups.size)

        // A forced refresh (e.g. after saving a new YouTube key) retries previously cached misses,
        // without re-querying already-resolved hits.
        model.refreshYouTubeThumbnails(fakeYouTube, force = true, dispatcher = dispatcher)
        runCurrent()
        assertEquals(listOf(videoHit.title, videoMiss.title, videoMiss.title), lookups)
    }

    @Test
    fun `refreshYouTubeThumbnails does not cache transient quota errors as misses`() = runTest {
        val youtubeApp = TvApp("com.google.android.youtube.tv", "YouTube")
        val video = WatchItem(youtubeApp.packageName, "Quota Test Video", 120_000, 900_000, 200)
        val memory = Memory(SavedState(apps = listOf(youtubeApp), seen = listOf(video)))
        val installed = MutableStateFlow(listOf(youtubeApp))
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val model = HomeModel(memory, installed, backgroundScope, { emptyList() }, { true }, now = { 1000 })
        backgroundScope.launch(dispatcher) { model.home.collect {} }
        model.shown()
        runCurrent()

        val quotaExceeded = object : tv.tellypad.data.YouTubeSource {
            override suspend fun search(query: String): List<tv.tellypad.core.YouTubeVideo> =
                throw tv.tellypad.data.YouTubeQuotaExceededException()
        }
        model.refreshYouTubeThumbnails(quotaExceeded, dispatcher = dispatcher)
        runCurrent()
        assertTrue(memory.state.value.watchingYouTubeThumbs.isEmpty())
    }

    @Test
    fun `refreshYouTubeThumbnails recovers expired cached YouTube art via link or search`() = runTest {
        val youtubeApp = TvApp("com.google.android.youtube.tv", "YouTube")
        val expiredWithLink = WatchItem(
            youtubeApp.packageName,
            "Linked Video",
            120_000,
            900_000,
            300,
            art = "tellypad-art://${"1".repeat(64)}",
            link = "https://www.youtube.com/watch?v=aaaaaaaaaaa",
        )
        val expiredWithoutLink = WatchItem(
            youtubeApp.packageName,
            "Searched Video",
            120_000,
            900_000,
            200,
            art = "tellypad-art://${"2".repeat(64)}",
        )
        val intactCached = WatchItem(
            youtubeApp.packageName,
            "Intact Video",
            120_000,
            900_000,
            100,
            art = "tellypad-art://${"3".repeat(64)}",
        )
        val memory = Memory(
            SavedState(
                apps = listOf(youtubeApp),
                seen = listOf(expiredWithLink, expiredWithoutLink, intactCached),
            ),
        )
        val installed = MutableStateFlow(listOf(youtubeApp))
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val model = HomeModel(memory, installed, backgroundScope, { emptyList() }, { true }, now = { 1000 })
        backgroundScope.launch(dispatcher) { model.home.collect {} }
        model.shown()
        runCurrent()

        val lookups = mutableListOf<String>()
        val fakeYouTube = object : tv.tellypad.data.YouTubeSource {
            override suspend fun search(query: String): List<tv.tellypad.core.YouTubeVideo> {
                lookups += query
                return listOf(tv.tellypad.core.YouTubeVideo("bbbbbbbbbbb", query, "Creator", null))
            }
        }

        model.refreshYouTubeThumbnails(
            fakeYouTube,
            dispatcher = dispatcher,
            hasArt = { it == intactCached.art },
        )
        runCurrent()

        // The linked video recovers directly from its video ID without spending an API call.
        assertEquals(listOf("Searched Video"), lookups)
        val watching = model.home.value!!.watching.associateBy { it.title }
        assertEquals("https://i.ytimg.com/vi/aaaaaaaaaaa/mqdefault.jpg", watching["Linked Video"]?.art)
        assertEquals("https://i.ytimg.com/vi/bbbbbbbbbbb/mqdefault.jpg", watching["Searched Video"]?.art)
        assertEquals(intactCached.art, watching["Intact Video"]?.art)
    }

    private val severance = tv.tellypad.core.FollowedSeries("tv/1", "Severance", packageName = "atv", checkedAtMillis = 900)
    private val arsenal = tv.tellypad.core.FollowedSport("eng.1", "Premier League", "359", "Arsenal")

    @Test
    fun `only following or unfollowing changes what syncs, not looking up new episodes`() = runTest {
        val model = model()
        model.toggleFollow(severance)
        runCurrent()
        val field = tv.tellypad.core.SettingsSync.followFieldKey(severance.key)
        val followedAt = memory.state.value.settingsFieldUpdatedAt.getValue(field)
        val refreshed = memory.state.value.copy(followedSeries = listOf(severance.copy(checkedAtMillis = 5000, regionName = "London")))
        assertEquals(emptySet<String>(), tv.tellypad.core.SettingsSync.changedFields(memory.state.value.toSettingsBundle(), refreshed.toSettingsBundle()))

        model.unfollowSeries("tv/1")
        runCurrent()
        assertTrue(memory.state.value.settingsFieldUpdatedAt.getValue(field) > followedAt)
    }

    @Test
    fun `a synced copy sets what's followed, keeping what this TV knows about each`() = runTest {
        memory.state.value = SavedState(
            followedSeries = listOf(severance),
            followedSports = listOf(arsenal),
            sportsCheckedAtMillis = mapOf("eng.1" to 5L),
            favoriteChannels = listOf("a"),
        )
        val model = model()
        val other = SavedState(
            followedSeries = listOf(tv.tellypad.core.FollowedSeries("tv/2", "Dept. Q"), tv.tellypad.core.FollowedSeries("tv/1", "Severance")),
            followedYouTubeChannels = listOf(tv.tellypad.core.FollowedYouTubeChannel("UC1", "Tom Scott")),
            favoriteChannels = listOf("b"),
        )
        model.applyPulledSettings(other.toSettingsBundle(), remoteUpdatedAtMillis = 50, expectedUpdatedAtMillis = 0)
        val state = memory.state.value
        assertEquals(listOf(severance, tv.tellypad.core.FollowedSeries("tv/2", "Dept. Q")), state.followedSeries)
        assertEquals(other.followedYouTubeChannels, state.followedYouTubeChannels)
        assertEquals(emptyList<Any>(), state.followedSports)
        assertEquals(emptyMap<String, Long>(), state.sportsCheckedAtMillis)
        assertEquals(listOf("b"), state.favoriteChannels)
    }

    @Test
    fun `importing a file adds to what's followed and favorite`() = runTest {
        memory.state.value = SavedState(followedSports = listOf(arsenal), favoriteChannels = listOf("a"))
        val model = model()
        model.importSettingsNow(SavedState(followedSeries = listOf(severance), favoriteChannels = listOf("b")).toSettingsBundle())
        val state = memory.state.value
        assertEquals(listOf(arsenal), state.followedSports)
        assertEquals(listOf("tv/1"), state.followedSeries.map { it.tmdbId })
        assertEquals(listOf("a", "b"), state.favoriteChannels)
    }

    @Test
    fun `something put off leaves Continue watching, and stays in Watch later`() = runTest {
        installed.emit(listOf(vlc))
        var time = 1000L
        val other = film.copy(title = "Another Film", at = 9)
        shared = listOf(film, other)
        val model = HomeModel(memory, installed, backgroundScope, { shared }, { true }, now = { time })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.home.collect {} }
        model.shown()
        runCurrent()

        model.watchLater(WatchLater.from(film))
        time += 365L * 24 * 60 * 60 * 1000
        model.shown()
        runCurrent()
        assertEquals(listOf(other), model.home.value?.watching)
        assertEquals(listOf("A Film"), model.home.value?.later?.map { it.title })
    }

    @Test
    fun `removing from Watch later puts it back, and finishing it doesn't`() = runTest {
        installed.emit(listOf(vlc))
        shared = listOf(film)
        val model = model()
        model.watchLater(WatchLater.from(film))
        model.removeFromWatchLater(WatchLater.key(film))
        runCurrent()
        assertEquals(listOf(film), model.home.value?.watching)

        // Watched to the end, so its app stops sharing it.
        model.watchLater(WatchLater.from(film))
        shared = listOf(film.copy(at = 2000))
        model.shown()
        runCurrent()
        shared = emptyList()
        model.shown()
        runCurrent()
        assertEquals(emptyList<Any>(), model.home.value?.later)
    }

    @Test
    fun `finishing something in Watch later takes it off, however short, but only once Home comes back`() = runTest {
        installed.emit(listOf(vlc))
        val clip = WatchItem("vlc", "A Clip", 0, 90_000, at = 5)
        val model = model()
        model.watchLater(WatchLater.from(film))
        model.watchLater(WatchLater.from(clip))
        runCurrent()
        // Only just opened.
        model.sawPlaying(clip.copy(positionMillis = 5_000, at = 2000))
        runCurrent()
        assertEquals(false, memory.state.value.watchLater.any { it.done })
        model.sawPlaying(clip.copy(positionMillis = 88_000, at = 2100))
        model.sawPlaying(film.copy(positionMillis = film.durationMillis, at = 2200))
        runCurrent()
        assertEquals("nothing moves while Home shows", 2, model.home.value?.later?.size)
        model.shown()
        runCurrent()
        assertEquals(emptyList<Any>(), model.home.value?.later)

        // Saved again, it's back.
        model.watchLater(WatchLater.from(film.copy(at = 2300)))
        runCurrent()
        assertEquals(listOf("A Film"), model.home.value?.later?.map { it.title })
    }

    @Test
    fun `a TV slow to say something in Watch later was started doesn't move it while Home shows`() = runTest {
        installed.emit(listOf(vlc))
        shared = listOf(film)
        val model = model()
        model.watchLater(WatchLater.from(film))
        runCurrent()
        shared = listOf(film.copy(at = 2000))
        slow = 2000
        model.shown()
        advanceTimeBy(2500)
        assertEquals(true, memory.state.value.watchLater.single().done)
        assertEquals(listOf("A Film"), model.home.value?.later?.map { it.title })
        slow = 0
        model.shown()
        runCurrent()
        assertEquals(emptyList<Any>(), model.home.value?.later)
        assertEquals(shared, model.home.value?.watching)
    }

    @Test
    fun `a video or episode put off leaves Home`() = runTest {
        val video = tv.tellypad.core.YouTubeChannelVideo("abcdefghijk", "Clip", publishedAtMillis = 500)
        memory.state.value = SavedState(followedYouTubeChannels = listOf(tv.tellypad.core.FollowedYouTubeChannel("UC1", "Tom Scott", listOf(video), 900)))
        val model = model()
        val update = model.home.value!!.youtubeUpdates.single()
        model.watchLater(WatchLater.from(update.toYouTubeVideo()))
        runCurrent()
        assertEquals(emptyList<Any>(), model.home.value?.youtubeUpdates)
        assertEquals(listOf("Clip"), model.home.value?.later?.map { it.title })
    }

    @Test
    fun `profiles separate Continue watching, dock, and followed shows and support moving items`() = runTest {
        installed.emit(listOf(vlc, TvApp("netflix", "Netflix")))
        memory.state.value = SavedState(
            dock = listOf("vlc"),
            seen = listOf(film),
            followedSeries = listOf(tv.tellypad.core.FollowedSeries("tv:1", "Severance")),
        )
        val model = model()
        assertEquals(listOf(film), model.home.value?.watching)

        assertTrue(model.addProfileNow("Sam", defaultName = "Alex"))
        runCurrent()
        val sam = memory.state.value.profiles.first { it.name == "Sam" }
        assertEquals(2, memory.state.value.profiles.size)

        // Move Continue watching item from Alex to Sam: disappears immediately from Alex.
        model.moveWatchingToProfile(film, sam.id)
        runCurrent()
        assertTrue(model.home.value!!.watching.isEmpty())

        // Switch to Sam: Sam sees the moved item, no followed shows yet, and can customize dock.
        assertTrue(model.switchProfileNow(sam.id))
        runCurrent()
        assertEquals(sam.id, memory.state.value.activeProfileId)
        assertEquals(listOf(film), model.home.value?.watching)
        assertTrue(memory.state.value.followedSeries.isEmpty())

        // Rename and recolor Sam, then delete Sam -> switches back to Alex cleanly.
        model.renameProfile(sam.id, "Sammy")
        model.setProfileColor(sam.id, 3)
        runCurrent()
        assertEquals("Sammy", memory.state.value.activeProfile?.name)
        assertEquals(3, memory.state.value.activeProfile?.colorSlot)

        assertTrue(model.deleteProfileNow(sam.id))
        runCurrent()
        assertEquals(1, memory.state.value.profiles.size)
        assertEquals("Alex", memory.state.value.activeProfile?.name)
        assertEquals(listOf("tv:1"), memory.state.value.followedSeries.map { it.tmdbId })
    }

    @Test
    fun `revoking notification access clears seen history across all stored profiles`() = runTest {
        installed.emit(listOf(vlc))
        val samFilm = film.copy(title = "Sam's Show")
        memory.state.value = SavedState(
            seen = listOf(film),
            profiles = listOf(
                tv.tellypad.core.UserProfile(
                    id = "alex",
                    name = "Alex",
                    data = tv.tellypad.core.ProfileData(seen = listOf(film)),
                ),
                tv.tellypad.core.UserProfile(
                    id = "sam",
                    name = "Sam",
                    data = tv.tellypad.core.ProfileData(seen = listOf(samFilm)),
                ),
            ),
            activeProfileId = "alex",
        )
        mayRemember = false
        val model = model()
        assertTrue(memory.state.value.seen.isEmpty())
        assertTrue(memory.state.value.profiles.all { it.data.seen.isEmpty() })

        // Even if access returns later and we switch to Sam, Sam's purged history does not reappear.
        mayRemember = true
        assertTrue(model.switchProfileNow("sam"))
        runCurrent()
        assertTrue(memory.state.value.seen.isEmpty())
        assertTrue(model.home.value!!.watching.isEmpty())
    }

    @Test
    fun `switching profiles does not bump cloud sync timestamps`() = runTest {
        installed.emit(listOf(vlc, TvApp("netflix", "Netflix")))
        memory.state.value = SavedState(
            dock = listOf("vlc"),
            settingsUpdatedAtMillis = 5000L,
            settingsFieldUpdatedAt = mapOf("dock" to 5000L),
            profiles = listOf(
                tv.tellypad.core.UserProfile(id = "alex", name = "Alex", data = tv.tellypad.core.ProfileData(dock = listOf("vlc"))),
                tv.tellypad.core.UserProfile(id = "sam", name = "Sam", data = tv.tellypad.core.ProfileData(dock = listOf("netflix"))),
            ),
            activeProfileId = "alex",
        )
        val model = model()
        assertTrue(model.switchProfileNow("sam"))
        runCurrent()
        assertEquals(listOf("netflix"), memory.state.value.dock)
        assertEquals(5000L, memory.state.value.settingsUpdatedAtMillis)
        assertEquals(mapOf("dock" to 5000L), memory.state.value.settingsFieldUpdatedAt)
    }

    @Test
    fun `in-flight TMDB recommendation refresh does not overwrite another profile after switch`() = runTest {
        val netflix = TvApp("com.netflix.ninja", "Netflix")
        installed.emit(listOf(netflix))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        memory.state.value = SavedState(
            apps = listOf(netflix),
            tmdbRecommendations = true,
            followedSeries = listOf(tv.tellypad.core.FollowedSeries("tv:1", "Alex Show")),
            profiles = listOf(
                tv.tellypad.core.UserProfile(
                    id = "alex",
                    name = "Alex",
                    data = tv.tellypad.core.ProfileData(followedSeries = listOf(tv.tellypad.core.FollowedSeries("tv:1", "Alex Show"))),
                ),
                tv.tellypad.core.UserProfile(
                    id = "sam",
                    name = "Sam",
                    data = tv.tellypad.core.ProfileData(),
                ),
            ),
            activeProfileId = "alex",
        )
        val model = model()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val source = object : tv.tellypad.data.TitleSource {
            override suspend fun search(query: String): List<tv.tellypad.core.Title> = emptyList()
            override suspend fun details(id: String): tv.tellypad.core.TitleDetails = tv.tellypad.core.TitleDetails()
            override suspend fun recommendations(id: String): List<tv.tellypad.core.Title> {
                gate.await()
                return listOf(tv.tellypad.core.Title("tv:99", "Alex Rec"))
            }
        }
        val watchable = tv.tellypad.core.Watchable(
            home = "GB",
            packages = mapOf("netflix" to netflix.packageName),
        )

        model.refreshTmdbRecommendations(source, watchable, force = true, dispatcher = dispatcher)
        assertTrue(model.switchProfileNow("sam"))
        gate.complete(Unit)
        runCurrent()

        assertEquals("sam", memory.state.value.activeProfileId)
        assertTrue(memory.state.value.cachedTmdbRecommendations.isEmpty())
        assertEquals(0L, memory.state.value.tmdbRecommendationsCheckedAtMillis)
    }

    @Test
    fun `applyPulledSettings returns STALE when active profile changed in flight`() = runTest {
        installed.emit(listOf(vlc, TvApp("netflix", "Netflix")))
        memory.state.value = SavedState(
            dock = listOf("vlc"),
            settingsUpdatedAtMillis = 5000L,
            profiles = listOf(
                tv.tellypad.core.UserProfile(id = "alex", name = "Alex", data = tv.tellypad.core.ProfileData(dock = listOf("vlc"))),
                tv.tellypad.core.UserProfile(id = "sam", name = "Sam", data = tv.tellypad.core.ProfileData(dock = listOf("netflix"))),
            ),
            activeProfileId = "alex",
        )
        val model = model()
        assertTrue(model.switchProfileNow("sam"))
        runCurrent()

        val result = model.applyPulledSettings(
            bundle = tv.tellypad.core.SettingsBundle(dock = listOf("vlc"), presentFields = setOf("dock")),
            remoteUpdatedAtMillis = 6000L,
            expectedUpdatedAtMillis = 5000L,
            expectedActiveProfileId = "alex",
            checkActiveProfile = true,
        )
        assertEquals(HomeModel.PullApplyResult.STALE, result)
        assertEquals(listOf("netflix"), memory.state.value.dock)
    }

    @Test
    fun `switching profiles resets sports refresh throttle so destination profile fetches immediately`() = runTest {
        val epl = tv.tellypad.core.Sports.categories.first().leagues.first()
        val followed = tv.tellypad.core.FollowedSport(leagueId = epl.id, leagueName = epl.name)
        val sampleEvent = tv.tellypad.core.SportEvent(
            id = "e1",
            leagueId = epl.id,
            leagueName = epl.name,
            name = "Arsenal v Chelsea",
            startMillis = 20_000L,
            state = tv.tellypad.core.SportEvent.State.UPCOMING,
        )
        var fetches = 0
        val source = object : tv.tellypad.data.SportsSource {
            override suspend fun teams(league: tv.tellypad.core.SportLeague) = emptyList<tv.tellypad.core.SportTeam>()
            override suspend fun scoreboard(
                league: tv.tellypad.core.SportLeague,
                saved: List<tv.tellypad.core.SportEvent>,
            ): List<tv.tellypad.core.SportEvent> {
                fetches++
                return listOf(sampleEvent)
            }
            override suspend fun current(league: tv.tellypad.core.SportLeague) = emptyList<tv.tellypad.core.SportEvent>()
        }
        memory.state.value = SavedState(
            followedSports = listOf(followed),
            profiles = listOf(
                tv.tellypad.core.UserProfile(
                    id = "alex",
                    name = "Alex",
                    data = tv.tellypad.core.ProfileData(followedSports = listOf(followed)),
                ),
                tv.tellypad.core.UserProfile(
                    id = "sam",
                    name = "Sam",
                    data = tv.tellypad.core.ProfileData(followedSports = listOf(followed)),
                ),
            ),
            activeProfileId = "alex",
        )
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val model = HomeModel(memory, installed, backgroundScope, { emptyList() }, { true }, now = { 1_000_000_000L })
        backgroundScope.launch(dispatcher) { model.home.collect {} }
        model.shown()
        runCurrent()
        model.refreshSports(source, dispatcher = dispatcher)
        runCurrent()
        assertEquals(1, fetches)

        // Switching to Sam clears the throttle so Sam's empty cache refreshes immediately.
        assertTrue(model.switchProfileNow("sam"))
        runCurrent()
        model.refreshSports(source, dispatcher = dispatcher)
        runCurrent()
        assertEquals(2, fetches)
        assertEquals(listOf(sampleEvent), memory.state.value.cachedSportEvents)
    }

    @Test
    fun `toSettingsBundle is invariant to active profile and syncs all profiles across TVs`() = runTest {
        installed.emit(listOf(vlc, TvApp("netflix", "Netflix")))
        val alexSeries = tv.tellypad.core.FollowedSeries("tv:1", "Alex Show")
        val samSeries = tv.tellypad.core.FollowedSeries("tv:2", "Sam Show")
        memory.state.value = SavedState(
            dock = listOf("vlc"),
            seen = listOf(film),
            followedSeries = listOf(alexSeries),
            settingsUpdatedAtMillis = 5000L,
            profiles = listOf(
                tv.tellypad.core.UserProfile(
                    id = "alex",
                    name = "Alex",
                    colorIndex = 0,
                    data = tv.tellypad.core.ProfileData(dock = listOf("vlc"), seen = listOf(film), followedSeries = listOf(alexSeries)),
                ),
                tv.tellypad.core.UserProfile(
                    id = "sam",
                    name = "Sam",
                    colorIndex = 1,
                    data = tv.tellypad.core.ProfileData(dock = listOf("netflix"), followedSeries = listOf(samSeries)),
                ),
            ),
            activeProfileId = "alex",
        )
        val model = model()
        val bundleBeforeSwitch = memory.state.value.toSettingsBundle()

        // Switching to Sam must produce the exact same portable SettingsBundle (so Sync now never overwrites Sam).
        assertTrue(model.switchProfileNow("sam"))
        runCurrent()
        val bundleAfterSwitch = memory.state.value.toSettingsBundle()
        assertTrue(tv.tellypad.core.SettingsSync.sameContent(bundleBeforeSwitch, bundleAfterSwitch))
        assertEquals(5000L, memory.state.value.settingsUpdatedAtMillis)

        // Reconciling against the outgoing cloud copy while on Sam is NoChange and keeps Sam's dock & follows intact.
        val decision = tv.tellypad.core.SettingsSync.reconcile(
            local = bundleAfterSwitch,
            localUpdatedAtMillis = 5000L,
            remote = tv.tellypad.core.CloudSettings(bundleBeforeSwitch, 5000L),
            nowMillis = 6000L,
        )
        assertEquals(tv.tellypad.core.SyncDecision.NoChange, decision)

        // Encoding & applying onto a second TV syncs both profiles while preserving TV 2's active profile & local seen.
        val encoded = tv.tellypad.core.SettingsBundle.encodeCompact(bundleAfterSwitch)
        val decoded = tv.tellypad.core.SettingsBundle.decode(encoded)!!
        val tv2LocalFilm = film.copy(title = "TV2 Local Show")
        val tv2Before = SavedState(
            dock = listOf("netflix"),
            seen = listOf(tv2LocalFilm),
            profiles = listOf(
                tv.tellypad.core.UserProfile(id = "alex", name = "Alex", colorIndex = 0),
                tv.tellypad.core.UserProfile(id = "sam", name = "Sam", colorIndex = 1, data = tv.tellypad.core.ProfileData(seen = listOf(tv2LocalFilm))),
            ),
            activeProfileId = "sam",
        )
        val tv2After = tv2Before.applying(decoded)
        assertEquals("sam", tv2After.activeProfileId)
        assertEquals(listOf("netflix"), tv2After.dock)
        assertEquals(listOf("tv:2"), tv2After.followedSeries.map { it.tmdbId })
        assertEquals(listOf(tv2LocalFilm), tv2After.seen)
        assertEquals(listOf("vlc"), tv2After.profiles.first { it.id == "alex" }.data.dock)
        assertEquals(listOf("tv:1"), tv2After.profiles.first { it.id == "alex" }.data.followedSeries.map { it.tmdbId })
    }

    @Test
    fun `importSettingsNow preserves existing profile follows while applyPulledSettings restarts Home when active profile is deleted`() = runTest {
        installed.emit(listOf(vlc, TvApp("netflix", "Netflix")))
        val alexFilm = film.copy(title = "Alex Film")
        val samFilm = film.copy(title = "Sam Film")
        val alex = tv.tellypad.core.UserProfile(
            id = "alex",
            name = "Alex",
            colorIndex = 0,
            data = tv.tellypad.core.ProfileData(
                seen = listOf(alexFilm),
                followedSeries = listOf(tv.tellypad.core.FollowedSeries("tv:1", "Severance")),
            ),
        )
        val sam = tv.tellypad.core.UserProfile(
            id = "sam",
            name = "Sam",
            colorIndex = 1,
            data = tv.tellypad.core.ProfileData(
                seen = listOf(samFilm),
                followedSeries = listOf(tv.tellypad.core.FollowedSeries("tv:2", "Andor")),
            ),
        )
        memory.state.value = SavedState(
            seen = listOf(samFilm),
            followedSeries = sam.data.followedSeries,
            profiles = listOf(alex, sam),
            activeProfileId = "sam",
            settingsUpdatedAtMillis = 1000L,
        )
        val model = model()
        assertEquals(listOf(samFilm), model.home.value?.watching)

        // Importing an older export that only lists tv:3 for Sam must keep Sam's existing tv:2 follow.
        val olderExport = tv.tellypad.core.SettingsBundle(
            profiles = listOf(
                alex.toSyncedProfile(),
                tv.tellypad.core.SyncedProfile(
                    id = "sam",
                    name = "Sam",
                    colorIndex = 1,
                    follows = tv.tellypad.core.Follows(
                        series = listOf(tv.tellypad.core.FollowedSeries("tv:3", "Silo")),
                    ).toSynced(),
                ),
            ),
            presentFields = setOf("profiles"),
        )
        assertTrue(model.importSettingsNow(olderExport, updatedAtMillis = 2000L))
        runCurrent()
        assertEquals(setOf("tv:2", "tv:3"), memory.state.value.followedSeries.mapTo(HashSet()) { it.tmdbId })

        // A cloud pull that removes Sam (currently active) switches to Alex and refreshes Home's snapshot immediately.
        val pullWithoutSam = tv.tellypad.core.SettingsBundle(
            profiles = listOf(alex.toSyncedProfile()),
            presentFields = setOf("profiles"),
        )
        val result = model.applyPulledSettings(
            bundle = pullWithoutSam,
            remoteUpdatedAtMillis = 3000L,
            expectedUpdatedAtMillis = 2000L,
            expectedActiveProfileId = "sam",
            checkActiveProfile = true,
        )
        runCurrent()
        assertEquals(HomeModel.PullApplyResult.APPLIED, result)
        assertEquals("alex", memory.state.value.activeProfileId)
        assertEquals(listOf(alexFilm), model.home.value?.watching)
    }

    @Test
    fun `changing shared service, channel, or plan choices invalidates TMDB recommendation caches across inactive profiles`() = runTest {
        installed.emit(listOf(vlc))
        val rec = tv.tellypad.core.RecommendedTitle(
            key = "tmdb:movie/1",
            title = "Dune",
            serviceName = "Netflix",
            packageName = "netflix",
            tmdbId = "movie/1",
        )
        val alex = tv.tellypad.core.UserProfile(
            id = "alex",
            name = "Alex",
            colorIndex = 0,
            data = tv.tellypad.core.ProfileData(
                cachedTmdbRecommendations = listOf(rec),
                tmdbRecommendationsCheckedAtMillis = 900_000L,
            ),
        )
        val sam = tv.tellypad.core.UserProfile(
            id = "sam",
            name = "Sam",
            colorIndex = 1,
            data = tv.tellypad.core.ProfileData(
                cachedTmdbRecommendations = listOf(rec),
                tmdbRecommendationsCheckedAtMillis = 900_000L,
            ),
        )
        memory.state.value = SavedState(
            tmdbRecommendations = true,
            cachedTmdbRecommendations = listOf(rec),
            tmdbRecommendationsCheckedAtMillis = 900_000L,
            profiles = listOf(alex, sam),
            activeProfileId = "sam",
        )
        val model = model()

        // Changing a shared service while on Sam must also invalidate Alex's stashed TMDB cache.
        model.setMine("netflix", mine = false)
        runCurrent()
        assertTrue(memory.state.value.cachedTmdbRecommendations.isEmpty())
        assertEquals(0L, memory.state.value.tmdbRecommendationsCheckedAtMillis)
        assertTrue(model.switchProfileNow("alex"))
        runCurrent()
        assertTrue(memory.state.value.cachedTmdbRecommendations.isEmpty())
        assertEquals(0L, memory.state.value.tmdbRecommendationsCheckedAtMillis)
    }

    @Test
    fun `moveLaterToProfile moves Watch later item to target profile without returning it to active Continue watching`() = runTest {
        installed.emit(listOf(vlc))
        shared = listOf(film)
        val later = WatchLater.from(film).copy(savedAt = 200L)
        val alex = tv.tellypad.core.UserProfile(
            id = "alex",
            name = "Alex",
            colorIndex = 0,
            data = tv.tellypad.core.ProfileData(watchLater = listOf(later)),
        )
        val sam = tv.tellypad.core.UserProfile(id = "sam", name = "Sam", colorIndex = 1)
        memory.state.value = SavedState(
            watchLater = listOf(later),
            profiles = listOf(alex, sam),
            activeProfileId = "alex",
        )
        val model = model()
        assertEquals(listOf("A Film"), model.home.value?.later?.map { it.title })

        model.moveLaterToProfile(later, "sam")
        runCurrent()
        assertEquals(emptyList<Any>(), model.home.value?.later)
        assertEquals(emptyList<Any>(), model.home.value?.watching)

        assertTrue(model.switchProfileNow("sam"))
        model.shown()
        runCurrent()
        assertEquals(listOf("A Film"), model.home.value?.later?.map { it.title })
    }

    @Test
    fun `linked YouTube playlist surfaces in Watch later per profile and removing hides the video`() = runTest {
        installed.emit(listOf(vlc))
        val playlistId = "PL1234567890abcdef"
        val feedSource = object : tv.tellypad.data.YouTubeFeedSource {
            override suspend fun feed(channelId: String) = null
            override suspend fun playlistFeed(playlistId: String) = tv.tellypad.core.YouTubeFeed(
                channelId = playlistId,
                name = "Alex Queue",
                videos = listOf(
                    tv.tellypad.core.YouTubeChannelVideo("aaaaaaaaaaa", "First Video", publishedAtMillis = 5000L),
                    tv.tellypad.core.YouTubeChannelVideo("bbbbbbbbbbb", "Second Video", publishedAtMillis = 4000L),
                ),
            )
        }
        val alex = tv.tellypad.core.UserProfile(id = "alex", name = "Alex", colorIndex = 0)
        val sam = tv.tellypad.core.UserProfile(id = "sam", name = "Sam", colorIndex = 1)
        memory.state.value = SavedState(profiles = listOf(alex, sam), activeProfileId = "alex")
        val model = model()

        model.setYouTubePlaylist(playlistId)
        runCurrent()
        model.refreshYouTubePlaylist(feedSource, force = true, dispatcher = UnconfinedTestDispatcher(testScheduler))
        runCurrent()
        model.shown()
        runCurrent()

        assertEquals(listOf("First Video", "Second Video"), model.home.value?.later?.map { it.title })
        assertEquals("Alex Queue", memory.state.value.youtubePlaylistName)

        // Removing a playlist video hides it immediately from Alex's Watch later.
        model.removeFromWatchLater(WatchLater.videoKey("aaaaaaaaaaa"))
        runCurrent()
        assertEquals(listOf("Second Video"), model.home.value?.later?.map { it.title })

        // Finishing a playlist video remembers it so it doesn't reappear on the next Home visit.
        model.sawPlaying(
            WatchItem(
                packageName = "com.google.android.youtube.tv",
                title = "Second Video",
                positionMillis = 60_000L,
                durationMillis = 60_000L,
                link = "https://www.youtube.com/watch?v=bbbbbbbbbbb",
            ),
        )
        runCurrent()
        model.shown()
        runCurrent()
        assertEquals(emptyList<Any>(), model.home.value?.later)

        // Switching to Sam does not show Alex's playlist.
        assertTrue(model.switchProfileNow("sam"))
        model.shown()
        runCurrent()
        assertEquals(emptyList<Any>(), model.home.value?.later)
    }

    @Test
    fun `non-forced refreshYouTubePlaylist does not cancel an in-flight forced playlist refresh`() = runTest {
        val playlistId = "PL1234567890abcdef"
        val gate = kotlinx.coroutines.CompletableDeferred<tv.tellypad.core.YouTubeFeed>()
        var fetches = 0
        val feedSource = object : tv.tellypad.data.YouTubeFeedSource {
            override suspend fun feed(channelId: String) = null
            override suspend fun playlistFeed(playlistId: String): tv.tellypad.core.YouTubeFeed {
                fetches++
                return gate.await()
            }
        }
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        memory.state.value = SavedState(
            youtubePlaylistId = playlistId,
            youtubePlaylistCheckedAtMillis = 900L,
        )
        val model = model()

        // Forced refresh (e.g. re-saving playlist in Settings) starts while checkedAtMillis is recent.
        model.refreshYouTubePlaylist(feedSource, force = true, dispatcher = dispatcher)
        runCurrent()
        assertEquals(1, fetches)

        // Returning to Home triggers a non-forced refresh; it must not cancel the in-flight forced fetch.
        model.refreshYouTubePlaylist(feedSource, force = false, dispatcher = dispatcher)
        runCurrent()
        assertEquals(1, fetches)

        gate.complete(
            tv.tellypad.core.YouTubeFeed(
                channelId = playlistId,
                name = "Evening Queue",
                videos = listOf(tv.tellypad.core.YouTubeChannelVideo("ccccccccccc", "Third Video", publishedAtMillis = 6000L)),
            ),
        )
        runCurrent()

        assertEquals("Evening Queue", memory.state.value.youtubePlaylistName)
        assertEquals(listOf("Third Video"), memory.state.value.cachedPlaylistVideos.map { it.title })
    }

    @Test
    fun `refreshFollowing with forceAll refreshes recently checked series and resists non-forced cancellation`() = runTest {
        val series = tv.tellypad.core.FollowedSeries("tv/1", "Severance", packageName = "atv", checkedAtMillis = 900L)
        memory.state.value = SavedState(followedSeries = listOf(series))
        val gate = kotlinx.coroutines.CompletableDeferred<tv.tellypad.core.TitleDetails>()
        var fetches = 0
        val source = object : tv.tellypad.data.TitleSource {
            override suspend fun search(query: String) = emptyList<tv.tellypad.core.Title>()
            override suspend fun details(id: String) = throw UnsupportedOperationException()
            override suspend fun freshDetails(id: String): tv.tellypad.core.TitleDetails {
                fetches++
                return gate.await()
            }
        }
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val model = model()
        val watchable = tv.tellypad.core.Watchable(home = "US")

        model.refreshFollowing(source, watchable, forceAll = true, dispatcher = dispatcher)
        runCurrent()
        assertEquals(1, fetches)

        // A concurrent non-forced refresh from Home must not cancel the in-flight forced refresh.
        model.refreshFollowing(source, watchable, dispatcher = dispatcher)
        runCurrent()
        assertEquals(1, fetches)

        gate.complete(
            tv.tellypad.core.TitleDetails(
                lastEpisode = tv.tellypad.core.EpisodeInfo(2, 1, "Ep 1", "2026-01-17"),
                nextEpisode = tv.tellypad.core.EpisodeInfo(2, 2, "Ep 2", "2026-01-24"),
            ),
        )
        runCurrent()

        val updated = memory.state.value.followedSeries.single()
        assertEquals("2026-01-17", updated.lastEpisode?.airDate)
        assertEquals("2026-01-24", updated.nextEpisode?.airDate)
    }

    @Test
    fun `shared Android TV watchlist rows surface in Watch later, stay out of Continue watching, and hide on remove`() = runTest {
        val hulu = TvApp("com.hulu.livingroomplus", "Hulu")
        installed.emit(listOf(hulu))
        val watchlistFilm = WatchItem(
            packageName = hulu.packageName,
            title = "Prey",
            at = 500L,
            link = "hulu://prey",
            isMovie = true,
            isWatchlist = true,
        )
        val partWatched = WatchItem(
            packageName = hulu.packageName,
            title = "The Bear",
            positionMillis = 120_000L,
            durationMillis = 1_800_000L,
            at = 400L,
            isMovie = false,
            isWatchlist = false,
        )
        val savedOwn = WatchLater.from(tv.tellypad.core.Title("movie/1", "Saved Own"), null).copy(savedAt = 300L)
        memory.state.value = SavedState(watchLater = listOf(savedOwn))
        shared = listOf(watchlistFilm, partWatched)
        val model = model()

        model.shown()
        runCurrent()

        assertEquals(listOf("The Bear"), model.home.value?.watching?.map { it.title })
        // User-saved item comes before shared watchlist item.
        assertEquals(listOf("Saved Own", "Prey"), model.home.value?.later?.map { it.title })
        assertTrue(WatchLater.key(watchlistFilm) in model.home.value?.laterKeys.orEmpty())

        // Removing the shared watchlist item hides it immediately and keeps it hidden on the next visit.
        model.removeFromWatchLater(WatchLater.key(watchlistFilm))
        runCurrent()
        assertEquals(listOf("Saved Own"), model.home.value?.later?.map { it.title })

        model.shown()
        runCurrent()
        assertEquals(listOf("Saved Own"), model.home.value?.later?.map { it.title })

        // Completing playback of a shared watchlist item keeps it off Watch later even after Continue watching drops it.
        val yt = TvApp("com.google.android.youtube.tv", "YouTube")
        installed.emit(listOf(hulu, yt))
        val ytWatchlist = WatchItem(
            packageName = yt.packageName,
            title = "Shared YT Video",
            at = 600L,
            link = "https://www.youtube.com/watch?v=ccccccccccc",
            isWatchlist = true,
        )
        memory.state.value = SavedState(
            watchLater = listOf(savedOwn),
            youtubePlaylistId = "PL123",
            cachedPlaylistVideos = listOf(
                tv.tellypad.core.YouTubeChannelVideo(
                    id = "ccccccccccc",
                    title = "Shared YT Video (Playlist)",
                    publishedAtMillis = 600L,
                ),
            ),
        )
        shared = listOf(ytWatchlist)
        model.shown()
        runCurrent()
        // Shared YouTube watchlist item is not duplicated by the linked playlist video with the same ID.
        assertEquals(listOf("Saved Own", "Shared YT Video"), model.home.value?.later?.map { it.title })

        // Removing the shared YouTube watchlist item also hides the matching linked playlist video.
        model.removeFromWatchLater(WatchLater.key(ytWatchlist))
        runCurrent()
        assertEquals(listOf("Saved Own"), model.home.value?.later?.map { it.title })

        // Finishing playback via sawPlaying hides an unchanged shared watchlist item on subsequent visits.
        val ytWatchlist2 = ytWatchlist.copy(title = "Shared YT Video 2", link = "https://www.youtube.com/watch?v=ddddddddddd")
        shared = listOf(ytWatchlist2)
        model.shown()
        runCurrent()
        assertEquals(listOf("Saved Own", "Shared YT Video 2"), model.home.value?.later?.map { it.title })

        model.sawPlaying(
            WatchItem(
                packageName = yt.packageName,
                title = "Shared YT Video 2",
                positionMillis = 1_200_000L,
                durationMillis = 1_200_000L,
                at = 700L,
                link = "https://www.youtube.com/watch?v=ddddddddddd",
            ),
        )
        runCurrent()
        // Home holds still during the current visit; the started/completed watchlist item leaves on the next visit.
        assertEquals(listOf("Saved Own", "Shared YT Video 2"), model.home.value?.later?.map { it.title })
        model.shown()
        runCurrent()
        assertEquals(listOf("Saved Own"), model.home.value?.later?.map { it.title })
    }

    @Test
    fun `moving Continue watching item to another profile takes effect immediately after deferred watchlist hide`() = runTest {
        val hulu = TvApp("com.hulu.livingroomplus", "Hulu")
        installed.emit(listOf(hulu))
        val watchlistEntry = WatchItem(
            packageName = hulu.packageName,
            title = "Shared Show",
            at = 100L,
            isWatchlist = true,
        )
        val watchingEntry = WatchItem(
            packageName = hulu.packageName,
            title = "Shared Show",
            positionMillis = 300_000L,
            durationMillis = 1_800_000L,
            at = 500L,
        )
        val alex = tv.tellypad.core.UserProfile(id = "alex", name = "Alex")
        val sam = tv.tellypad.core.UserProfile(id = "sam", name = "Sam")
        memory.state.value = SavedState(
            apps = listOf(hulu),
            profiles = listOf(alex, sam),
            activeProfileId = "alex",
        )
        shared = listOf(watchlistEntry, watchingEntry)
        val model = model()
        model.shown()
        runCurrent()
        assertEquals(listOf("Shared Show"), model.home.value?.watching?.map { it.title })

        model.moveWatchingToProfile(watchingEntry, "sam")
        runCurrent()
        assertEquals(emptyList<String>(), model.home.value?.watching?.map { it.title })
    }

    @Test
    fun `refreshTmdbRecommendations backfills Movies from wellRated discover when trending movies are not on Your services`() = runTest {
        val netflix = TvApp("com.netflix.ninja", "Netflix")
        installed.emit(listOf(netflix))
        memory.state.value = SavedState(
            apps = listOf(netflix),
            tmdbRecommendations = true,
        )
        val model = model()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val onNetflix = tv.tellypad.core.TitleDetails(
            offers = listOf(tv.tellypad.core.Offer(country = "GB", provider = "Netflix", included = true)),
        )
        val inTheatersOnly = tv.tellypad.core.TitleDetails()
        val source = object : tv.tellypad.data.TitleSource {
            override suspend fun search(query: String): List<tv.tellypad.core.Title> = emptyList()
            override suspend fun trendingMovies(): List<tv.tellypad.core.Title> = listOf(
                tv.tellypad.core.Title("movie/1", "Theater Film"),
                tv.tellypad.core.Title("movie/2", "Trending Netflix Film"),
            )
            override suspend fun trendingShows(): List<tv.tellypad.core.Title> = listOf(
                tv.tellypad.core.Title("tv/10", "Trending Show"),
            )
            override suspend fun wellRated(
                serviceIds: Set<String>,
                country: String,
                plans: Set<String>,
                channels: Set<String>,
                isMovie: Boolean,
                page: Int,
            ): tv.tellypad.core.TitlePage = if (isMovie) {
                tv.tellypad.core.TitlePage(
                    titles = listOf(
                        tv.tellypad.core.Title("movie/2", "Trending Netflix Film"),
                        tv.tellypad.core.Title("movie/3", "Discovered Netflix Film A"),
                        tv.tellypad.core.Title("movie/4", "Discovered Netflix Film B"),
                    ),
                    pages = 1,
                )
            } else {
                tv.tellypad.core.TitlePage(
                    titles = listOf(tv.tellypad.core.Title("tv/11", "Discovered Netflix Show")),
                    pages = 1,
                )
            }
            override suspend fun details(id: String): tv.tellypad.core.TitleDetails = when (id) {
                "movie/1" -> inTheatersOnly
                else -> onNetflix
            }
        }
        val watchable = tv.tellypad.core.Watchable(
            home = "GB",
            packages = mapOf("netflix" to netflix.packageName),
        )

        model.refreshTmdbRecommendations(source, watchable, force = true, dispatcher = dispatcher)
        runCurrent()

        val cached = memory.state.value.cachedTmdbRecommendations
        val movies = cached.filter { it.tmdbId?.startsWith("movie/") == true }.map { it.title }
        val shows = cached.filter { it.tmdbId?.startsWith("tv/") == true }.map { it.title }
        assertEquals(listOf("Trending Netflix Film", "Discovered Netflix Film A", "Discovered Netflix Film B"), movies)
        assertEquals(listOf("Trending Show", "Discovered Netflix Show"), shows)
    }

    @Test
    fun `setHideScrolledVideos persists and hideVideos hides uploads and recommendations atomically`() = runTest {
        val yt = TvApp("com.google.android.youtube.tv", "YouTube")
        val channel = tv.tellypad.core.FollowedYouTubeChannel(
            channelId = "UC1234567890123456789012",
            name = "Tech Talk",
            latestVideos = listOf(
                tv.tellypad.core.YouTubeChannelVideo("aaaaaaaaaaa", "Video A", 900L),
                tv.tellypad.core.YouTubeChannelVideo("bbbbbbbbbbb", "Video B", 800L),
            ),
        )
        val rec = tv.tellypad.core.RecommendedTitle(
            key = "rec/shared/video/com.google.android.youtube.tv/ccccccccccc",
            title = "Clip C",
            packageName = yt.packageName,
            serviceName = "YouTube",
            directLink = "https://www.youtube.com/watch?v=ccccccccccc",
        )
        memory.state.value = SavedState(followedYouTubeChannels = listOf(channel))
        installed.emit(listOf(yt))
        val model = model()

        assertTrue(memory.state.value.hideScrolledVideos)
        assertEquals(tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE, memory.state.value.effectiveHideScrolledMode)
        model.setHideScrolledVideos(false)
        runCurrent()
        assertFalse(memory.state.value.hideScrolledVideos)
        assertEquals(tv.tellypad.core.HideScrolledMode.OFF, memory.state.value.effectiveHideScrolledMode)
        model.setHideScrolledVideos(true)
        runCurrent()
        assertTrue(memory.state.value.hideScrolledVideos)
        assertEquals(tv.tellypad.core.HideScrolledMode.WHEN_YOU_LEAVE, memory.state.value.effectiveHideScrolledMode)
        model.setHideScrolledMode(tv.tellypad.core.HideScrolledMode.RIGHT_AWAY)
        runCurrent()
        assertTrue(memory.state.value.hideScrolledVideos)
        assertEquals(tv.tellypad.core.HideScrolledMode.RIGHT_AWAY, memory.state.value.effectiveHideScrolledMode)

        model.hideVideos(listOf("aaaaaaaaaaa"), listOf(rec), deferInView = true)
        runCurrent()
        assertTrue("aaaaaaaaaaa" in memory.state.value.hiddenYouTubeVideos)
        assertTrue(rec.key in memory.state.value.hiddenRecommendations)
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), model.home.value?.youtubeUpdates?.map { it.video.id })

        // Unhiding a deferred upload or recommendation removes it from hidden state and deferral.
        model.unhideYouTubeVideo("aaaaaaaaaaa")
        model.unhideRecommendation(rec)
        runCurrent()
        assertFalse("aaaaaaaaaaa" in memory.state.value.hiddenYouTubeVideos)
        assertFalse(rec.key in memory.state.value.hiddenRecommendations)
        model.flushScrolledHides()
        runCurrent()
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), model.home.value?.youtubeUpdates?.map { it.video.id })

        // Explicitly hiding a deferred upload removes it immediately without waiting for a flush.
        model.hideVideos(listOf("aaaaaaaaaaa"), emptyList(), deferInView = true)
        runCurrent()
        model.hideYouTubeVideo("aaaaaaaaaaa")
        runCurrent()
        assertEquals(listOf("bbbbbbbbbbb"), model.home.value?.youtubeUpdates?.map { it.video.id })

        // Flushing deferred hides also removes deferred uploads.
        model.hideVideos(listOf("bbbbbbbbbbb"), emptyList(), deferInView = true)
        runCurrent()
        assertEquals(listOf("bbbbbbbbbbb"), model.home.value?.youtubeUpdates?.map { it.video.id })
        model.flushScrolledHides()
        runCurrent()
        assertEquals(emptyList<String>(), model.home.value?.youtubeUpdates?.map { it.video.id })
    }

    @Test
    fun `deferred Watch later toggle keeps uploads, watching, and later items in place until flushed`() = runTest {
        val yt = TvApp("com.google.android.youtube.tv", "YouTube")
        val videoA = tv.tellypad.core.YouTubeChannelVideo("aaaaaaaaaaa", "Video A", 900L)
        val videoB = tv.tellypad.core.YouTubeChannelVideo("bbbbbbbbbbb", "Video B", 800L)
        val channel = tv.tellypad.core.FollowedYouTubeChannel("UC1234567890123456789012", "Tech Talk", listOf(videoA, videoB), 1_000L)
        val existingLater1 = WatchLater.from(tv.tellypad.core.YouTubeVideo("ccccccccccc", "Saved 1", "Ch", null)).copy(savedAt = 500L)
        val existingLater2 = WatchLater.from(tv.tellypad.core.YouTubeVideo("ddddddddddd", "Saved 2", "Ch", null)).copy(savedAt = 400L)
        val rec = tv.tellypad.core.RecommendedTitle(
            key = "rec/tmdb/movie/42",
            title = "Movie 42",
            packageName = "com.netflix.ninja",
            serviceName = "Netflix",
            tmdbId = "movie/42",
        )
        memory.state.value = SavedState(
            followedYouTubeChannels = listOf(channel),
            watchLater = listOf(existingLater1, existingLater2),
        )
        installed.emit(listOf(yt, vlc))
        shared = listOf(film)
        val model = model()

        val uploadA = model.home.value!!.youtubeUpdates.first { it.video.id == "aaaaaaaaaaa" }
        val uploadLater = WatchLater.from(uploadA.toYouTubeVideo())
        val filmLater = WatchLater.from(film)
        val recLater = WatchLater.from(rec)

        // Saving with deferInView keeps upload, Continue watching, and recommendation in place while marking laterKeys.
        model.watchLater(uploadLater, deferInView = true)
        model.watchLater(filmLater, deferInView = true)
        model.watchLater(recLater, deferInView = true)
        runCurrent()
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), model.home.value?.youtubeUpdates?.map { it.video.id })
        assertEquals(listOf(film), model.home.value?.watching)
        assertEquals(listOf(existingLater1.key, existingLater2.key), model.home.value?.later?.map { it.key })
        assertTrue(uploadLater.key in model.home.value!!.laterKeys)
        assertTrue(filmLater.key in model.home.value!!.laterKeys)
        assertTrue(recLater.key in model.home.value!!.laterKeys)
        assertFalse(uploadLater.key in model.home.value!!.movedLaterKeys)
        assertFalse(filmLater.key in model.home.value!!.movedLaterKeys)
        assertFalse(recLater.key in model.home.value!!.movedLaterKeys)

        // Toggling Watch later off in view keeps the card in place both before and after the async write completes.
        model.removeFromWatchLater(filmLater.key, deferInView = true)
        assertEquals(listOf(film), model.home.value?.watching)
        assertEquals(listOf(existingLater1.key, existingLater2.key), model.home.value?.later?.map { it.key })
        runCurrent()
        assertEquals(listOf(film), model.home.value?.watching)
        assertFalse(filmLater.key in model.home.value!!.laterKeys)
        assertFalse(filmLater.key in model.home.value!!.movedLaterKeys)

        // Calling watchLater with deferInView on an already-visible saved card leaves it visible in place.
        model.watchLater(existingLater1, deferInView = true)
        runCurrent()
        assertEquals(listOf(existingLater1.key, existingLater2.key), model.home.value?.later?.map { it.key })
        assertTrue(existingLater1.key in model.home.value!!.laterKeys)

        // Removing the second existing Watch later card with deferInView keeps it at index 1 with bookmark off.
        model.removeFromWatchLater(existingLater2.key, deferInView = true)
        runCurrent()
        assertEquals(listOf(existingLater1.key, existingLater2.key), model.home.value?.later?.map { it.key })
        assertFalse(existingLater2.key in model.home.value!!.laterKeys)
        assertTrue(existingLater2.key in model.home.value!!.deferredLaterRemovalKeys)
        assertTrue(existingLater2.key in model.home.value!!.movedLaterKeys)

        // Toggling that second Watch later card back on restores its bookmark WITHOUT jumping ahead of existingLater1.
        model.watchLater(existingLater2, deferInView = true)
        runCurrent()
        assertEquals(listOf(existingLater1.key, existingLater2.key), model.home.value?.later?.map { it.key })
        assertTrue(existingLater2.key in model.home.value!!.laterKeys)
        assertFalse(existingLater2.key in model.home.value!!.deferredLaterRemovalKeys)

        // Moving a deferred-restored Watch later card to another profile removes it from the active profile immediately.
        val otherProfile = tv.tellypad.core.UserProfile("sam", "Sam")
        memory.state.value = memory.state.value.copy(
            profiles = listOf(tv.tellypad.core.UserProfile(tv.tellypad.core.Profiles.DEFAULT_ID, "Default"), otherProfile),
        )
        runCurrent()
        model.moveLaterToProfile(existingLater2, otherProfile.id)
        runCurrent()
        assertFalse(existingLater2.key in model.home.value!!.later.map { it.key })

        // Flushing applies remaining deferred saves cleanly.
        model.flushScrolledHides()
        runCurrent()
        assertEquals(listOf("bbbbbbbbbbb"), model.home.value?.youtubeUpdates?.map { it.video.id })
        assertTrue(uploadLater.key in model.home.value!!.later.map { it.key })
        assertTrue(recLater.key in model.home.value!!.movedLaterKeys)
        assertFalse(existingLater2.key in model.home.value!!.later.map { it.key })
        assertTrue(existingLater1.key in model.home.value!!.later.map { it.key })
    }

    @Test
    fun `returning from watching a video keeps it visible for that visit then hides it on the next visit`() = runTest {
        val yt = TvApp("com.google.android.youtube.tv", "YouTube")
        val videoA = tv.tellypad.core.YouTubeChannelVideo("aaaaaaaaaaa", "Video A", 900L)
        val videoB = tv.tellypad.core.YouTubeChannelVideo("bbbbbbbbbbb", "Video B", 800L)
        val channel = tv.tellypad.core.FollowedYouTubeChannel(
            channelId = "UC1234567890123456789012",
            name = "Tech Talk",
            latestVideos = listOf(videoA, videoB),
        )
        memory.state.value = SavedState(followedYouTubeChannels = listOf(channel))
        installed.emit(listOf(yt))
        val model = model()

        // User opens Video A and finishes watching it in YouTube.
        model.rememberOpenedVideo(tv.tellypad.core.OpenedVideo.fromUpload(tv.tellypad.core.FollowedYouTubeUpdate(channel, videoA)))
        model.sawPlaying(
            WatchItem(
                packageName = yt.packageName,
                title = "Video A",
                positionMillis = 590_000L,
                durationMillis = 600_000L,
                at = 1_000L,
                link = "https://www.youtube.com/watch?v=aaaaaaaaaaa",
                channel = "Tech Talk",
            ),
        )
        runCurrent()
        assertTrue("aaaaaaaaaaa" in memory.state.value.hiddenYouTubeVideos)

        // Coming back to Home keeps Video A visible so the user can save or share it.
        model.shown()
        runCurrent()
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), model.home.value?.youtubeUpdates?.map { it.video.id })

        // On the following visit (without re-opening Video A), it goes away.
        model.shown()
        runCurrent()
        assertEquals(listOf("bbbbbbbbbbb"), model.home.value?.youtubeUpdates?.map { it.video.id })
    }

    @Test
    fun `flushScrolledHides removes a finished kept video on page close or Home press`() = runTest {
        val yt = TvApp("com.google.android.youtube.tv", "YouTube")
        val videoA = tv.tellypad.core.YouTubeChannelVideo("aaaaaaaaaaa", "Video A", 900L)
        val videoB = tv.tellypad.core.YouTubeChannelVideo("bbbbbbbbbbb", "Video B", 800L)
        val channel = tv.tellypad.core.FollowedYouTubeChannel(
            channelId = "UC1234567890123456789012",
            name = "Tech Talk",
            latestVideos = listOf(videoA, videoB),
        )
        memory.state.value = SavedState(followedYouTubeChannels = listOf(channel))
        installed.emit(listOf(yt))
        val model = model()

        // User opens Video A and finishes watching it in YouTube.
        model.rememberOpenedVideo(tv.tellypad.core.OpenedVideo.fromUpload(tv.tellypad.core.FollowedYouTubeUpdate(channel, videoA)))
        model.sawPlaying(
            WatchItem(
                packageName = yt.packageName,
                title = "Video A",
                positionMillis = 590_000L,
                durationMillis = 600_000L,
                at = 1_000L,
                link = "https://www.youtube.com/watch?v=aaaaaaaaaaa",
                channel = "Tech Talk",
            ),
        )
        runCurrent()
        model.shown()
        runCurrent()
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), model.home.value?.youtubeUpdates?.map { it.video.id })
        assertEquals(setOf("aaaaaaaaaaa"), model.home.value?.watchedUploadIds)

        // Ordinary focus restoration (includeWatched = false) keeps the watched card in place.
        model.flushScrolledHides()
        runCurrent()
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), model.home.value?.youtubeUpdates?.map { it.video.id })

        // Closing the page or pressing Home (includeWatched = true) flushes the watched kept video.
        model.flushScrolledHides(includeWatched = true)
        runCurrent()
        assertEquals(listOf("bbbbbbbbbbb"), model.home.value?.youtubeUpdates?.map { it.video.id })
    }

    @Test
    fun `explicitly hiding or scrolling past a just-watched video on return hides it right away`() = runTest {
        val yt = TvApp("com.google.android.youtube.tv", "YouTube")
        val videoA = tv.tellypad.core.YouTubeChannelVideo("aaaaaaaaaaa", "Video A", 900L)
        val channel = tv.tellypad.core.FollowedYouTubeChannel(
            channelId = "UC1234567890123456789012",
            name = "Tech Talk",
            latestVideos = listOf(videoA),
        )
        val clip = tv.tellypad.core.SharedProgram(
            packageName = yt.packageName,
            title = "Recommended Clip",
            link = "https://www.youtube.com/watch?v=ddddddddddd",
            isClip = true,
            included = true,
        )
        memory.state.value = SavedState(followedYouTubeChannels = listOf(channel))
        installed.emit(listOf(yt))
        val model = model()

        model.rememberOpenedVideo(tv.tellypad.core.OpenedVideo.fromUpload(tv.tellypad.core.FollowedYouTubeUpdate(channel, videoA)))
        model.sawPlaying(
            WatchItem(
                packageName = yt.packageName,
                title = "Video A",
                positionMillis = 590_000L,
                durationMillis = 600_000L,
                at = 1_000L,
                link = "https://www.youtube.com/watch?v=aaaaaaaaaaa",
                channel = "Tech Talk",
            ),
        )
        runCurrent()
        model.shown()
        runCurrent()
        assertEquals(listOf("aaaaaaaaaaa"), model.home.value?.youtubeUpdates?.map { it.video.id })

        // Moving past or hiding it during the return visit removes it immediately.
        model.hideVideos(listOf("aaaaaaaaaaa"), emptyList())
        runCurrent()
        assertEquals(emptyList<String>(), model.home.value?.youtubeUpdates?.map { it.video.id })

        // Recommended video finished during playback also stays visible on the return visit.
        val watchable = tv.tellypad.core.Watchable(home = "GB", packages = mapOf("youtube" to yt.packageName, "netflix" to netflix.packageName))
        val initialRecs = recommendedOnHome(model.home.value!!, memory.state.value, watchable, listOf(clip))
        val recItem = initialRecs.single()
        model.rememberOpenedVideo(tv.tellypad.core.OpenedVideo.fromRecommendation(recItem))
        model.sawPlaying(
            WatchItem(
                packageName = yt.packageName,
                title = "Recommended Clip",
                positionMillis = 590_000L,
                durationMillis = 600_000L,
                at = 1_000L,
                link = "https://www.youtube.com/watch?v=ddddddddddd",
            ),
        )
        runCurrent()
        model.shown()
        runCurrent()
        assertEquals(
            listOf(recItem.key),
            recommendedOnHome(model.home.value!!, memory.state.value, watchable, listOf(clip)).map { it.key },
        )

        // Next visit hides the finished recommended video.
        model.shown()
        runCurrent()
        assertEquals(
            emptyList<String>(),
            recommendedOnHome(model.home.value!!, memory.state.value, watchable, listOf(clip)).map { it.key },
        )

        // Recommended movie finished during playback also stays visible on the return visit, then hides on the next.
        val movieProgram = tv.tellypad.core.SharedProgram(
            packageName = netflix.packageName,
            title = "Great Film",
            isMovie = true,
            included = true,
        )
        installed.emit(listOf(yt, netflix))
        runCurrent()
        val movieRec = recommendedOnHome(model.home.value!!, memory.state.value, watchable, listOf(movieProgram)).single()
        model.rememberOpenedVideo(tv.tellypad.core.OpenedVideo.fromRecommendation(movieRec))
        model.sawPlaying(
            WatchItem(
                packageName = netflix.packageName,
                title = "Great Film",
                positionMillis = 5_800_000L,
                durationMillis = 6_000_000L,
                at = 2_000L,
                isMovie = true,
            ),
        )
        runCurrent()
        model.shown()
        runCurrent()
        assertEquals(
            listOf(movieRec.key),
            recommendedOnHome(model.home.value!!, memory.state.value, watchable, listOf(movieProgram)).map { it.key },
        )
        model.shown()
        runCurrent()
        assertEquals(
            emptyList<String>(),
            recommendedOnHome(model.home.value!!, memory.state.value, watchable, listOf(movieProgram)).map { it.key },
        )
    }

    @Test
    fun `favorite channels and hidden channels stay separate per profile and import per profile`() = runTest {
        val model = model()
        model.setFavoriteChannel("bbc-one", favorite = true)
        model.hideChannel("cbbc")
        runCurrent()
        assertEquals(listOf("bbc-one"), memory.state.value.favoriteChannels)
        assertEquals(setOf("cbbc"), memory.state.value.hiddenChannels)

        assertTrue(model.addProfileNow("Sam", defaultName = "Alex"))
        val sam = memory.state.value.profiles.first { it.name == "Sam" }
        assertTrue(model.switchProfileNow(sam.id))
        assertEquals(emptyList<String>(), memory.state.value.favoriteChannels)
        assertEquals(emptySet<String>(), memory.state.value.hiddenChannels)

        model.setFavoriteChannel("cbbc", favorite = true)
        model.hideChannel("bbc-news")
        runCurrent()
        assertEquals(listOf("cbbc"), memory.state.value.favoriteChannels)

        val bundle = memory.state.value.toSettingsBundle()
        assertEquals(listOf("bbc-one"), bundle.favoriteChannels)
        assertEquals(listOf("bbc-one"), bundle.profiles!!.first { it.id == tv.tellypad.core.Profiles.DEFAULT_ID }.favoriteChannels)
        assertEquals(listOf("cbbc"), bundle.profiles!!.first { it.id == sam.id }.favoriteChannels)

        assertTrue(model.switchProfileNow(tv.tellypad.core.Profiles.DEFAULT_ID))
        assertEquals(listOf("bbc-one"), memory.state.value.favoriteChannels)
        assertEquals(setOf("cbbc"), memory.state.value.hiddenChannels)

        // Importing a multi-profile file adds to each profile's favorite channels without dropping existing ones.
        val incoming = bundle.copy(
            favoriteChannels = listOf("itv1"),
            profiles = listOf(
                bundle.profiles!!.first { it.id == tv.tellypad.core.Profiles.DEFAULT_ID }.copy(favoriteChannels = listOf("itv1")),
                bundle.profiles!!.first { it.id == sam.id }.copy(favoriteChannels = listOf("cbeebies")),
            ),
        )
        assertTrue(model.importSettingsNow(incoming))
        assertEquals(listOf("bbc-one", "itv1"), memory.state.value.favoriteChannels)
        assertTrue(model.switchProfileNow(sam.id))
        assertEquals(listOf("cbbc", "cbeebies"), memory.state.value.favoriteChannels)

        // Importing a single-user file (no profiles) while a non-primary profile is active merges with the active profile's favorites.
        val singleUserIncoming = tv.tellypad.core.SettingsBundle(
            favoriteChannels = listOf("five"),
            presentFields = setOf("favoriteChannels"),
        )
        assertTrue(model.importSettingsNow(singleUserIncoming))
        assertEquals(listOf("cbbc", "cbeebies", "five"), memory.state.value.favoriteChannels)
        assertTrue(model.switchProfileNow(tv.tellypad.core.Profiles.DEFAULT_ID))
        assertEquals(listOf("bbc-one", "itv1"), memory.state.value.favoriteChannels)
    }
}
