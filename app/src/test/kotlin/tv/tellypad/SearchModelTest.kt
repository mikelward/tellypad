package tv.tellypad

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.tellypad.apps.SearchTarget
import tv.tellypad.core.HomeApps
import tv.tellypad.core.TvApp
import tv.tellypad.core.TvSetting
import tv.tellypad.core.WatchItem

@OptIn(ExperimentalCoroutinesApi::class)
class SearchModelTest {
    private val plex = TvApp("plex", "Plex")
    private val paramount = TvApp("paramount", "Paramount+")
    private val film = WatchItem("plex", "Paper Boats")
    private val home = MutableStateFlow<HomeState?>(HomeState(listOf(film), HomeApps(listOf(plex), listOf(paramount))))
    private val searchable = MutableStateFlow(
        Searchable(mapOf(TvSetting.PAIR to "Pair new headphones", TvSetting.SOUND to "Sound"), listOf(SearchTarget("plex", "Plex"))),
    )

    private fun TestScope.model() = SearchModel(home, searchable, backgroundScope)

    @Test
    fun `finds apps, settings and what's part-watched with each letter`() = runTest {
        val model = model()
        model.type("p")
        model.type("a")
        runCurrent()
        assertEquals(
            SearchResults("pa", listOf(paramount), listOf(TvSetting.PAIR), listOf(film), listOf(SearchTarget("plex", "Plex"))),
            model.results.value,
        )
        model.type("r")
        runCurrent()
        assertEquals(listOf(paramount), model.results.value.apps)
        assertTrue(model.results.value.settings.isEmpty())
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
}
