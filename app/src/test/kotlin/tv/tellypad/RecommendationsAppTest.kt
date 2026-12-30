package tv.tellypad

import androidx.datastore.core.DataStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.tellypad.core.FollowedSeries
import tv.tellypad.core.Offer
import tv.tellypad.core.Recommendations
import tv.tellypad.core.Title
import tv.tellypad.core.TitleDetails
import tv.tellypad.core.Watchable
import tv.tellypad.data.SavedState
import tv.tellypad.data.TitleSource

@OptIn(ExperimentalCoroutinesApi::class)
class RecommendationsAppTest {
    private class MemoryStore(initial: SavedState = SavedState()) : DataStore<SavedState> {
        private val state = MutableStateFlow(initial)
        override val data: Flow<SavedState> = state
        override suspend fun updateData(transform: suspend (t: SavedState) -> SavedState): SavedState {
            val next = transform(state.value)
            state.value = next
            return next
        }
    }

    @Test
    fun `refreshTmdbRecommendations respects opt-in, filters to Your services, honors 6h cadence, and clears when disabled`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var currentTime = 10_000L
        val store = MemoryStore(
            SavedState(
                followedSeries = listOf(FollowedSeries(tmdbId = "tv/100", name = "Severance")),
                tmdbRecommendations = false,
            ),
        )
        val model = HomeModel(store, flowOf(emptyList()), scope, now = { currentTime })
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("netflix" to "com.netflix.ninja"),
            names = mapOf("com.netflix.ninja" to "Netflix"),
        )
        var recCalls = 0
        var freshDetailCalls = 0
        var failDetails = false
        val source = object : TitleSource {
            override suspend fun search(query: String) = emptyList<Title>()
            override suspend fun details(id: String): TitleDetails =
                throw AssertionError("refreshTmdbRecommendations should call freshDetails, not cached details")
            override suspend fun freshDetails(id: String): TitleDetails {
                freshDetailCalls++
                if (failDetails) throw java.io.IOException("offline")
                return when (id) {
                    "tv/200" -> TitleDetails(
                        offers = listOf(Offer("Netflix", "GB", included = true)),
                        wikidataId = "Q30640301",
                    )
                    else -> TitleDetails(offers = listOf(Offer("Hulu", "US", included = true)))
                }
            }
            override suspend fun recommendations(id: String): List<Title> {
                recCalls++
                return listOf(
                    Title("tv/200", "Dark", "2017", popularity = 80.0),
                    Title("tv/201", "Unavailable Elsewhere", "2020", popularity = 90.0),
                )
            }
        }

        // Off by default: does not call TMDB.
        model.refreshTmdbRecommendations(source, watchable, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        assertEquals(0, recCalls)

        // Opt in: fetches recommendations, keeps only Dark (on Netflix GB).
        model.setTmdbRecommendations(true)
        scope.advanceUntilIdle()
        model.refreshTmdbRecommendations(source, watchable, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        assertEquals(1, recCalls)
        assertEquals(2, freshDetailCalls)
        val afterFirst = store.data.first()
        assertTrue(afterFirst.tmdbRecommendations)
        assertEquals(listOf("Dark"), afterFirst.cachedTmdbRecommendations.map { it.title })
        assertEquals("Q30640301", afterFirst.cachedTmdbRecommendations.single().wikidataId)
        assertEquals(10_000L, afterFirst.tmdbRecommendationsCheckedAtMillis)

        // Within 6 hours: skips redundant refresh.
        currentTime += Recommendations.TMDB_REFRESH_MILLIS - 1
        model.refreshTmdbRecommendations(source, watchable, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        assertEquals(1, recCalls)

        // After 6 hours, if all detail lookups fail, preserve the previous cache and timestamp so it can retry.
        currentTime += 1
        failDetails = true
        model.refreshTmdbRecommendations(source, watchable, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        assertEquals(2, recCalls)
        val afterFailedDetails = store.data.first()
        assertEquals(listOf("Dark"), afterFailedDetails.cachedTmdbRecommendations.map { it.title })
        assertEquals(10_000L, afterFailedDetails.tmdbRecommendationsCheckedAtMillis)

        // Once connectivity returns, it retries immediately and updates the timestamp.
        failDetails = false
        model.refreshTmdbRecommendations(source, watchable, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        assertEquals(3, recCalls)
        assertEquals(currentTime, store.data.first().tmdbRecommendationsCheckedAtMillis)

        // Changing add-on channel choices invalidates cached TMDB recommendations and refresh timestamp.
        model.setChannel("max-prime", mine = true)
        scope.advanceUntilIdle()
        val afterChannelChange = store.data.first()
        assertTrue(afterChannelChange.cachedTmdbRecommendations.isEmpty())
        assertEquals(0L, afterChannelChange.tmdbRecommendationsCheckedAtMillis)

        // Turning off clears cached TMDB recommendations and timestamp.
        model.setTmdbRecommendations(false)
        scope.advanceUntilIdle()
        val afterOff = store.data.first()
        assertFalse(afterOff.tmdbRecommendations)
        assertTrue(afterOff.cachedTmdbRecommendations.isEmpty())
        assertEquals(0L, afterOff.tmdbRecommendationsCheckedAtMillis)
    }
}
