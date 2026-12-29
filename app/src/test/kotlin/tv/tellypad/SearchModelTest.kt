package tv.tellypad

import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.tellypad.apps.SearchTarget
import tv.tellypad.core.HomeApps
import tv.tellypad.core.Offer
import tv.tellypad.core.Title
import tv.tellypad.core.TitleDetails
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem
import tv.tellypad.core.WatchOption
import tv.tellypad.core.Watchable
import tv.tellypad.data.KeyRefusedException
import tv.tellypad.data.TitleSource

@OptIn(ExperimentalCoroutinesApi::class)
class SearchModelTest {
    private val plex = TvApp("plex", "Plex")
    private val paramount = TvApp("paramount", "Paramount+")
    private val film = WatchItem("plex", "Paper Boats")
    private val home = MutableStateFlow<HomeState?>(HomeState(listOf(film), HomeApps(listOf(plex), listOf(paramount))))
    private val searchable = MutableStateFlow(
        Searchable(mapOf(TvSetting.PAIR to "Pair new headphones", TvSetting.SOUND to "Sound"), listOf(SearchTarget("plex", "Plex"))),
    )

    private val bears = Title("movie/1", "Party Bears", "2019")
    private val boats = Title("movie/2", "Paper boats!")
    private val details = TitleDetails(listOf(Offer("Netflix", "GB", true), Offer("Netflix", "US", true)), mapOf("GB" to "12A"))
    private var slow = 0L
    private var problem: IOException? = null
    private val asked = mutableListOf<String>()
    private val online = object : TitleSource {
        override suspend fun search(query: String): List<Title> {
            asked += query
            problem?.let { throw it }
            return listOf(bears, boats)
        }
        override suspend fun details(id: String) = delay(slow).run { if (id == bears.id) details else throw IOException("gone") }
    }
    private val source = MutableStateFlow<TitleSource?>(null)
    private val watchable = MutableStateFlow(Watchable("GB", mapOf("netflix" to "n")))

    private fun TestScope.model() = SearchModel(home, searchable, source, watchable, backgroundScope)

    @Test
    fun `finds apps, settings and what's part-watched with each letter`() = runTest {
        val model = model()
        model.type("p")
        model.type("a")
        runCurrent()
        assertEquals(
            SearchResults("pa", listOf(paramount), listOf(TvSetting.PAIR), listOf(film), searchIn = listOf(SearchTarget("plex", "Plex")), best = "paramount"),
            model.results.value,
        )
        model.type("r")
        runCurrent()
        assertEquals(listOf(paramount), model.results.value.apps)
        assertTrue(model.results.value.settings.isEmpty())
    }

    /** The best result for [query], by [resultKey], with [names] for the films TMDB finds. */
    private fun TestScope.best(query: String, vararg names: String): Any? {
        home.value = HomeState(listOf(film), HomeApps(emptyList(), listOf(TvApp("hulu", "Hulu"), TvApp("prime", "Prime Video"), TvApp("netflix", "Netflix"), TvApp("cbs", "Paramount+ (US)", "Paramount+"))))
        source.value = object : TitleSource {
            override suspend fun search(query: String) = names.map { Title(it, it) }
            override suspend fun details(id: String) = TitleDetails()
        }
        val model = model()
        model.type(query)
        advanceTimeBy(400)
        return model.results.value.best
    }

    @Test
    fun `an exact match is best, whichever section it's in`() = runTest {
        assertEquals("Hulk", best("hulk", "The Incredible Hulk", "Hulk"))
        assertEquals("Prime", best("prime", "Prime"))
        assertEquals("netflix", best("netflix", "Netflix"))
        assertEquals("cbs", best("paramount plus", "Paramount Plus"))
        assertEquals("plex/Paper Boats", best("paper boats", "Paper Boats 2"))
        assertEquals(TvSetting.PAIR, best("headset settings", "The Headset"))
    }

    @Test
    fun `without an exact match, a film is better than an app that's only close`() = runTest {
        assertEquals("The Incredible Hulk", best("hulk", "The Incredible Hulk"))
        assertEquals("hulu", best("hulk"))
        assertEquals("prime", best("prime", "Prime Suspect"))
    }

