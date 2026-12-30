package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationsTest {
    private val appNames = mapOf(
        "com.netflix.ninja" to "Netflix",
        "bbc.iplayer.android" to "BBC iPlayer",
        "com.disney.disneyplus" to "Disney+",
        "org.example.localtv" to "Local TV",
    )

    @Test
    fun `filters to installed allowed services, skips paid rows, and excludes Continue watching`() {
        val programs = listOf(
            SharedProgram("com.netflix.ninja", "Stranger Things", art = "https://example.invalid/st.jpg", link = "netflix://st", isMovie = false),
            SharedProgram("bbc.iplayer.android", "Blue Planet", art = "https://example.invalid/bp.jpg", link = "iplayer://bp", year = "2017", isMovie = false),
            SharedProgram("bbc.iplayer.android", "Paid Film", art = "https://example.invalid/paid.jpg", link = "iplayer://paid", included = false, isMovie = true),
            SharedProgram("com.disney.disneyplus", "Andor", art = "https://example.invalid/andor.jpg", link = "disney://andor", isMovie = false),
            SharedProgram("com.uninstalled.app", "Missing App Show", art = "https://example.invalid/m.jpg", link = "missing://1", isMovie = false),
            SharedProgram("org.example.localtv", "Local News", art = "https://example.invalid/ln.jpg", link = "local://1", isMovie = false),
        )
        val watching = listOf(WatchItem("bbc.iplayer.android", "Blue Planet!"))

        val result = Recommendations.fromSharedCatalog(
            programs = programs,
            watching = watching,
            appNames = appNames,
            allowedServicePackages = setOf("com.netflix.ninja", "bbc.iplayer.android"),
            appOrder = listOf("com.netflix.ninja", "bbc.iplayer.android", "org.example.localtv"),
        )

        // Disney+ excluded (disabled in Your services), Paid Film excluded (not included),
        // Blue Planet excluded (already in Continue watching), Missing App excluded (not installed),
        // Local TV kept (outside known-services list).
        assertEquals(listOf("Stranger Things", "Local News"), result.map { it.title })
        assertEquals(listOf("Netflix", "Local TV"), result.map { it.serviceName })
    }

    @Test
    fun `deduplicates across apps preferring art, directLink, and higher-ranked app`() {
        val programs = listOf(
            SharedProgram("com.disney.disneyplus", "Dune", art = null, link = "disney://dune", year = "2021", isMovie = true),
            SharedProgram("bbc.iplayer.android", "Dune", art = "https://example.invalid/dune-bb.jpg", link = null, year = "2021", isMovie = true),
            SharedProgram("com.netflix.ninja", "Dune", art = "https://example.invalid/dune-nf.jpg", link = "netflix://dune", year = "2021", isMovie = true),
        )

        val result = Recommendations.fromSharedCatalog(
            programs = programs,
            watching = emptyList(),
            appNames = appNames,
            appOrder = listOf("bbc.iplayer.android", "com.netflix.ninja", "com.disney.disneyplus"),
        )

        // Netflix wins over Disney+ (has art) and over BBC iPlayer (has directLink).
        assertEquals(1, result.size)
        assertEquals("com.netflix.ninja", result.single().packageName)
        assertEquals("netflix://dune", result.single().directLink)
        assertEquals("rec/shared/movie/com.netflix.ninja/dune/2021", result.single().key)
    }

    @Test
    fun `interleaves round-robin across apps in user order and puts items with art first`() {
        val programs = listOf(
            SharedProgram("com.netflix.ninja", "No Art Show", art = null, link = "netflix://1", isMovie = false),
            SharedProgram("com.netflix.ninja", "Netflix One", art = "https://example.invalid/n1.jpg", link = "netflix://2", isMovie = false),
            SharedProgram("com.netflix.ninja", "Netflix Two", art = "https://example.invalid/n2.jpg", link = "netflix://3", isMovie = false),
            SharedProgram("bbc.iplayer.android", "iPlayer One", art = "https://example.invalid/b1.jpg", link = "iplayer://1", isMovie = false),
            SharedProgram("bbc.iplayer.android", "iPlayer Two", art = "https://example.invalid/b2.jpg", link = "iplayer://2", isMovie = false),
        )

        val result = Recommendations.fromSharedCatalog(
            programs = programs,
            watching = emptyList(),
            appNames = appNames,
            appOrder = listOf("bbc.iplayer.android", "com.netflix.ninja"),
            limit = 4,
        )

        // BBC iPlayer is ranked first, then Netflix; round-robin interleaves 1 from each, then 2nd from each.
        // Netflix's items with art come before "No Art Show".
        assertEquals(
            listOf("iPlayer One", "Netflix One", "iPlayer Two", "Netflix Two"),
            result.map { it.title },
        )
    }

    @Test
    fun `attaches single-profile region metadata and leaves multi-profile unspecified`() {
        val programs = listOf(
            SharedProgram("bbc.iplayer.android", "Traitors", art = "https://example.invalid/t.jpg", link = "iplayer://t", isMovie = false),
            SharedProgram("com.netflix.ninja", "Dark", art = "https://example.invalid/d.jpg", link = "netflix://d", isMovie = false),
        )
        val result = Recommendations.fromSharedCatalog(
            programs = programs,
            watching = emptyList(),
            appNames = appNames,
            appOrder = listOf("bbc.iplayer.android", "com.netflix.ninja"),
            appRegions = mapOf(
                "bbc.iplayer.android" to listOf(AppRegion("GB", "London", "gb-1", "🇬🇧")),
                "com.netflix.ninja" to listOf(AppRegion("GB", "London", "gb-1"), AppRegion("US", "New York", "us-1")),
            ),
        )

        assertEquals("gb-1", result[0].profileId)
        assertEquals("GB", result[0].regionCountry)
        assertEquals("London", result[0].regionName)
        assertEquals("🇬🇧", result[0].regionIcon)

        assertNull(result[1].profileId)
        assertNull(result[1].regionCountry)
        assertNull(result[1].regionName)
    }

    @Test
    fun `returns empty list when programs empty or limit non-positive`() {
        assertTrue(Recommendations.fromSharedCatalog(emptyList(), emptyList(), appNames).isEmpty())
        val p = listOf(SharedProgram("com.netflix.ninja", "Dark", isMovie = false))
        assertTrue(Recommendations.fromSharedCatalog(p, emptyList(), appNames, limit = 0).isEmpty())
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
    }
}
