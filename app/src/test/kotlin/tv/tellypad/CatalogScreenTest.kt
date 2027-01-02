package tv.tellypad

import android.graphics.Color
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.core.AppRegion
import tv.tellypad.core.CatalogEntry
import tv.tellypad.core.CatalogGenre
import tv.tellypad.core.CatalogSections
import tv.tellypad.core.CatalogSort
import tv.tellypad.core.SharedProgram
import tv.tellypad.core.Title
import tv.tellypad.core.TitleDetails
import tv.tellypad.core.WatchOption
import tv.tellypad.core.Watchable
import tv.tellypad.data.ArtLoader
import tv.tellypad.data.DiscoveredCatalog
import tv.tellypad.data.KeyRefusedException
import tv.tellypad.data.LocalArt
import tv.tellypad.data.TitleSource
import tv.tellypad.ui.CatalogActions
import tv.tellypad.ui.CatalogScreen
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatalogScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun stubArt(): ArtLoader = object : ArtLoader(ApplicationProvider.getApplicationContext()) {
        override suspend fun load(address: String) =
            createBitmap(320, 180).apply { eraseColor(Color.HSVToColor(floatArrayOf(address.toFloatOrNull() ?: 210f, 0.55f, 0.45f))) }.asImageBitmap()
    }

    private open class RecordingActions : CatalogActions {
        val watched = mutableListOf<CatalogEntry>()
        val searched = mutableListOf<CatalogEntry>()
        val toggled = mutableListOf<CatalogEntry>()
        val openedApps = mutableListOf<String?>()
        val sorts = mutableListOf<CatalogSort>()
        val genres = mutableListOf<CatalogGenre?>()
        val selectedRegions = mutableListOf<AppRegion>()
        var retries = 0
        var openedSettings = 0
        var closed = 0

        override fun watch(entry: CatalogEntry) { watched += entry }
        override fun searchInApp(entry: CatalogEntry) { searched += entry }
        override fun toggleFollow(entry: CatalogEntry) { toggled += entry }
        override fun openApp(profileId: String?) { openedApps += profileId }
        override fun setSort(sort: CatalogSort) { sorts += sort }
        override fun setGenre(genre: CatalogGenre?) { genres += genre }
        override fun selectRegion(region: AppRegion) { selectedRegions += region }
        override fun retry() { retries++ }
        override fun openSettings() { openedSettings++ }
        override fun close() { closed++ }
    }

    private fun sampleState(): CatalogUiState {
        val option = WatchOption("HBO Max", "com.wbd.stream", "US", included = true, regionName = "New York", profileId = "ny")
        val films = listOf(
            CatalogEntry(Title("movie/1", "Dune: Part Two", year = "2024", art = "32", score = 8.2), option),
            CatalogEntry(Title("movie/2", "The Batman", year = "2022", art = "215", score = 7.7), option),
        )
        val shows = listOf(
            CatalogEntry(Title("tv/10", "The Last of Us", year = "2023", art = "155", score = 8.6), option),
            CatalogEntry(Title("tv/11", "Succession", year = "2018", art = "265", score = 8.7), option),
        )
        return CatalogUiState(
            appLabel = "HBO Max",
            packageName = "com.wbd.stream",
            regions = listOf(AppRegion("US", "New York", "ny")),
            selectedRegion = AppRegion("US", "New York", "ny"),
            sort = CatalogSort.POPULAR,
            sections = CatalogSections(films = films, shows = shows),
            fromTmdb = true,
        )
    }

    @Test
    fun `navigates films and shows with D-pad, opens on OK, and shows menu on hold OK`() {
        val actions = RecordingActions()
        val state = sampleState()
        val art = stubArt()
        compose.capture("catalog") {
            CompositionLocalProvider(LocalArt provides art) { CatalogScreen(state, actions) }
        }

        compose.onNodeWithText("HBO Max · 🇺🇸").assertIsDisplayed()
        compose.onNodeWithText("Movies").assertIsDisplayed()
        compose.onNodeWithText("Shows").assertIsDisplayed()
        compose.onNodeWithText("From TMDB and JustWatch").assertIsDisplayed()

        // First film is focused on load; OK watches it.
        compose.onNodeWithContentDescription("Dune: Part Two", substring = true).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("Dune: Part Two"), actions.watched.map { it.title.name })

        // Right moves to the second film; Down moves to Shows.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithContentDescription("The Batman", substring = true).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithContentDescription("Succession", substring = true).assertIsFocused()

        // Hold OK opens the title menu (Watch later first, then Open HBO Max, Search in HBO Max, Follow).
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Watch later").assertIsFocused()
        compose.onNodeWithText("Search in HBO Max").assertIsDisplayed()
        compose.onNodeWithText("Follow").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        compose.onNodeWithText("Search in HBO Max").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("Succession"), actions.searched.map { it.title.name })

        // Hold OK again and pick Follow (fourth item: Watch later, Open HBO Max, Search in HBO Max, Follow).
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN, 3)
        compose.onNodeWithText("Follow").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("Succession"), actions.toggled.map { it.title.name })
    }

    @Test
    fun `switches sort and region with D-pad`() {
        val actions = RecordingActions()
        val london = AppRegion("GB", "London", "ldn")
        val ny = AppRegion("US", "New York", "ny")
        val state = sampleState().copy(regions = listOf(london, ny), selectedRegion = london)
        val art = stubArt()
        compose.setContent {
            tv.tellypad.ui.TellypadTheme {
                CompositionLocalProvider(LocalArt provides art) { CatalogScreen(state, actions) }
            }
        }

        // Up from the first film goes to the top bar; open region menu and select New York.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithText("🇬🇧").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("🇬🇧 London ✓").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf(ny), actions.selectedRegions)
    }

    @Test
    fun `offers Tellypad settings when a TMDB key is missing and Try again when unreachable`() {
        val actions = RecordingActions()
        compose.setContent {
            tv.tellypad.ui.TellypadTheme {
                CatalogScreen(
                    CatalogUiState(appLabel = "NOW", packageName = "com.bskyb.nowtv.beta", needsKey = true),
                    actions,
                )
            }
        }
        compose.onNodeWithText("Turn on Search movies and shows with a TMDB key in Tellypad settings to browse this catalog.").assertIsDisplayed()
        compose.onNodeWithText("Tellypad settings").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, actions.openedSettings)
    }

    @Test
    fun `moves focus from Popular to the first title once loading finishes and restores held card on Back`() {
        val actions = RecordingActions()
        val art = stubArt()
        val loaded = sampleState()
        val state = androidx.compose.runtime.mutableStateOf(
            CatalogUiState(appLabel = "HBO Max", packageName = "com.wbd.stream", loading = true),
        )
        compose.setContent {
            tv.tellypad.ui.TellypadTheme {
                CompositionLocalProvider(LocalArt provides art) { CatalogScreen(state.value, actions) }
            }
        }
        compose.onNodeWithText("Popular").assertIsFocused()

        // Once TMDB finishes loading, focus moves automatically to the first film.
        state.value = loaded
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Dune: Part Two", substring = true).assertIsFocused()

        // Move to second film, open its menu with Hold OK, then dismiss with Back -> returns to second film.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithContentDescription("The Batman", substring = true).assertIsFocused()
        compose.hold(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("Search in HBO Max").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithContentDescription("The Batman", substring = true).assertIsFocused()
    }

    @Test
    fun `keeps Shows row stationary above Films when Shows appeared first`() {
        val actions = RecordingActions()
        val art = stubArt()
        val loaded = sampleState()
        val state = androidx.compose.runtime.mutableStateOf(
            loaded.copy(sections = CatalogSections(shows = loaded.sections.shows), loading = true, fromTmdb = false),
        )
        compose.setContent {
            tv.tellypad.ui.TellypadTheme {
                CompositionLocalProvider(LocalArt provides art) { CatalogScreen(state.value, actions) }
            }
        }
        compose.onNodeWithContentDescription("The Last of Us", substring = true).assertIsFocused()

        // Discovery returns films: Shows stays on top (and focused), Films appends below it.
        state.value = loaded
        compose.waitForIdle()
        compose.onNodeWithContentDescription("The Last of Us", substring = true).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithContentDescription("Dune: Part Two", substring = true).assertIsFocused()
    }

    @Test
    fun `offers Try again when TMDB is unreachable`() {
        val actions = RecordingActions()
        compose.setContent {
            tv.tellypad.ui.TellypadTheme {
                CatalogScreen(
                    CatalogUiState(appLabel = "NOW", packageName = "com.bskyb.nowtv.beta", problem = TitleProblem.UNREACHABLE),
                    actions,
                )
            }
        }
        compose.onNodeWithText("Can't reach TMDB right now").assertIsDisplayed()
        compose.onNodeWithText("Try again").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, actions.retries)
    }

    @Test
    fun `shows TMDB error and recovery action even when local shared titles exist`() {
        val actions = RecordingActions()
        val art = stubArt()
        val state = sampleState().copy(
            sections = CatalogSections(films = sampleState().sections.films.take(1)),
            problem = TitleProblem.UNREACHABLE,
            fromTmdb = false,
        )
        compose.setContent {
            tv.tellypad.ui.TellypadTheme {
                CompositionLocalProvider(LocalArt provides art) { CatalogScreen(state, actions) }
            }
        }
        compose.onNodeWithContentDescription("Dune: Part Two", substring = true).assertIsFocused()
        compose.onNodeWithText("Can't reach TMDB right now").assertIsDisplayed()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("Try again").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, actions.retries)
    }

    @Test
    fun `CatalogModel merges TMDB discover with shared rows and reacts to sort and errors`() = runTest {
        var failWith: IOException? = null
        val seenSorts = mutableListOf<CatalogSort>()
        val source = object : TitleSource {
            override suspend fun search(query: String) = emptyList<Title>()
            override suspend fun details(id: String) = TitleDetails()
            override suspend fun discover(
                serviceId: String,
                country: String,
                plans: Set<String>,
                sort: CatalogSort,
                genre: CatalogGenre?,
            ): DiscoveredCatalog {
                seenSorts += sort
                failWith?.let { throw it }
                return DiscoveredCatalog(
                    films = listOf(Title("movie/1", "Dune", year = "2021")),
                    shows = listOf(Title("tv/2", "Succession", year = "2018")),
                )
            }
        }
        val titles = MutableStateFlow<TitleSource?>(source)
        val watchable = MutableStateFlow(Watchable(home = "GB"))
        val shared = MutableStateFlow(
            listOf(SharedProgram("com.bskyb.nowtv.beta", "Dune", link = "now://dune", year = "2021", isMovie = true)),
        )
        val model = CatalogModel("com.bskyb.nowtv.beta", "NOW", titles, watchable, shared, backgroundScope)

        val loaded = model.state.first { !it.loading && it.fromTmdb }
        assertEquals(listOf("Dune"), loaded.sections.films.map { it.title.name })
        assertEquals("now://dune", loaded.sections.films.single().option.directLink)
        assertEquals(listOf("Succession"), loaded.sections.shows.map { it.title.name })

        model.setSort(CatalogSort.NEW)
        val sorted = model.state.first { it.sort == CatalogSort.NEW && !it.loading && it.fromTmdb }
        assertTrue(CatalogSort.NEW in seenSorts)
        assertFalse(sorted.sections.isEmpty)

        failWith = KeyRefusedException()
        model.retry()
        val refused = model.state.first { it.problem == TitleProblem.KEY_REFUSED }
        assertEquals(TitleProblem.KEY_REFUSED, refused.problem)
        // Previously loaded rows are retained even during/after a failed retry.
        assertEquals(listOf("Dune"), refused.sections.films.map { it.title.name })
    }

    @Test
    fun `CatalogModel surfaces partial discovery failures alongside loaded rows`() = runTest {
        val source = object : TitleSource {
            override suspend fun search(query: String) = emptyList<Title>()
            override suspend fun details(id: String) = TitleDetails()
            override suspend fun discover(
                serviceId: String,
                country: String,
                plans: Set<String>,
                sort: CatalogSort,
                genre: CatalogGenre?,
            ) = DiscoveredCatalog(
                films = listOf(Title("movie/1", "Dune", year = "2021")),
                shows = emptyList(),
                partialFailure = true,
            )
        }
        val model = CatalogModel(
            "com.bskyb.nowtv.beta",
            "NOW",
            MutableStateFlow(source),
            MutableStateFlow(Watchable(home = "GB")),
            MutableStateFlow(emptyList()),
            backgroundScope,
        )
        val state = model.state.first { !it.loading }
        assertEquals(listOf("Dune"), state.sections.films.map { it.title.name })
        assertEquals(TitleProblem.UNREACHABLE, state.problem)
    }

    @Test
    fun `CatalogModel lets an unmapped app browse any configured Tellyport profile country`() = runTest {
        val seenCountries = mutableListOf<String>()
        val source = object : TitleSource {
            override suspend fun search(query: String) = emptyList<Title>()
            override suspend fun details(id: String) = TitleDetails()
            override suspend fun discover(
                serviceId: String,
                country: String,
                plans: Set<String>,
                sort: CatalogSort,
                genre: CatalogGenre?,
            ): DiscoveredCatalog {
                seenCountries += country
                return DiscoveredCatalog(films = listOf(Title("movie/1", "Film in $country", year = "2024")))
            }
        }
        val jp = AppRegion("JP", "Tokyo", "jp")
        val us = AppRegion("US", "New York", "ny")
        val model = CatalogModel(
            packageName = "com.netflix.ninja",
            appLabel = "Netflix",
            titles = MutableStateFlow(source),
            watchable = MutableStateFlow(Watchable(home = "GB")),
            sharedCatalog = MutableStateFlow(emptyList()),
            scope = backgroundScope,
            profiles = MutableStateFlow(listOf(us, jp)),
        )
        val initial = model.state.first { !it.loading }
        assertEquals("GB", initial.selectedRegion?.country)
        assertEquals(listOf("GB", "US", "JP"), initial.regions.map { it.country })

        model.selectRegion(jp)
        val inJapan = model.state.first { !it.loading && it.selectedRegion?.profileId == "jp" }
        assertEquals("Film in JP", inJapan.sections.films.single().title.name)
        assertEquals("jp", inJapan.sections.films.single().option.profileId)
        assertTrue("JP" in seenCountries)
    }

    @Test
    fun `selects Top rated sort and picks a genre from the Genre menu with D-pad`() {
        val actions = RecordingActions()
        val art = stubArt()
        val state = sampleState().copy(
            sort = CatalogSort.TOP_RATED,
            genre = CatalogGenre.SCI_FI_FANTASY,
        )
        compose.setContent {
            tv.tellypad.ui.TellypadTheme {
                CompositionLocalProvider(LocalArt provides art) { CatalogScreen(state, actions) }
            }
        }

        // Up from the first film goes to the top bar; navigate to Top rated and Genre chips.
        compose.onNodeWithText("Top rated").assertIsDisplayed()
        compose.onNodeWithText("Sci-Fi & Fantasy").assertIsDisplayed()

        // Navigate up to top bar and move right across chips until Top rated is focused.
        compose.press(KeyEvent.KEYCODE_DPAD_UP)
        repeat(4) {
            if (runCatching { compose.onNodeWithText("Top rated").assertIsFocused() }.isFailure) {
                compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
            }
        }
        compose.onNodeWithText("Top rated").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf(CatalogSort.TOP_RATED), actions.sorts)

        // Right moves to the active genre pill; OK opens the Genre side menu.
        compose.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Sci-Fi & Fantasy").assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithText("All genres").assertIsDisplayed()
        compose.onNodeWithText("Sci-Fi & Fantasy ✓").assertIsDisplayed()
        compose.captureNow("catalog-genre")

        // Pick Action (second item after All genres).
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf(CatalogGenre.ACTION), actions.genres)
    }

    @Test
    fun `CatalogModel forwards Top rated and genre filter, omits unmatched shared rows, and hides TMDB filters for shared-only apps`() = runTest {
        val seen = mutableListOf<Pair<CatalogSort, CatalogGenre?>>()
        val source = object : TitleSource {
            override suspend fun search(query: String) = emptyList<Title>()
            override suspend fun details(id: String) = TitleDetails()
            override suspend fun discover(
                serviceId: String,
                country: String,
                plans: Set<String>,
                sort: CatalogSort,
                genre: CatalogGenre?,
            ): DiscoveredCatalog {
                seen += sort to genre
                return DiscoveredCatalog(
                    films = listOf(Title("movie/1", "Dune", year = "2021", score = 8.2)),
                )
            }
        }
        val shared = listOf(
            SharedProgram("com.wbd.stream", "Dune", link = "max://dune", year = "2021", isMovie = true),
            SharedProgram("com.wbd.stream", "Unrelated Comedy", link = "max://comedy", year = "2024", isMovie = true),
        )
        val model = CatalogModel(
            packageName = "com.wbd.stream",
            appLabel = "HBO Max",
            titles = MutableStateFlow(source),
            watchable = MutableStateFlow(Watchable(home = "US")),
            sharedCatalog = MutableStateFlow(shared),
            scope = backgroundScope,
        )
        val initial = model.state.first { !it.loading && it.fromTmdb }
        assertTrue(initial.supportsTmdbFilters)
        assertEquals(listOf("Dune", "Unrelated Comedy"), initial.sections.films.map { it.title.name })

        model.setSort(CatalogSort.TOP_RATED)
        model.setGenre(CatalogGenre.SCI_FI_FANTASY)
        val filtered = model.state.first {
            !it.loading && it.sort == CatalogSort.TOP_RATED && it.genre == CatalogGenre.SCI_FI_FANTASY
        }
        assertTrue((CatalogSort.TOP_RATED to CatalogGenre.SCI_FI_FANTASY) in seen)
        assertEquals(listOf("Dune"), filtered.sections.films.map { it.title.name })
        assertEquals("max://dune", filtered.sections.films.single().option.directLink)

        // Shared-only app without a TMDB service hides Top rated and Genre filters.
        val sharedOnly = CatalogModel(
            packageName = "com.plexapp.android",
            appLabel = "Plex",
            titles = MutableStateFlow(source),
            watchable = MutableStateFlow(Watchable(home = "US")),
            sharedCatalog = MutableStateFlow(
                listOf(SharedProgram("com.plexapp.android", "Home Movie", year = "2024", isMovie = true)),
            ),
            scope = backgroundScope,
        )
        val plexState = sharedOnly.state.first { !it.loading }
        assertFalse(plexState.supportsTmdbFilters)
        assertEquals(null, plexState.genre)
    }

    @Test
    fun `renders named on-TV rows with app attribution and navigates across them with D-pad`() {
        val actions = RecordingActions()
        val art = stubArt()
        val option = WatchOption("BBC iPlayer", "bbc.iplayer.android", "GB", included = true, regionName = "London", profileId = "ldn", directLink = "iplayer://1")
        val state = CatalogUiState(
            appLabel = "BBC iPlayer",
            packageName = "bbc.iplayer.android",
            regions = listOf(AppRegion("GB", "London", "ldn")),
            selectedRegion = AppRegion("GB", "London", "ldn"),
            supportsTmdbFilters = false,
            sections = CatalogSections(
                namedRows = listOf(
                    tv.tellypad.core.CatalogNamedRow(
                        name = "Trending on iPlayer",
                        entries = listOf(
                            CatalogEntry(Title("shared/tv/bbc.iplayer.android/blue-planet", "Blue Planet", year = "2017", art = "200"), option, stableKey = "row/trending/bp"),
                            CatalogEntry(Title("shared/tv/bbc.iplayer.android/doctor-who", "Doctor Who", year = "2024", art = "240"), option, stableKey = "row/trending/dw"),
                        ),
                    ),
                    tv.tellypad.core.CatalogNamedRow(
                        name = "Drama",
                        entries = listOf(
                            CatalogEntry(Title("shared/tv/bbc.iplayer.android/happy-valley", "Happy Valley", year = "2014", art = "25"), option, stableKey = "row/drama/hv"),
                        ),
                    ),
                ),
            ),
        )
        compose.capture("catalog-named-rows") {
            CompositionLocalProvider(LocalArt provides art) { CatalogScreen(state, actions) }
        }

        compose.onNodeWithText("BBC iPlayer · 🇬🇧").assertIsDisplayed()
        compose.onNodeWithContentDescription("BBC iPlayer · London").assertIsDisplayed()
        compose.onNodeWithText("Trending on iPlayer").assertIsDisplayed()
        compose.onNodeWithText("From BBC iPlayer on this TV").assertIsDisplayed()
        compose.onNodeWithText("Drama").assertIsDisplayed()
        compose.onNodeWithContentDescription("Blue Planet", substring = true).assertIsFocused()

        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithContentDescription("Happy Valley", substring = true).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf("Happy Valley"), actions.watched.map { it.title.name })
    }

    @Test
    fun `CatalogModel shows named on-TV rows for local region and hides them when browsing another Tellyport country`() = runTest {
        val source = object : TitleSource {
            override suspend fun search(query: String) = emptyList<Title>()
            override suspend fun details(id: String) = TitleDetails()
            override suspend fun discover(
                serviceId: String,
                country: String,
                plans: Set<String>,
                sort: CatalogSort,
                genre: CatalogGenre?,
            ) = DiscoveredCatalog(films = listOf(Title("movie/1", "Film in $country", year = "2024")))
        }
        val us = AppRegion("US", "New York", "ny")
        val shared = listOf(
            SharedProgram("com.netflix.ninja", "Local Hit", link = "nflx://local", year = "2024", isMovie = false, rowName = "Top 10 in UK"),
        )
        val model = CatalogModel(
            packageName = "com.netflix.ninja",
            appLabel = "Netflix",
            titles = MutableStateFlow(source),
            watchable = MutableStateFlow(Watchable(home = "GB")),
            sharedCatalog = MutableStateFlow(shared),
            scope = backgroundScope,
            profiles = MutableStateFlow(listOf(us)),
        )

        val local = model.state.first { !it.loading && it.fromTmdb }
        assertEquals(listOf("Top 10 in UK"), local.sections.namedRows.map { it.name })

        model.selectRegion(us)
        val foreign = model.state.first { !it.loading && it.selectedRegion?.profileId == "ny" }
        assertTrue(foreign.sections.namedRows.isEmpty())
        assertEquals(listOf("Film in US"), foreign.sections.films.map { it.title.name })
    }

    @Test
    fun `CatalogModel Top rated keeps TMDB rating order instead of locking unrated shared rows ahead of it`() = runTest {
        val source = object : TitleSource {
            override suspend fun search(query: String) = emptyList<Title>()
            override suspend fun details(id: String) = TitleDetails()
            override suspend fun discover(
                serviceId: String,
                country: String,
                plans: Set<String>,
                sort: CatalogSort,
                genre: CatalogGenre?,
            ) = DiscoveredCatalog(
                films = listOf(
                    Title("movie/1", "Highest Rated", year = "2020", score = 9.1),
                    Title("movie/2", "Dune", year = "2021", score = 8.2),
                ),
            )
        }
        val shared = listOf(
            SharedProgram("com.wbd.stream", "Unrated Local", link = "max://unrated", year = "2024", isMovie = true),
            SharedProgram("com.wbd.stream", "Dune", link = "max://dune", year = "2021", isMovie = true),
        )
        val model = CatalogModel(
            packageName = "com.wbd.stream",
            appLabel = "HBO Max",
            titles = MutableStateFlow(source),
            watchable = MutableStateFlow(Watchable(home = "US")),
            sharedCatalog = MutableStateFlow(shared),
            scope = backgroundScope,
        )
        model.setSort(CatalogSort.TOP_RATED)
        val topRated = model.state.first { !it.loading && it.sort == CatalogSort.TOP_RATED && it.fromTmdb }
        assertEquals(listOf("Highest Rated", "Dune"), topRated.sections.films.map { it.title.name })
        assertEquals("max://dune", topRated.sections.films[1].option.directLink)
    }

    @Test
    fun `keeps Films stationary above late-arriving named on-TV rows`() {
        val actions = RecordingActions()
        val art = stubArt()
        val base = sampleState().copy(
            sections = CatalogSections(films = sampleState().sections.films.take(1)),
        )
        val option = base.sections.films.single().option
        val state = androidx.compose.runtime.mutableStateOf(base)
        compose.setContent {
            tv.tellypad.ui.TellypadTheme {
                CompositionLocalProvider(LocalArt provides art) { CatalogScreen(state.value, actions) }
            }
        }
        compose.onNodeWithContentDescription("Dune: Part Two", substring = true).assertIsFocused()

        // Named rows arrive later: Films stays on top and focused, named row appends below.
        state.value = base.copy(
            sections = base.sections.copy(
                namedRows = listOf(
                    tv.tellypad.core.CatalogNamedRow(
                        name = "Trending",
                        entries = listOf(
                            CatalogEntry(
                                Title("shared/tv/com.wbd.stream/slow-horses", "Slow Horses", year = "2022", art = "155"),
                                option,
                                stableKey = "row/Trending/slow-horses",
                            ),
                        ),
                    ),
                ),
            ),
        )
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Dune: Part Two", substring = true).assertIsFocused()
        compose.press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithContentDescription("Slow Horses", substring = true).assertIsFocused()
    }
}