    @Test
    fun `an empty search finds nothing, and can't start with a space`() = runTest {
        val model = model()
        model.type(" ")
        assertEquals("", model.query.value)
        model.delete()
        model.type("p")
        model.delete()
        runCurrent()
        assertEquals(SearchResults(), model.results.value)
    }

    @Test
    fun `a text field replaces the whole search`() = runTest {
        val model = model()
        model.type("vlc")
        model.edit(" pa")
        runCurrent()
        assertEquals("pa", model.query.value)
        assertEquals(listOf(paramount), model.results.value.apps)
        model.edit("")
        runCurrent()
        assertEquals(SearchResults(), model.results.value)
    }

    @Test
    fun `an app installed during a search turns up`() = runTest {
        val model = model()
        model.type("vlc")
        runCurrent()
        assertTrue(model.results.value.isEmpty)
        val vlc = TvApp("vlc", "VLC")
        home.value = HomeState(emptyList(), HomeApps(emptyList(), listOf(vlc)))
        runCurrent()
        assertEquals(listOf(vlc), model.results.value.apps)
    }

    @Test
    fun `finds hidden apps below shown apps and lets films beat non-exact hidden apps`() = runTest {
        val shownApp = TvApp("shown.notes", "My Notes")
        val hiddenApp = TvApp("hidden.notes", "Notes Pro", hasTvIcon = false)
        val hiddenExact = TvApp("hidden.calc", "Calculator", hasTvIcon = false)
        home.value = HomeState(emptyList(), HomeApps(emptyList(), listOf(shownApp), hidden = listOf(hiddenApp, hiddenExact)))
        source.value = object : TitleSource {
            override suspend fun search(query: String) = listOf(Title("movie/9", "Notes on a Scandal"))
            override suspend fun details(id: String) = TitleDetails()
        }
        val model = model()
        // Non-exact query: shown app ranks before hidden app in apps row.
        model.type("notes")
        advanceTimeBy(400)
        assertEquals(listOf(shownApp, hiddenApp), model.results.value.apps)

        // When only a hidden app matches non-exactly, the online film wins best over it.
        home.value = HomeState(emptyList(), HomeApps(emptyList(), emptyList(), hidden = listOf(hiddenApp, hiddenExact)))
        runCurrent()
        assertEquals(listOf(hiddenApp), model.results.value.apps)
        assertEquals("movie/9", model.results.value.best)

        // Exact match on a hidden app still wins best.
        val exactModel = model()
        exactModel.type("calculator")
        advanceTimeBy(400)
        assertEquals(listOf(hiddenExact), exactModel.results.value.apps)
        assertEquals(hiddenExact.packageName, exactModel.results.value.best)
    }

    @Test
    fun `searches personal library without TMDB and puts owned titles before streaming offers`() = runTest {
        val jellyfinApp = TvApp(tv.tellypad.core.MediaServerKind.JELLYFIN.packageName, "Jellyfin")
        val libraryHome = MutableStateFlow<HomeState?>(HomeState(listOf(film), HomeApps(listOf(plex, jellyfinApp), listOf(paramount))))
        val lib = object : tv.tellypad.data.LibrarySource {
            override suspend fun search(query: String) = listOf(
                tv.tellypad.core.LibraryItem("101", bears.name, bears.year, tv.tellypad.core.MediaServerKind.JELLYFIN),
                tv.tellypad.core.LibraryItem("102", "Home Movie", "2024", tv.tellypad.core.MediaServerKind.JELLYFIN),
            )
        }
        // Without TMDB, personal library still returns owned titles.
        val withoutTmdb = SearchModel(libraryHome, searchable, source, watchable, backgroundScope, kotlinx.coroutines.flow.flowOf(lib))
        withoutTmdb.type("pa")
        advanceTimeBy(400)
        assertEquals(listOf(bears.name, "Home Movie"), withoutTmdb.results.value.titles.map { it.title.name })
        assertEquals("Jellyfin", withoutTmdb.results.value.titles.first().options.first().serviceName)

        // With TMDB, matching library title merges Jellyfin ahead of Netflix and keeps TMDB metadata.
        source.value = online
        val withTmdb = SearchModel(libraryHome, searchable, source, watchable, backgroundScope, kotlinx.coroutines.flow.flowOf(lib))
        withTmdb.type("pa")
        advanceTimeBy(400)
        val merged = withTmdb.results.value.titles.first { it.title.name == bears.name }
        assertEquals("12A", merged.age)
        assertEquals(listOf("Jellyfin", "Netflix"), merged.options.map { it.serviceName })

        // Library token refusal surfaces libraryProblem while keeping TMDB results intact.
        val refusedLib = object : tv.tellypad.data.LibrarySource {
            override suspend fun search(query: String): List<tv.tellypad.core.LibraryItem> =
                throw tv.tellypad.data.LibraryTokenRefusedException()
        }
        val withRefused = SearchModel(libraryHome, searchable, source, watchable, backgroundScope, kotlinx.coroutines.flow.flowOf(refusedLib))
        withRefused.type("pa")
        advanceTimeBy(400)
        assertEquals(LibraryProblem.TOKEN_REFUSED, withRefused.results.value.libraryProblem)
        assertEquals(listOf(bears.name), withRefused.results.value.titles.map { it.title.name })
    }

