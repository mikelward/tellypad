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
        home.value = HomeState(listOf(film), HomeApps(emptyList(), listOf(TvApp("hulu", "Hulu"), TvApp("prime", "Prime Video"), TvApp("netflix", "Netflix"))))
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
}
