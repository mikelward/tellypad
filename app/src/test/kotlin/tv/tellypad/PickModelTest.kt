package tv.tellypad

import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.tellypad.core.LaterItem
import tv.tellypad.core.Offer
import tv.tellypad.core.Pick
import tv.tellypad.core.PickKind
import tv.tellypad.core.PickSource
import tv.tellypad.core.Picks
import tv.tellypad.core.Title
import tv.tellypad.core.TitleDetails
import tv.tellypad.core.TitlePage
import tv.tellypad.core.WatchItem
import tv.tellypad.core.WatchLater
import tv.tellypad.core.Watchable
import tv.tellypad.core.YouTubeVideo
import tv.tellypad.data.KeyRefusedException
import tv.tellypad.data.TitleSource

@OptIn(ExperimentalCoroutinesApi::class)
class PickModelTest {
    private val watchable = Watchable("GB", mapOf("netflix" to "n"), mapOf("n" to "Netflix"))

    /** Films [lengths] minutes long, five to a page, and shows of 30 minutes. */
    private class Films(val lengths: List<Int> = emptyList(), val shows: Int = 0) : TitleSource {
        val asked = mutableListOf<String>()
        var fail: IOException? = null
        var on = "Netflix"

        override suspend fun search(query: String) = emptyList<Title>()

        override suspend fun details(id: String): TitleDetails {
            fail?.let { throw it }
            asked += id
            val number = id.substringAfter('/').toInt()
            return TitleDetails(
                listOf(Offer(on, "GB", included = true)),
                runtimeMinutes = if (id.startsWith("tv/")) 30 else lengths.getOrNull(number),
                overview = "About $id",
            )
        }

        override suspend fun wellRated(
        serviceIds: Set<String>,
        country: String,
        plans: Set<String>,
        channels: Set<String>,
        isMovie: Boolean,
        page: Int,
    ): TitlePage {
            fail?.let { throw it }
            asked += "${if (isMovie) "films" else "shows"} ${(serviceIds + plans + channels).sorted()} $country $page"
            val kind = if (isMovie) "movie" else "tv"
            val all = List(if (isMovie) lengths.size else shows) { Title("$kind/$it", "$kind $it") }.chunked(5)
            return TitlePage(all.getOrNull(page - 1).orEmpty(), all.size)
        }
    }

    private fun saved(title: String, minutes: Int = 0) =
        later(WatchLater.from(WatchItem("n", title, durationMillis = minutes * 60_000L, isMovie = true)))

    private fun later(item: LaterItem) = Picks.own(emptyList(), emptyList(), emptyList(), emptyList(), listOf(item)).single()

    private fun TestScope.model(kind: PickKind, own: List<Pick>, titles: TitleSource?) =
        PickModel(kind, { PickLineup(own, watchable = watchable, appNames = mapOf("n" to "Netflix")) }, { titles }, this, Random(1))
            .also { advanceUntilIdle() }

    private fun TestScope.roll(model: PickModel): Pick? {
        model.roll()
        advanceUntilIdle()
        return model.state.value.pick
    }

    @Test
    fun `picks everything of the user's own before anything new, each once`() = runTest {
        val films = Films(listOf(100, 110))
        val model = model(PickKind.MOVIE, listOf("A", "B", "C").map(::saved), films)
        val first = model.state.value
        assertFalse(first.looking)
        assertEquals("Netflix", first.appName)
        val own = listOf(first.pick!!, roll(model)!!, roll(model)!!)
        assertEquals(setOf("A", "B", "C"), own.mapTo(HashSet()) { it.item.title })
        assertTrue(films.asked.isEmpty())

        val new = listOf(roll(model)!!, roll(model)!!)
        assertEquals(setOf("movie 0", "movie 1"), new.mapTo(HashSet()) { it.item.title })
        assertTrue(new.all { it.source == PickSource.SERVICES && it.item.packageName == "n" && it.minutes != null })
    }