    @Test
    fun `a slow or switched-off media server does not delay TMDB results and late arrivals hold still`() = runTest {
        val plexApp = TvApp(tv.tellypad.core.MediaServerKind.PLEX.packageName, "Plex")
        val jellyfinApp = TvApp(tv.tellypad.core.MediaServerKind.JELLYFIN.packageName, "Jellyfin")
        val libraryHome = MutableStateFlow<HomeState?>(HomeState(listOf(film), HomeApps(listOf(plexApp, jellyfinApp), listOf(paramount))))
        val other = Title("movie/9", "Paris, Texas", "1984")
        source.value = object : TitleSource {
            override suspend fun search(query: String) = listOf(other, bears)
            override suspend fun details(id: String) = if (id == bears.id) details else TitleDetails()
        }
        val failingSlowLib = object : tv.tellypad.data.LibrarySource {
            override suspend fun search(query: String): List<tv.tellypad.core.LibraryItem> {
                delay(3_000)
                throw IOException("timed out")
            }
        }
        val model = SearchModel(libraryHome, searchable, source, watchable, backgroundScope, kotlinx.coroutines.flow.flowOf(failingSlowLib))
        model.type("pa")
        // 1 second after typing, TMDB titles are already showing while the library is still timing out.
        advanceTimeBy(1_000)
        assertFalse(model.results.value.searching)
        assertEquals(listOf("Paris, Texas", "Party Bears"), model.results.value.titles.map { it.title.name })
        // Once the library fails at 3s, TMDB titles stay and libraryProblem is reported.
        advanceTimeBy(2_500)
        assertEquals(LibraryProblem.UNREACHABLE, model.results.value.libraryProblem)
        assertEquals(listOf("Paris, Texas", "Party Bears"), model.results.value.titles.map { it.title.name })

        // When a slow library succeeds after TMDB is already shown, it enriches in place and appends without shifting index 0.
        val lateLib = object : tv.tellypad.data.LibrarySource {
            override suspend fun search(query: String): List<tv.tellypad.core.LibraryItem> {
                delay(2_000)
                return listOf(
                    tv.tellypad.core.LibraryItem("101", bears.name, bears.year, tv.tellypad.core.MediaServerKind.PLEX),
                    tv.tellypad.core.LibraryItem("102", "Patio Clips", "2024", tv.tellypad.core.MediaServerKind.PLEX),
                )
            }
        }
        val lateModel = SearchModel(libraryHome, searchable, source, watchable, backgroundScope, kotlinx.coroutines.flow.flowOf(lateLib))
        lateModel.type("pa")
        advanceTimeBy(1_000)
        assertEquals(listOf("Paris, Texas", "Party Bears"), lateModel.results.value.titles.map { it.title.name })
        advanceTimeBy(2_000)
        assertEquals(listOf("Paris, Texas", "Party Bears", "Patio Clips"), lateModel.results.value.titles.map { it.title.name })
        assertEquals(listOf("Plex", "Netflix"), lateModel.results.value.titles[1].options.map { it.serviceName })

        // When the library answers first and TMDB answers later, the library card keeps its ID while gaining TMDB options.
        val slowTmdb = MutableStateFlow<TitleSource?>(
            object : TitleSource {
                override suspend fun search(query: String): List<Title> {
                    delay(1_000)
                    return listOf(other, bears)
                }
                override suspend fun details(id: String) = if (id == bears.id) details else TitleDetails()
            },
        )
        val fastLib = object : tv.tellypad.data.LibrarySource {
            override suspend fun search(query: String) = listOf(
                tv.tellypad.core.LibraryItem("101", bears.name, bears.year, tv.tellypad.core.MediaServerKind.JELLYFIN),
            )
        }
        val libFirst = SearchModel(libraryHome, searchable, slowTmdb, watchable, backgroundScope, kotlinx.coroutines.flow.flowOf(fastLib))
        libFirst.type("pa")
        advanceTimeBy(400)
        assertEquals(listOf("jellyfin/101"), libFirst.results.value.titles.map { it.title.id })
        advanceTimeBy(1_500)
        assertEquals(listOf("jellyfin/101", "movie/9"), libFirst.results.value.titles.map { it.title.id })
        assertEquals(listOf("Jellyfin", "Netflix"), libFirst.results.value.titles[0].options.map { it.serviceName })
        // Typing another matching letter preserves the displayed jellyfin/101 identity immediately in the cached emission.
        libFirst.type("r")
        runCurrent()
        assertEquals(listOf("jellyfin/101", "movie/9"), libFirst.results.value.titles.map { it.title.id })
        advanceTimeBy(1_500)
        assertEquals(listOf("jellyfin/101", "movie/9"), libFirst.results.value.titles.map { it.title.id })

        // Across two successive queries with a slower library, matching library items stay visible when TMDB answers first.
        var libDelay = 0L
        val slowingLib = object : tv.tellypad.data.LibrarySource {
            override suspend fun search(query: String): List<tv.tellypad.core.LibraryItem> {
                delay(libDelay)
                return listOf(tv.tellypad.core.LibraryItem("102", "Party Home Video", "2024", tv.tellypad.core.MediaServerKind.PLEX))
            }
        }
        val successive = SearchModel(libraryHome, searchable, source, watchable, backgroundScope, kotlinx.coroutines.flow.flowOf(slowingLib))
        successive.type("par")
        advanceTimeBy(400)
        assertTrue("Party Home Video" in successive.results.value.titles.map { it.title.name })
        libDelay = 2_000L
        successive.type("t")
        // TMDB answers at 350ms while the library refresh is still pending: retained library match stays visible.
        advanceTimeBy(500)
        assertTrue("Party Home Video" in successive.results.value.titles.map { it.title.name })
        advanceTimeBy(2_000)
        assertTrue("Party Home Video" in successive.results.value.titles.map { it.title.name })
    }

