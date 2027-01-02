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

    @Test
    fun `refreshTmdbRecommendations seeds from Continue watching with cached IDs and falls back to trending`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var currentTime = 50_000L
        val store = MemoryStore(
            SavedState(
                shared = listOf(tv.tellypad.core.WatchItem("com.netflix.ninja", "Slow Horses", at = 200L, isNew = true)),
                seen = listOf(
                    tv.tellypad.core.WatchItem("com.netflix.ninja", "Stale Fallback Show", at = 100L),
                    tv.tellypad.core.WatchItem("com.uninstalled.app", "Removed App Show", at = 150L),
                ),
                hidden = mapOf(tv.tellypad.core.WatchItem("com.netflix.ninja", "Slow Horses").key to 100L),
                tmdbRecommendations = true,
            ),
        )
        val model = HomeModel(
            store,
            flowOf(listOf(tv.tellypad.core.TvApp("com.netflix.ninja", "Netflix"))),
            scope,
            now = { currentTime },
        )
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("netflix" to "com.netflix.ninja"),
            names = mapOf("com.netflix.ninja" to "Netflix"),
        )
        val searched = mutableListOf<String>()
        var trendingCalls = 0
        val source = object : TitleSource {
            override suspend fun search(query: String): List<Title> {
                searched += query
                return listOf(Title("tv/95480", "Slow Horses", "2022", popularity = 80.0))
            }
            override suspend fun details(id: String): TitleDetails = freshDetails(id)
            override suspend fun freshDetails(id: String): TitleDetails =
                TitleDetails(offers = listOf(Offer("Netflix", "GB", included = true)))
            override suspend fun recommendations(id: String): List<Title> =
                if (id == "tv/95480") listOf(Title("tv/300", "The Night Agent", "2023", popularity = 70.0)) else emptyList()
            override suspend fun trending(): List<Title> {
                trendingCalls++
                return listOf(Title("movie/400", "Dune", "2021", popularity = 95.0))
            }
        }

        // First refresh resolves only "Slow Horses" (restored because at=200 > hidden=100; ignores
        // fallback seen for Netflix and uninstalled app), fetches its recommendations, and tops up
        // Shows and Movies pools separately with trending.
        model.refreshTmdbRecommendations(source, watchable, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        assertEquals(listOf("Slow Horses"), searched)
        assertEquals(2, trendingCalls)
        val afterFirst = store.data.first()
        assertEquals(listOf("The Night Agent", "Dune"), afterFirst.cachedTmdbRecommendations.map { it.title })
        assertEquals(mapOf("slow horses" to "tv/95480"), afterFirst.watchingTmdbIds)

        // Second refresh after 6h reuses the cached Continue watching TMDB ID without calling search() again.
        currentTime += Recommendations.TMDB_REFRESH_MILLIS
        model.refreshTmdbRecommendations(source, watchable, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        assertEquals(listOf("Slow Horses"), searched)
        assertEquals(4, trendingCalls)

        // Hiding a recommendation removes it immediately and excludes it on subsequent refreshes.
        val toHide = store.data.first().cachedTmdbRecommendations.first { it.title == "The Night Agent" }
        model.hideRecommendation(toHide)
        scope.advanceUntilIdle()
        val afterHide = store.data.first()
        assertEquals(listOf("Dune"), afterHide.cachedTmdbRecommendations.map { it.title })
        assertTrue("tv/300" in afterHide.hiddenRecommendations)

        currentTime += Recommendations.TMDB_REFRESH_MILLIS
        model.refreshTmdbRecommendations(source, watchable, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        assertEquals(listOf("Dune"), store.data.first().cachedTmdbRecommendations.map { it.title })
    }

    @Test
    fun `followed shows do not starve Movies recommendations and recommendedOnHome blends PreviewPrograms`() = runTest {
        val store = MemoryStore(
            SavedState(
                tmdbRecommendations = true,
                tmdbKey = "test-key",
                followedSeries = (1..5).map { idx ->
                    FollowedSeries(tmdbId = "tv/$idx", name = "Followed Show $idx")
                },
            ),
        )
        val apps = listOf(
            tv.tellypad.core.TvApp("com.netflix.ninja", "Netflix"),
            tv.tellypad.core.TvApp("com.amazon.amazonvideo.livingroom", "Prime Video"),
            tv.tellypad.core.TvApp("com.google.android.videos", "Google TV"),
        )
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val model = HomeModel(store, flowOf(apps), scope, now = { 10_000L })
        val watchable = Watchable(
            home = "GB",
            packages = mapOf(
                "netflix" to "com.netflix.ninja",
                "prime" to "com.amazon.amazonvideo.livingroom",
                "googletv" to "com.google.android.videos",
            ),
            names = mapOf(
                "com.netflix.ninja" to "Netflix",
                "com.amazon.amazonvideo.livingroom" to "Prime Video",
                "com.google.android.videos" to "Google TV",
            ),
        )
        val source = object : TitleSource {
            override suspend fun search(query: String): List<Title> = emptyList()
            override suspend fun details(id: String): TitleDetails = freshDetails(id)
            override suspend fun freshDetails(id: String): TitleDetails =
                TitleDetails(offers = listOf(Offer("Amazon Prime Video", "GB", included = true)))
            override suspend fun recommendations(id: String): List<Title> =
                (1..12).map { n -> Title("tv/${id.removePrefix("tv/")}0$n", "Rec Show $id-$n", "2024", popularity = 50.0) }
            override suspend fun trendingShows(): List<Title> =
                listOf(Title("tv/999", "Trending Show", "2025", popularity = 99.0))
            override suspend fun trendingMovies(): List<Title> =
                listOf(Title("movie/888", "Prime Movie", "2025", popularity = 95.0))
        }

        model.refreshTmdbRecommendations(source, watchable, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        val saved = store.data.first()
        val (movies, shows) = saved.cachedTmdbRecommendations.partition(Recommendations::isMovie)
        assertEquals(Recommendations.MAX_ITEMS_PER_KIND, shows.size)
        assertEquals(listOf("Prime Movie"), movies.map { it.title })

        // recommendedOnHome blends on-device PreviewPrograms with purchased first, TMDB second, local after.
        val home = HomeState(
            watching = emptyList(),
            apps = tv.tellypad.core.HomeApps(dock = apps, others = emptyList(), hidden = emptyList()),
        )
        val shared = listOf(
            tv.tellypad.core.SharedProgram(
                packageName = "com.google.android.videos",
                title = "Owned Film",
                art = "https://example.invalid/owned.jpg",
                link = "play://owned",
                year = "2023",
                included = true,
                owned = true,
                isMovie = true,
            ),
            tv.tellypad.core.SharedProgram(
                packageName = "com.amazon.amazonvideo.livingroom",
                title = "Prime Local Film",
                art = "https://example.invalid/prime.jpg",
                link = "prime://local",
                year = "2024",
                included = true,
                owned = false,
                isMovie = true,
            ),
        )
        val blendedMovies = recommendedOnHome(home, saved, watchable, shared)
            .filter(Recommendations::isMovie)
        assertEquals(listOf("Owned Film", "Prime Movie", "Prime Local Film"), blendedMovies.map { it.title })

        // If the Movies pool fails on a subsequent refresh while Shows succeeds, cached Movies are preserved
        // and the refresh timestamp is not advanced so Movies can retry on the next visit.
        val failingMoviesSource = object : TitleSource {
            override suspend fun search(query: String): List<Title> = emptyList()
            override suspend fun details(id: String): TitleDetails = freshDetails(id)
            override suspend fun freshDetails(id: String): TitleDetails =
                TitleDetails(offers = listOf(Offer("Amazon Prime Video", "GB", included = true)))
            override suspend fun recommendations(id: String): List<Title> =
                listOf(Title("tv/777", "Fresh Show", "2026", popularity = 80.0))
            override suspend fun trendingShows(): List<Title> = emptyList()
            override suspend fun trendingMovies(): List<Title> = throw java.io.IOException("movies down")
        }
        model.refreshTmdbRecommendations(failingMoviesSource, watchable, force = true, dispatcher = dispatcher)
        scope.advanceUntilIdle()
        val afterPartialFailure = store.data.first()
        val (keptMovies, updatedShows) = afterPartialFailure.cachedTmdbRecommendations.partition(Recommendations::isMovie)
        assertEquals(listOf("Prime Movie"), keptMovies.map { it.title })
        assertEquals(listOf("Fresh Show"), updatedShows.map { it.title })
    }

    @Test
    fun `recommendedOnHome surfaces YouTube TYPE_CLIP rows in Videos and deduplicates against uploads, Watch later, and hidden videos`() {
        val yt = tv.tellypad.core.TvApp("com.google.android.youtube.tv", "YouTube")
        val channel = tv.tellypad.core.FollowedYouTubeChannel("UC0intLFzLaudFG-xAvUEO-A", "Blender Studio")
        val upload = tv.tellypad.core.FollowedYouTubeUpdate(
            channel,
            tv.tellypad.core.YouTubeChannelVideo("aaaaaaaaaaa", "Followed Upload", 10_000L),
        )
        val savedLater = tv.tellypad.core.WatchLater.from(
            tv.tellypad.core.YouTubeVideo(id = "bbbbbbbbbbb", title = "Saved For Later", channel = "Chan", thumbnail = null),
        )
        val home = HomeState(
            watching = emptyList(),
            apps = tv.tellypad.core.HomeApps(dock = listOf(yt), others = emptyList(), hidden = emptyList()),
            youtubeUpdates = listOf(upload),
            later = listOf(savedLater),
            laterKeys = setOf(savedLater.key),
        )
        val doneLater = tv.tellypad.core.WatchLater.from(
            tv.tellypad.core.YouTubeVideo(id = "eeeeeeeeeee", title = "Already Finished", channel = "Chan", thumbnail = null),
        ).copy(done = true)
        val saved = SavedState(
            watchLater = listOf(savedLater, doneLater),
            hiddenYouTubeVideos = setOf("ccccccccccc"),
        )
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("youtube" to yt.packageName),
            names = mapOf(yt.packageName to yt.label),
        )
        val shared = listOf(
            tv.tellypad.core.SharedProgram(
                packageName = yt.packageName,
                title = "Followed Upload",
                art = "https://i.ytimg.com/vi/aaaaaaaaaaa/hqdefault.jpg",
                link = "https://www.youtube.com/watch?v=aaaaaaaaaaa",
                isMovie = false,
                isClip = true,
            ),
            tv.tellypad.core.SharedProgram(
                packageName = yt.packageName,
                title = "Saved For Later",
                art = "https://i.ytimg.com/vi/bbbbbbbbbbb/hqdefault.jpg",
                link = "https://www.youtube.com/watch?v=bbbbbbbbbbb",
                isMovie = false,
                isClip = true,
            ),
            tv.tellypad.core.SharedProgram(
                packageName = yt.packageName,
                title = "Hidden Video",
                art = "https://i.ytimg.com/vi/ccccccccccc/hqdefault.jpg",
                link = "https://www.youtube.com/watch?v=ccccccccccc",
                isMovie = false,
                isClip = true,
            ),
            tv.tellypad.core.SharedProgram(
                packageName = yt.packageName,
                title = "Already Finished",
                art = "https://i.ytimg.com/vi/eeeeeeeeeee/hqdefault.jpg",
                link = "https://www.youtube.com/watch?v=eeeeeeeeeee",
                isMovie = false,
                isClip = true,
            ),
            tv.tellypad.core.SharedProgram(
                packageName = yt.packageName,
                title = "Fresh YouTube Rec",
                art = "https://i.ytimg.com/vi/ddddddddddd/hqdefault.jpg",
                link = "https://www.youtube.com/watch?v=ddddddddddd",
                isMovie = false,
                isClip = true,
            ),
            tv.tellypad.core.SharedProgram(
                packageName = yt.packageName,
                title = "Fresh YouTube Rec",
                art = "https://i.ytimg.com/vi/fffffffffff/hqdefault.jpg",
                link = "https://www.youtube.com/watch?v=fffffffffff",
                isMovie = false,
                isClip = true,
            ),
        )

        val recs = recommendedOnHome(home, saved, watchable, shared)
        assertEquals(
            listOf(
                "rec/shared/video/com.google.android.youtube.tv/ddddddddddd",
                "rec/shared/video/com.google.android.youtube.tv/fffffffffff",
            ),
            recs.map { it.key },
        )
        assertEquals("ddddddddddd", tv.tellypad.core.WatchLater.from(recs.first()).youTubeId)

        val rows = tv.tellypad.core.UpNext.rows(
            uploads = emptyList(),
            later = emptyList(),
            recommendations = recs,
        )
        val videoCards = rows[tv.tellypad.core.HomeSection.VIDEOS].orEmpty()
        assertTrue(videoCards.first() is tv.tellypad.core.UpNext.Pick)
        assertEquals(2, videoCards.filterIsInstance<tv.tellypad.core.UpNext.Recommendation>().size)
    }

    @Test
    fun `loadMoreTmdbRecommendations paginates discover pages, skips shown and hidden titles, and stops when exhausted`() = runTest {
        val store = MemoryStore(
            SavedState(
                tmdbRecommendations = true,
                tmdbKey = "test-key",
                hiddenRecommendations = setOf("tv/2"),
            ),
        )
        val apps = listOf(tv.tellypad.core.TvApp("com.netflix.ninja", "Netflix"))
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val model = HomeModel(store, flowOf(apps), scope, now = { 10_000L })
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("netflix" to "com.netflix.ninja"),
            names = mapOf("com.netflix.ninja" to "Netflix"),
        )
        val requestedPages = mutableListOf<Int>()
        val source = object : TitleSource {
            override suspend fun search(query: String): List<Title> = emptyList()
            override suspend fun details(id: String): TitleDetails =
                TitleDetails(offers = listOf(Offer("Netflix", "GB", included = true)))
            override suspend fun wellRated(
                serviceIds: Set<String>,
                country: String,
                plans: Set<String>,
                channels: Set<String>,
                isMovie: Boolean,
                page: Int,
            ): tv.tellypad.core.TitlePage {
                requestedPages += page
                val start = (page - 1) * 10 + 1
                val titles = (start until start + 10).map { n ->
                    Title("tv/$n", "Discover Show $n", "2024", popularity = 100.0 - n)
                }
                return tv.tellypad.core.TitlePage(titles = titles, pages = 2)
            }
        }

        // First call skips already-shown tv/1 and hidden tv/2, fills LOAD_MORE_BATCH across pages 1 and 2.
        val firstBatch = model.loadMoreTmdbRecommendations(
            isMovie = false,
            source = source,
            watchable = watchable,
            alreadyShownIds = setOf("tv/1"),
            dispatcher = dispatcher,
        )
        assertEquals(listOf(1, 2), requestedPages)
        assertEquals(Recommendations.LOAD_MORE_BATCH, firstBatch.size)
        assertTrue(firstBatch.none { it.tmdbId == "tv/1" || it.tmdbId == "tv/2" })
        assertEquals("tv/3", firstBatch.first().tmdbId)
        assertEquals(Recommendations.LOAD_MORE_BATCH, store.data.first().cachedTmdbRecommendations.size)

        // Second call sees all pages exhausted and makes no further network requests.
        val secondBatch = model.loadMoreTmdbRecommendations(
            isMovie = false,
            source = source,
            watchable = watchable,
            alreadyShownIds = setOf("tv/1") + firstBatch.mapNotNull { it.tmdbId },
            dispatcher = dispatcher,
        )
        assertEquals(emptyList<tv.tellypad.core.RecommendedTitle>(), secondBatch)
        assertEquals(listOf(1, 2), requestedPages)
    }
}