    @Test
    fun `goes round again when everything has been picked`() = runTest {
        val model = model(PickKind.MOVIE, listOf(saved("A"), saved("B")), titles = null)
        val first = model.state.value.pick!!.item.title
        val second = roll(model)!!.item.title
        assertFalse(first == second)
        assertEquals(first, roll(model)!!.item.title)
        assertNull(model.state.value.notice)
    }

    @Test
    fun `titles on the user's services come round again too, but not the same one twice running`() = runTest {
        val services = model(PickKind.MOVIE, emptyList(), Films(listOf(100, 110, 120)))
        val rolled = listOf(services.state.value.pick!!) + List(8) { roll(services)!! }
        assertEquals(3, rolled.take(3).distinctBy { it.item.key }.size)
        rolled.zipWithNext().forEach { (one, next) -> assertFalse(one.item.key == next.item.key) }
        assertNull(services.state.value.notice)

        val both = model(PickKind.MOVIE, listOf(saved("A"), saved("B")), Films(listOf(100, 110)))
        repeat(3) { roll(both) }
        val second = List(4) { roll(both)!!.source }
        assertEquals(setOf(PickSource.WATCH_LATER, PickSource.SERVICES), second.toSet())
    }

    @Test
    fun `what's in Continue watching isn't picked from the services either`() = runTest {
        val lineup = PickLineup(watching = listOf(WatchItem("n", "Movie 0")), watchable = watchable)
        val model = PickModel(PickKind.MOVIE, { lineup }, { Films(listOf(100, 110)) }, this, Random(1))
        advanceUntilIdle()
        assertEquals("movie 1", model.state.value.pick!!.item.title)
        assertEquals("movie 1", roll(model)!!.item.title)
    }

    @Test
    fun `a film watched to the end isn't picked from the services, but a show of that name is`() = runTest {
        val finished = listOf(WatchItem("n", "Movie 0", isMovie = true), WatchItem("n", "TV 0", isMovie = true))
        val lineup = PickLineup(finishedMovies = finished, watchable = watchable)
        fun picked(kind: PickKind) = PickModel(kind, { lineup }, { Films(listOf(100, 110), shows = 1) }, this, Random(1)).also { advanceUntilIdle() }.state.value.pick!!.item.title
        assertEquals("movie 1", picked(PickKind.MOVIE))
        assertEquals("tv 0", picked(PickKind.SHOW))
    }

    @Test
    fun `asks for what's on the user's plans and add-on channels too`() = runTest {
        val films = Films(listOf(100))
        val prime = Watchable("US", mapOf("prime" to "p"), channels = setOf("prime-starz"), plans = setOf("a-plan"))
        PickModel(PickKind.MOVIE, { PickLineup(watchable = prime) }, { films }, this, Random(1))
        advanceUntilIdle()
        assertEquals("films [a-plan, prime, prime-starz] US 1", films.asked.first())
    }

    @Test
    fun `picks only the kind asked for`() = runTest {
        val video = later(WatchLater.from(YouTubeVideo("aqz-KE-bpKQ", "Bunny", "Channel", null)))
        val films = Films(listOf(100), shows = 1)
        assertEquals("Bunny", model(PickKind.VIDEO, listOf(saved("A"), video), films).state.value.pick!!.item.title)
        assertTrue(films.asked.isEmpty())
        assertEquals("tv 0", model(PickKind.SHOW, listOf(saved("A"), video), films).state.value.pick!!.item.title)
        assertTrue(films.asked.none { it.startsWith("films") })
        assertEquals("A", model(PickKind.MOVIE, listOf(saved("A"), video), films).state.value.pick!!.item.title)
        assertEquals("movie 0", model(PickKind.MOVIE, listOf(video), films).state.value.pick!!.item.title)
        assertEquals(PickProblem.NOTHING, model(PickKind.VIDEO, listOf(saved("A")), films).state.value.problem)
    }

