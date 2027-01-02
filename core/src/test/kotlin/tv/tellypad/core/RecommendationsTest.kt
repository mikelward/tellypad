package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        // "Blue Planet II" is in both TMDB and local, so it's boosted ahead of plain TMDB "Dark".
        // Because local is a different app and not purchased, it keeps Netflix (the higher-ranked TMDB option) without mixing links.
        assertEquals(listOf("Blue Planet II", "Dark"), blended.map { it.title })
        assertEquals("rec/tmdb/tv/11", blended[0].key)
        assertNull(blended[0].directLink)
        assertEquals("rec/tmdb/tv/10", blended[1].key)
        // Hiding a blended card records both its TMDB ID and absorbed local key so it doesn't return on the next visit.
        val hideAllKeys = Recommendations.hideKeys(blended[0])
        assertEquals(setOf("tv/11", "rec/shared/tv/bbc/blue-planet-ii/2017"), hideAllKeys)
        assertEquals(listOf("Dark"), Recommendations.blend(localRecs, tmdbRecs, hiddenIds = hideAllKeys).map { it.title })

        // When the matching local row is from the same app, its directLink is attached to the boosted TMDB card.
        val sameAppLocal = listOf(
            RecommendedTitle(
                key = "rec/shared/tv/netflix/blue-planet-ii/2017",
                title = "Blue Planet II",
                packageName = "com.netflix.ninja",
                serviceName = "Netflix",
                directLink = "https://www.netflix.com/title/80220938",
                year = "2017",
            ),
        )
        val blendedSameApp = Recommendations.blend(sameAppLocal, tmdbRecs)
        assertEquals("https://www.netflix.com/title/80220938", blendedSameApp[0].directLink)

        // Deselecting Netflix in Your services removes cached Netflix TMDB recommendations immediately.
        val afterDeselect = Recommendations.blend(localRecs, tmdbRecs, allowedTmdbPackages = setOf("bbc.iplayer.android"))
        assertEquals(listOf("Blue Planet II"), afterDeselect.map { it.title })

        // Following a cached TMDB recommendation removes it on the next Home visit.
        val afterFollow = Recommendations.blend(localRecs, tmdbRecs, followedIds = setOf("tv/10"))
        assertEquals(listOf("Blue Planet II"), afterFollow.map { it.title })

        // Non-purchased local items rank below TMDB so lower-quality PreviewPrograms don't crowd out TMDB picks.
        val fullLocal = (1..Recommendations.MAX_ITEMS).map { idx ->
            RecommendedTitle("rec/shared/movie/bbc/film-$idx", "Local Film $idx", "bbc.iplayer.android", "BBC iPlayer")
        }
        val ranked = Recommendations.blend(fullLocal, tmdbRecs, limit = Recommendations.MAX_ITEMS)
        assertEquals(Recommendations.MAX_ITEMS, ranked.size)
        assertEquals("Dark", ranked[0].title)
        assertEquals("Blue Planet II", ranked[1].title)
        assertEquals("Local Film 1", ranked[2].title)

        // Purchased local items beat both TMDB and regular local rows (and upgrade matching TMDB titles).
        val purchasedLocal = listOf(
            RecommendedTitle(
                key = "rec/shared/tv/google/dark/2017",
                title = "Dark",
                packageName = "com.google.android.videos",
                serviceName = "Google TV",
                directLink = "https://play.google.com/store/tv/show?id=dark",
                year = "2017",
                owned = true,
            ),
            RecommendedTitle(
                key = "rec/shared/movie/google/interstellar/2014",
                title = "Interstellar",
                packageName = "com.google.android.videos",
                serviceName = "Google TV",
                directLink = "https://play.google.com/store/movies/details?id=interstellar",
                year = "2014",
                owned = true,
            ),
        )
        val withPurchased = Recommendations.blend(purchasedLocal + fullLocal.take(2), tmdbRecs)
        assertEquals(listOf("Dark", "Interstellar", "Blue Planet II", "Local Film 1", "Local Film 2"), withPurchased.map { it.title })
        assertEquals("com.google.android.videos", withPurchased[0].packageName)
        assertEquals(true, withPurchased[0].owned)
        assertEquals("https://play.google.com/store/tv/show?id=dark", withPurchased[0].directLink)
        assertEquals(true, withPurchased[1].owned)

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

    @Test
    fun `fromSharedPrograms ranks purchased first, scores metadata quality, caps per app, and classifies movies and shows`() {
        val programs = listOf(
            SharedProgram("com.amazon.amazonvideo.livingroom", "Sparse Film", art = null, link = null, year = null, included = true, isMovie = true),
            SharedProgram("com.amazon.amazonvideo.livingroom", "Rich Film 1", art = "https://example.invalid/1.jpg", link = "prime://1", year = "2024", included = true, isMovie = true),
            SharedProgram("com.amazon.amazonvideo.livingroom", "Rich Film 2", art = "https://example.invalid/2.jpg", link = "prime://2", year = "2023", included = true, isMovie = true),
            SharedProgram("com.amazon.amazonvideo.livingroom", "Paid Only", art = "https://example.invalid/p.jpg", link = "prime://p", year = "2025", included = false, owned = false, isMovie = true),
            SharedProgram("com.google.android.videos", "Owned Film", art = "https://example.invalid/o.jpg", link = "play://o", year = "2022", included = true, owned = true, isMovie = true),
            SharedProgram("com.google.android.youtube.tv", "YouTube Free Film", art = "https://example.invalid/y.jpg", link = "yt://film", year = "2020", included = true, isMovie = true),
            SharedProgram("bbc.iplayer.android", "Blue Planet", art = "https://example.invalid/b.jpg", link = "iplayer://b", year = "2017", included = true, isMovie = false),
        )
        val appNames = mapOf(
            "com.amazon.amazonvideo.livingroom" to "Prime Video",
            "com.google.android.videos" to "Google TV",
            "com.google.android.youtube.tv" to "YouTube",
            "bbc.iplayer.android" to "BBC iPlayer",
        )
        val built = Recommendations.fromSharedPrograms(
            programs = programs,
            appNames = appNames,
            allowedServicePackages = appNames.keys,
            maxPerApp = 2,
        )
        val (movies, shows) = built.partition(Recommendations::isMovie)
        assertEquals(listOf("Blue Planet"), shows.map { it.title })
        // Owned Film first; then Prime Video & YouTube interleaved with highest-quality Prime rows first;
        // Paid Only excluded; Sparse Film dropped by maxPerApp = 2.
        assertEquals(listOf("Owned Film", "Rich Film 1", "YouTube Free Film", "Rich Film 2"), movies.map { it.title })

        // WatchLater.kind routes shared movie/show recommendations (even from YouTube) into Movies and Shows, not Videos/Other.
        val ytMovie = movies.first { it.title == "YouTube Free Film" }
        assertEquals(PickKind.MOVIE, WatchLater.kind(WatchLater.from(ytMovie)))
        assertEquals(PickKind.SHOW, WatchLater.kind(WatchLater.from(shows.single())))

        // When maxPerApp is applied in blend() instead of fromSharedPrograms(), hiding top-ranked rows
        // does not consume the per-app cap and lower-ranked alternatives backfill cleanly.
        val uncapped = Recommendations.fromSharedPrograms(
            programs = programs,
            appNames = appNames,
            allowedServicePackages = appNames.keys,
        ).filter(Recommendations::isMovie)
        val afterHideTop = Recommendations.blend(
            local = uncapped,
            tmdb = emptyList(),
            hiddenIds = setOf(
                uncapped.first { it.title == "Rich Film 1" }.key,
                uncapped.first { it.title == "Rich Film 2" }.key,
            ),
            maxLocalPerApp = 2,
        )
        assertEquals(listOf("Owned Film", "YouTube Free Film", "Sparse Film"), afterHideTop.map { it.title })

        // Following a TV series does not hide a local/purchased film of the same name.
        val localFargoFilm = RecommendedTitle(
            key = "rec/shared/movie/google/fargo/1996",
            title = "Fargo",
            packageName = "com.google.android.videos",
            serviceName = "Google TV",
            year = "1996",
            owned = true,
        )
        val keptMovieWithFollowedShow = Recommendations.blend(
            local = listOf(localFargoFilm),
            tmdb = emptyList(),
            followedSeries = listOf(FollowedSeries(tmdbId = "tv/60622", name = "Fargo")),
        )
        assertEquals(listOf(localFargoFilm.key), keptMovieWithFollowedShow.map { it.key })

        // Unmatched local recommendations are deduplicated across apps, preferring purchased and keeping aliasKeys.
        val primeDune = RecommendedTitle(
            key = "rec/shared/movie/prime/dune/2021",
            title = "Dune",
            packageName = "com.amazon.amazonvideo.livingroom",
            serviceName = "Prime Video",
            year = "2021",
        )
        val googleDuneOwned = RecommendedTitle(
            key = "rec/shared/movie/google/dune/2021",
            title = "Dune",
            packageName = "com.google.android.videos",
            serviceName = "Google TV",
            year = "2021",
            owned = true,
        )
        val dedupedLocal = Recommendations.blend(
            local = listOf(primeDune, googleDuneOwned),
            tmdb = emptyList(),
        )
        assertEquals(1, dedupedLocal.size)
        assertEquals("com.google.android.videos", dedupedLocal[0].packageName)
        assertEquals(true, dedupedLocal[0].owned)
        assertEquals(setOf(googleDuneOwned.key, primeDune.key), Recommendations.hideKeys(dedupedLocal[0]))
        // WatchLater.key reconciles local recommendations (rec/shared/...) with Search/Browse catalog saves (shared/...).
        assertEquals(
            WatchLater.titleKey("shared/movie/google/dune/2021"),
            WatchLater.key(googleDuneOwned),
        )
    }

    @Test
    fun `blendVideos matches by YouTube video ID ignoring renames, preserves distinct IDs, and uses canonical WatchLater video key`() {
        val ytPkg = "com.google.android.youtube.tv"
        val channel = FollowedYouTubeChannel("UC0intLFzLaudFG-xAvUEO-A", "Blender Studio")
        val upload = FollowedYouTubeUpdate(channel, YouTubeChannelVideo("aaaaaaaaaaa", "Original Title", 10_000L))
        val doneLater = WatchLater.from(YouTubeVideo(id = "bbbbbbbbbbb", title = "Old Title", channel = "Chan", thumbnail = null))
            .copy(done = true)
        val local = Recommendations.fromSharedPrograms(
            programs = listOf(
                SharedProgram(ytPkg, "Renamed Upload", link = "https://www.youtube.com/watch?v=aaaaaaaaaaa", isMovie = false, isClip = true),
                SharedProgram(ytPkg, "Renamed Done Save", link = "https://www.youtube.com/watch?v=bbbbbbbbbbb", isMovie = false, isClip = true),
                SharedProgram(ytPkg, "Hidden Clip", link = "https://www.youtube.com/watch?v=ccccccccccc", isMovie = false, isClip = true),
                SharedProgram(ytPkg, "Same Title", link = "https://www.youtube.com/watch?v=ddddddddddd", isMovie = false, isClip = true),
                SharedProgram(ytPkg, "Same Title", link = "https://www.youtube.com/watch?v=eeeeeeeeeee", isMovie = false, isClip = true),
            ),
            appNames = mapOf(ytPkg to "YouTube"),
        )

        val blended = Recommendations.blendVideos(
            local = local,
            uploads = listOf(upload),
            watchLater = listOf(doneLater),
            hiddenVideoIds = setOf("ccccccccccc"),
        )
        assertEquals(
            listOf(
                "rec/shared/video/$ytPkg/ddddddddddd",
                "rec/shared/video/$ytPkg/eeeeeeeeeee",
            ),
            blended.map { it.key },
        )
        // Canonical WatchLater key matches YouTube search/playlist saves (video:<id>).
        assertEquals(WatchLater.videoKey("ddddddddddd"), WatchLater.key(blended.first()))
        assertEquals(WatchLater.videoKey("ddddddddddd"), WatchLater.from(blended.first()).key)
    }

    @Test
    fun `shouldLoadMore triggers once focus enters the trailing threshold`() {
        assertFalse(Recommendations.shouldLoadMore(focusedIndex = 0, totalCount = 0))
        assertFalse(Recommendations.shouldLoadMore(focusedIndex = -1, totalCount = 20))
        assertFalse(Recommendations.shouldLoadMore(focusedIndex = 0, totalCount = 20, threshold = 6))
        assertFalse(Recommendations.shouldLoadMore(focusedIndex = 12, totalCount = 20, threshold = 6))
        assertTrue(Recommendations.shouldLoadMore(focusedIndex = 13, totalCount = 20, threshold = 6))
        assertTrue(Recommendations.shouldLoadMore(focusedIndex = 19, totalCount = 20, threshold = 6))
        assertTrue(Recommendations.shouldLoadMore(focusedIndex = 0, totalCount = 5, threshold = 6))
    }

    @Test
    fun `appendUnique preserves order, skips duplicates and excluded keys, and keeps same title across movie and show`() {
        val existing = listOf(
            RecommendedTitle(
                key = "rec/tmdb/tv/1",
                title = "Fargo",
                packageName = "com.netflix.ninja",
                serviceName = "Netflix",
                tmdbId = "tv/1",
                aliasKeys = listOf("rec/shared/tv/com.netflix.ninja/fargo"),
            ),
            RecommendedTitle(
                key = "rec/tmdb/tv/2",
                title = "Dark",
                packageName = "com.netflix.ninja",
                serviceName = "Netflix",
                tmdbId = "tv/2",
            ),
        )
        val incoming = listOf(
            // Duplicate by TMDB ID
            RecommendedTitle("rec/tmdb/tv/1", "Fargo", "com.netflix.ninja", "Netflix", tmdbId = "tv/1"),
            // Duplicate by alias key
            RecommendedTitle("rec/shared/tv/com.netflix.ninja/fargo", "Fargo (2014)", "com.netflix.ninja", "Netflix"),
            // Duplicate by normalized title within same kind
            RecommendedTitle("rec/tmdb/tv/99", "DARK!", "com.netflix.ninja", "Netflix", tmdbId = "tv/99"),
            // Excluded key
            RecommendedTitle("rec/tmdb/tv/3", "Excluded Show", "com.netflix.ninja", "Netflix", tmdbId = "tv/3"),
            // Same title but movie (different kind) -> kept
            RecommendedTitle("rec/tmdb/movie/275", "Fargo", "com.netflix.ninja", "Netflix", tmdbId = "movie/275"),
            // Fresh show -> kept
            RecommendedTitle("rec/tmdb/tv/4", "Severance", "com.apple.atve.androidtv.appletv", "Apple TV+", tmdbId = "tv/4"),
        )
        val merged = Recommendations.appendUnique(existing, incoming, excludedKeys = setOf("tv/3"))
        assertEquals(
            listOf("rec/tmdb/tv/1", "rec/tmdb/tv/2", "rec/tmdb/movie/275", "rec/tmdb/tv/4"),
            merged.map { it.key },
        )
        // Returns the same list instance when nothing new is appended.
        val unchanged = Recommendations.appendUnique(merged, listOf(incoming.last()))
        assertTrue(unchanged === merged)
    }
}