    @Test
    fun `finds films and shows once typing pauses, with where to watch them`() = runTest {
        source.value = online
        val model = model()
        model.type("p")
        advanceTimeBy(200)
        model.type("a")
        runCurrent()
        assertTrue(model.results.value.searching)
        advanceTimeBy(400)
        assertEquals(listOf("pa"), asked)
        val found = model.results.value
        assertFalse(found.searching)
        // "Paper boats!" is already there, part-watched.
        assertEquals(listOf(FoundTitle(bears.copy(details = details), "12A", listOf(WatchOption("Netflix", "n", "GB", true)))), found.titles)
        assertEquals(listOf(film), found.watching)
    }

    @Test
    fun `says while it's still finding where to watch something`() = runTest {
        source.value = online
        slow = 1000
        val model = model()
        model.type("pa")
        advanceTimeBy(400)
        assertEquals(listOf(true), model.results.value.titles.map { it.locating })
        advanceTimeBy(1000)
        assertEquals(listOf(false), model.results.value.titles.map { it.locating })
    }

    @Test
    fun `titles that still fit stay while the next letter is looked for`() = runTest {
        source.value = online
        val model = model()
        model.type("par")
        advanceTimeBy(400)
        model.type("t")
        runCurrent()
        assertEquals(listOf("Party Bears"), model.results.value.titles.map { it.title.name })
        model.type("x")
        runCurrent()
        assertTrue(model.results.value.titles.isEmpty())
    }