    @Test
    fun `something shorter is shorter, and so is what's rolled after it`() = runTest {
        val model = model(PickKind.MOVIE, emptyList(), Films(List(20) { 80 + it }))
        val first = model.state.value.pick!!.minutes!!
        model.shorter()
        advanceUntilIdle()
        val second = model.state.value.pick!!.minutes!!
        assertTrue("$second < $first", second < first)
        repeat(5) { assertTrue(roll(model)!!.minutes!! < first) }
    }

    @Test
    fun `keeps the pick when there's nothing shorter, and still has the rest to roll`() = runTest {
        val model = model(PickKind.MOVIE, listOf(saved("A", 20), saved("B", 20), saved("C")), titles = null)
        while (model.state.value.pick!!.minutes == null) roll(model)
        val pick = model.state.value.pick!!
        model.shorter()
        advanceUntilIdle()
        assertEquals(pick, model.state.value.pick)
        assertEquals(PickNotice.NOTHING_SHORTER, model.state.value.notice)
        assertFalse(roll(model) == pick)
        assertNull(model.state.value.notice)
    }

    @Test
    fun `says when there's nothing else`() = runTest {
        val model = model(PickKind.MOVIE, listOf(saved("A")), titles = null)
        assertEquals("A", roll(model)!!.item.title)
        assertEquals(PickNotice.NOTHING_ELSE, model.state.value.notice)
        assertFalse(model.state.value.looking)
    }

    @Test
    fun `finds which service has something saved without one, and skips it if none does`() = runTest {
        val saved = later(WatchLater.from(Title("movie/0", "Dune"), null))
        val films = Films(listOf(155))
        val pick = model(PickKind.MOVIE, listOf(saved), films).state.value.pick!!
        assertEquals("n", pick.item.packageName)
        assertEquals(PickSource.WATCH_LATER, pick.source)
        assertEquals("About movie/0", pick.overview)

        films.on = "Hulu"
        assertEquals(PickProblem.NOTHING, model(PickKind.MOVIE, listOf(saved), films).state.value.problem)
    }

    @Test
    fun `shows something of the user's own before its details, and without them if they can't be had`() = runTest {
        val series = later(WatchLater.from(Title("tv/3", "Dark"), null).copy(packageName = "n"))
        val films = Films()
        val described = model(PickKind.SHOW, listOf(series), films).state.value.pick!!
        assertEquals(30 to "About tv/3", described.minutes to described.overview)

        films.fail = IOException("offline")
        val state = model(PickKind.SHOW, listOf(series), films).state.value
        assertEquals("Dark", state.pick!!.item.title)
        assertNull(state.pick!!.minutes)
        assertNull(state.problem)
    }

    @Test
    fun `says why there's no pick, and tries again`() = runTest {
        val films = Films(listOf(100)).apply { fail = IOException("offline") }
        val model = model(PickKind.MOVIE, emptyList(), films)
        assertEquals(PickProblem.UNREACHABLE, model.state.value.problem)
        films.fail = KeyRefusedException()
        assertNull(roll(model))
        assertEquals(PickProblem.KEY_REFUSED, model.state.value.problem)
        films.fail = null
        assertEquals("movie 0", roll(model)!!.item.title)
        assertNull(model.state.value.problem)
    }

    @Test
    fun `goes back to the user's own when TMDB can't be reached, and says so`() = runTest {
        val films = Films(listOf(100)).apply { fail = IOException("offline") }
        val model = model(PickKind.MOVIE, listOf(saved("A"), saved("B")), films)
        roll(model)
        assertTrue(roll(model)!!.item.title in setOf("A", "B"))
        assertEquals(PickNotice.UNREACHABLE, model.state.value.notice)
    }

    @Test
    fun `asks for few titles until something shorter is wanted, and never for too many`() = runTest {
        val films = Films(List(200) { 90 })
        val model = model(PickKind.MOVIE, emptyList(), films)
        assertEquals(4, films.asked.count { it.startsWith("movie/") })
        films.asked.clear()
        model.shorter()
        advanceUntilIdle()
        assertEquals(PickNotice.NOTHING_SHORTER, model.state.value.notice)
        assertTrue(films.asked.count { it.startsWith("movie/") } in 20..40)
    }
}
