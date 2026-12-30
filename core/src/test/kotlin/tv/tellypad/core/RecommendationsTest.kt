package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationsTest {
    @Test
    fun `matches Continue watching seed titles and prefers TV series when marked as a new episode`() {
        assertEquals("fargo", Recommendations.watchingSeedKey("Fargo!"))
        val showWatch = WatchItem("com.netflix.ninja", "Fargo", isNew = true)
        val filmWatch = WatchItem("com.netflix.ninja", "Fargo")
        val results = listOf(
            Title("movie/275", "Fargo", "1996", popularity = 80.0),
            Title("tv/60622", "Fargo", "2014", popularity = 70.0),
            Title("movie/999", "Fargo Documentary", "2010", popularity = 90.0),
        )
        assertEquals("tv/60622", Recommendations.matchWatchingSeed(showWatch, results))
        assertEquals("movie/275", Recommendations.matchWatchingSeed(filmWatch, results))
        assertNull(Recommendations.matchWatchingSeed(WatchItem("com.netflix.ninja", "No Match"), results))
    }

    @Test
    fun `falls back to TMDB trending when seeds do not fill the candidate limit`() {
        val seedRec = Title("tv/10", "Dark", "2017", popularity = 50.0)
        val trend1 = Title("movie/20", "Dune", "2021", popularity = 95.0)
        val trend2 = Title("tv/10", "Dark", "2017", popularity = 50.0)
        val trendWatched = Title("tv/30", "Severance", "2022", popularity = 99.0)
        val trendSeed = Title("movie/40", "Seed Film", "2023", popularity = 98.0)

        val candidates = Recommendations.selectTmdbCandidates(
            perSeed = listOf(listOf(seedRec)),
            followedIds = emptySet(),
            watching = listOf(WatchItem("com.apple.atve.androidtv.appletv", "Severance")),
            trending = listOf(trend1, trend2, trendWatched, trendSeed),
            excludedIds = setOf("movie/40"),
            limit = 5,
        )

        assertEquals(listOf("tv/10", "movie/20"), candidates.map { it.id })
        assertTrue(Recommendations.selectTmdbCandidates(emptyList(), emptySet(), trending = listOf(trend1), limit = 0).isEmpty())
    }

    @Test
    fun `refreshes TMDB recommendations when never checked or older than six hours`() {
        assertTrue(Recommendations.needsTmdbRefresh(0L, 1_000L))
        assertTrue(!Recommendations.needsTmdbRefresh(1_000L, 1_000L + Recommendations.TMDB_REFRESH_MILLIS - 1))
        assertTrue(Recommendations.needsTmdbRefresh(1_000L, 1_000L + Recommendations.TMDB_REFRESH_MILLIS))
    }

    @Test
    fun `ranks TMDB recommendation candidates by seed overlap, excluding followed and watching`() {
        val followed = Title("tv/1", "Followed Show", "2022", popularity = 999.0)
        val watchingTitle = Title("tv/2", "Watching Show", "2021", popularity = 888.0)
        val sharedRec = Title("tv/3", "Shared Pick", "2023", popularity = 10.0, score = 8.0)
        val popularRec = Title("tv/4", "Popular Pick", "2024", popularity = 100.0, score = 7.5)

        val candidates = Recommendations.selectTmdbCandidates(
            perSeed = listOf(
                listOf(followed, sharedRec, popularRec),
                listOf(watchingTitle, sharedRec),
            ),
            followedIds = setOf("tv/1"),
            watching = listOf(WatchItem("com.netflix.ninja", "Watching Show!")),
        )

        assertEquals(listOf("tv/3", "tv/4"), candidates.map { it.id })
    }

    @Test
    fun `keeps only TMDB recommendations included on Your services and blends into one deduplicated row`() {
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("netflix" to "com.netflix.ninja", "apple" to "com.apple.atve.androidtv.appletv"),
            names = mapOf("com.netflix.ninja" to "Netflix", "com.apple.atve.androidtv.appletv" to "Apple TV"),
        )
        val includedShow = Title(
            id = "tv/10",
            name = "Dark",
            year = "2017",
            art = "https://image.tmdb.org/t/p/w300/dark.jpg",
            details = TitleDetails(
                offers = listOf(Offer("Netflix", "GB", included = true)),
                wikidataId = "Q30640301",
            ),
        )
        val duplicateLocal = Title(
            id = "tv/11",
            name = "Blue Planet II",
            year = "2017",
            details = TitleDetails(offers = listOf(Offer("Netflix", "GB", included = true))),
        )
        val rentOnly = Title(
            id = "tv/12",
            name = "Paid Only",
            year = "2023",
            details = TitleDetails(offers = listOf(Offer("Apple TV", "GB", included = false))),
        )
        val tmdbRecs = Recommendations.fromTmdbCandidates(
            detailed = listOf(includedShow, duplicateLocal, rentOnly),
            followedIds = emptySet(),
            watching = emptyList(),
            watchable = watchable,
        )
        assertEquals(listOf("Dark", "Blue Planet II"), tmdbRecs.map { it.title })
        assertEquals("Q30640301", tmdbRecs[0].wikidataId)

        val localRecs = listOf(
            RecommendedTitle(
                key = "rec/shared/tv/bbc/blue-planet-ii/2017",
                title = "Blue Planet II",
                packageName = "bbc.iplayer.android",
                serviceName = "BBC iPlayer",
                directLink = "iplayer://bp",
                year = "2017",
            ),
        )
        val blended = Recommendations.blend(localRecs, tmdbRecs)
        // Local comes first with its directLink; duplicate "Blue Planet II" from TMDB is dropped; "Dark" is appended.
        assertEquals(listOf("Blue Planet II", "Dark"), blended.map { it.title })
        assertEquals("iplayer://bp", blended[0].directLink)
        assertEquals("rec/tmdb/tv/10", blended[1].key)

        // Deselecting Netflix in Your services removes cached Netflix TMDB recommendations immediately.
        val afterDeselect = Recommendations.blend(localRecs, tmdbRecs, allowedTmdbPackages = setOf("bbc.iplayer.android"))
        assertEquals(listOf("Blue Planet II"), afterDeselect.map { it.title })

        // Following a cached TMDB recommendation removes it on the next Home visit.
        val afterFollow = Recommendations.blend(localRecs, tmdbRecs, followedIds = setOf("tv/10"))
        assertEquals(listOf("Blue Planet II"), afterFollow.map { it.title })

        // Even when local fills the default MAX_ITEMS limit, TMDB picks are interleaved instead of starved.
        val fullLocal = (1..Recommendations.MAX_ITEMS).map { idx ->
            RecommendedTitle("rec/shared/movie/bbc/film-$idx", "Local Film $idx", "bbc.iplayer.android", "BBC iPlayer")
        }
        val interleaved = Recommendations.blend(fullLocal, tmdbRecs, limit = Recommendations.MAX_ITEMS)
        assertEquals(Recommendations.MAX_ITEMS, interleaved.size)
        assertEquals("Local Film 1", interleaved[0].title)
        assertEquals("Dark", interleaved[1].title)
        assertEquals("Local Film 2", interleaved[2].title)

        // Changing an app's Tellyport region excludes cached TMDB recommendations from the old region.
        val cachedUsRec = tmdbRecs[0].copy(regionCountry = "US", profileId = "us-1")
        val watchableGb = Watchable(home = "GB", packages = mapOf("netflix" to "com.netflix.ninja"))
        assertTrue(Recommendations.blend(emptyList(), listOf(cachedUsRec), watchable = watchableGb).isEmpty())
        val watchableUs = watchableGb.copy(appRegions = mapOf("com.netflix.ninja" to listOf(AppRegion("US", "New York", "us-1"))))
        assertEquals(listOf("Dark"), Recommendations.blend(emptyList(), listOf(cachedUsRec), watchable = watchableUs).map { it.title })

        // Deduplicating against followed series hides local same-name cards and matching TMDB IDs,
        // but keeps distinct TMDB works that happen to share a title (e.g. film vs TV series).
        val followedFargo = listOf(FollowedSeries(tmdbId = "tv/60622", name = "Fargo"))
        val localFargo = RecommendedTitle(
            key = "rec/shared/tv/bbc/fargo",
            title = "Fargo",
            packageName = "bbc.iplayer.android",
            serviceName = "BBC iPlayer",
        )
        val tmdbFargoFilm = RecommendedTitle(
            key = "rec/tmdb/movie/275",
            title = "Fargo",
            packageName = "com.netflix.ninja",
            serviceName = "Netflix",
            tmdbId = "movie/275",
        )
        val tmdbFargoSeries = RecommendedTitle(
            key = "rec/tmdb/tv/60622",
            title = "Fargo",
            packageName = "com.netflix.ninja",
            serviceName = "Netflix",
            tmdbId = "tv/60622",
        )
        val afterFollowedSeries = Recommendations.blend(
            local = listOf(localFargo),
            tmdb = listOf(tmdbFargoFilm, tmdbFargoSeries),
            followedSeries = followedFargo,
        )
        assertEquals(listOf("rec/tmdb/movie/275"), afterFollowedSeries.map { it.key })

        // Hidden recommendations are excluded by hideKey (tmdbId or key).
        assertEquals("movie/275", Recommendations.hideKey(tmdbFargoFilm))
        assertEquals("rec/shared/tv/bbc/fargo", Recommendations.hideKey(localFargo))
        assertTrue(
            Recommendations.blend(
                local = listOf(localFargo),
                tmdb = listOf(tmdbFargoFilm),
                hiddenIds = setOf("movie/275", "rec/shared/tv/bbc/fargo"),
            ).isEmpty(),
        )

        // Following.matchShow matches only TV series with the same normalized name.
        val candidates = listOf(
            Title("movie/275", "Fargo", "1996", popularity = 80.0),
            Title("tv/60622", "Fargo", "2014", popularity = 70.0),
        )
        assertEquals("tv/60622", Following.matchShow("Fargo!", candidates)?.id)
        assertNull(Following.matchShow("Unknown Show", candidates))
    }
}