    @Test
    fun `says when films and shows can't be reached, and still finds the rest`() = runTest {
        source.value = online
        problem = IOException("offline")
        val model = model()
        model.type("pa")
        advanceTimeBy(400)
        assertEquals(TitleProblem.UNREACHABLE, model.results.value.problem)
        assertEquals(listOf(paramount), model.results.value.apps)
        problem = KeyRefusedException()
        model.type("r")
        advanceTimeBy(400)
        assertEquals(TitleProblem.KEY_REFUSED, model.results.value.problem)
    }

    @Test
    fun `whichever source answers first, titles keep their ID and, once answers start, their place`() {
        val kind = tv.tellypad.core.MediaServerKind.PLEX
        val x = Title("movie/9", "Party X", "1984")
        val y = Title("movie/8", "Party Y", "1985")
        val a = Title("movie/7", "Party A", "2000")
        val ownedA = tv.tellypad.core.LibraryItem("1", "Party A", "2000", kind)
        val ownedY = tv.tellypad.core.LibraryItem("2", "Party Y", "1985", kind)
        for (libraryFirst in listOf(true, false)) for (libraryFirstAgain in listOf(true, false)) for (findsMore in listOf(true, false)) runTest {
            val case = "libraryFirst=$libraryFirst, then $libraryFirstAgain, findsMore=$findsMore"
            var libraryQuick = libraryFirst
            val tmdb = object : TitleSource {
                override suspend fun search(query: String): List<Title> {
                    delay(if (libraryQuick) 900 else 100)
                    return listOf(x, y, a)
                }
                override suspend fun details(id: String) = TitleDetails()
            }
            val library = object : tv.tellypad.data.LibrarySource {
                override suspend fun search(query: String): List<tv.tellypad.core.LibraryItem> {
                    delay(if (libraryQuick) 100 else 900)
                    return if (query == "party" && findsMore) listOf(ownedA, ownedY) else listOf(ownedA)
                }
            }
            val apps = MutableStateFlow<HomeState?>(HomeState(emptyList(), HomeApps(listOf(TvApp(kind.packageName, "Plex")), emptyList())))
            val model = SearchModel(apps, searchable, MutableStateFlow(tmdb), watchable, backgroundScope, MutableStateFlow(library))

            suspend fun ids(after: Long): Map<String, String> {
                advanceTimeBy(after)
                runCurrent()
                return model.results.value.titles.associate { it.title.name to it.title.id }
            }
            model.type("part")
            val first = ids(after = 500)
            val both = ids(after = 1_500)
            assertEquals(case, first.toList(), both.toList().take(first.size))
            assertEquals(case, 3, both.size)

            libraryQuick = libraryFirstAgain
            model.type("y")
            assertEquals(case, both.toList(), ids(after = 0).toList())
            val answered = ids(after = 500)
            assertEquals(case, both, answered)
            assertEquals(case, answered.toList(), ids(after = 1_500).toList())
        }
    }

    @Test
    fun `a new search puts its own best match first`() = runTest {
        val old = Title("movie/1", "Dune Drifter", "2020")
        val best = Title("movie/2", "Dune", "2021")
        source.value = object : TitleSource {
            override suspend fun search(query: String) = if (query == "dun") listOf(old) else listOf(best, old)
            override suspend fun details(id: String) = TitleDetails()
        }
        val model = model()
        model.type("dun")
        advanceTimeBy(1_000)
        assertEquals(listOf(old.name), model.results.value.titles.map { it.title.name })
        model.type("e")
        advanceTimeBy(1_000)
        assertEquals(listOf(best.name, old.name), model.results.value.titles.map { it.title.name })
    }
}
