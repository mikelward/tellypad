package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedCatalogTest {
    @Test
    fun `reads preview rows, skips hidden, non-film-show, or incomplete rows, and prefers thumbnail art`() {
        assertNull(SharedCatalog.read(PreviewRow("bbc.iplayer.android", "Blue Planet", browsable = 0L, null, null, null, type = SharedCatalog.TYPE_TV_SERIES)))
        assertNull(SharedCatalog.read(PreviewRow("", "Blue Planet", browsable = 1L, null, null, null, type = SharedCatalog.TYPE_TV_SERIES)))
        assertNull(SharedCatalog.read(PreviewRow("bbc.iplayer.android", "   ", browsable = 1L, null, null, null, type = SharedCatalog.TYPE_TV_SERIES)))
        // Non-film/show types (non-YouTube clip=4, channel=5, track=6, game=12, null) are skipped.
        assertNull(SharedCatalog.read(PreviewRow("com.netflix.ninja", "Dune clip", browsable = 1L, null, null, "netflix://1", type = 4L)))
        assertNull(SharedCatalog.read(PreviewRow("com.spotify.tv.android", "Album", browsable = 1L, null, null, "sp://1", type = 7L)))
        assertNull(SharedCatalog.read(PreviewRow("bbc.iplayer.android", "Untyped", browsable = 1L, null, null, "bb://1", type = null)))

        val item = SharedCatalog.read(
            PreviewRow(
                packageName = "bbc.iplayer.android",
                title = "Blue Planet II",
                browsable = 1L,
                poster = "https://example.invalid/poster.jpg",
                thumbnail = "https://example.invalid/thumb.jpg",
                link = "https://www.bbc.co.uk/iplayer/episode/p05j1jkp",
                releaseDate = "2017-10-29",
                type = SharedCatalog.TYPE_TV_SERIES,
            ),
        )
        assertEquals(
            SharedProgram(
                packageName = "bbc.iplayer.android",
                title = "Blue Planet II",
                art = "https://example.invalid/thumb.jpg",
                link = "https://www.bbc.co.uk/iplayer/episode/p05j1jkp",
                year = "2017",
                releaseDate = "2017-10-29",
                isMovie = false,
                isEpisode = false,
            ),
            item,
        )
    }

    @Test
    fun `deduplicates repeated preview rows and prefers series links over episode links`() {
        val deduped = SharedCatalog.deduplicate(
            listOf(
                SharedProgram("bbc.iplayer.android", "Traitors", art = null, link = "iplayer://ep1", isMovie = false, isEpisode = true),
                SharedProgram("bbc.iplayer.android", "Traitors", art = "https://example.invalid/t.jpg", link = null, isMovie = false, isEpisode = false),
                SharedProgram("bbc.iplayer.android", "traitors!", art = null, link = "iplayer://series", isMovie = false, isEpisode = false),
                SharedProgram("com.netflix.ninja", "Traitors", art = "https://example.invalid/n.jpg", link = "https://www.netflix.com/title/1", isMovie = false),
            ),
        )
        assertEquals(2, deduped.size)
        assertEquals("https://example.invalid/t.jpg", deduped[0].art)
        assertEquals("iplayer://series", deduped[0].link)
        assertEquals("com.netflix.ninja", deduped[1].packageName)
    }

    @Test
    fun `merges shared programs into existing TMDB titles with directLink and appends unmatched titles`() {
        val tmdbTitle = PersonalLibrary.MergedTitle(
            title = Title("movie/27205", "Inception"),
            age = "12A",
            options = listOf(WatchOption("Netflix", "com.netflix.ninja", "GB", included = true)),
            locating = false,
        )
        val shared = listOf(
            SharedProgram("com.netflix.ninja", "Inception", art = "https://example.invalid/inc.jpg", link = "https://www.netflix.com/title/70131314", isMovie = true),
            SharedProgram("bbc.iplayer.android", "Blue Planet", art = "https://example.invalid/bp.jpg", link = "https://www.bbc.co.uk/iplayer/episode/1", year = "2017", isMovie = false),
            SharedProgram("com.uninstalled.app", "Hidden App Show", link = "app://1", isMovie = false),
        )
        val appNames = mapOf(
            "com.netflix.ninja" to "Netflix",
            "bbc.iplayer.android" to "BBC iPlayer",
        )

        val merged = SharedCatalog.merge(shared, listOf(tmdbTitle), appNames)
        assertEquals(2, merged.size)
        // Existing TMDB title gets the directLink attached to its Netflix option and artwork backfilled.
        assertEquals("https://www.netflix.com/title/70131314", merged[0].options.single().directLink)
        assertEquals("https://example.invalid/inc.jpg", merged[0].title.art)
        // Unmatched shared program from installed app is appended; uninstalled app is skipped.
        assertEquals("Blue Planet", merged[1].title.name)
        assertEquals("BBC iPlayer", merged[1].options.single().serviceName)
        assertEquals("https://www.bbc.co.uk/iplayer/episode/1", merged[1].options.single().directLink)
    }

    @Test
    fun `does not attach a TV series link to a movie of the same name`() {
        val movie = PersonalLibrary.MergedTitle(
            title = Title("movie/1", "Fargo"),
            age = "18",
            options = listOf(WatchOption("Netflix", "com.netflix.ninja", "GB", included = true)),
            locating = false,
        )
        val series = SharedProgram("com.netflix.ninja", "Fargo", link = "https://www.netflix.com/title/series", isMovie = false)

        val merged = SharedCatalog.merge(listOf(series), listOf(movie), mapOf("com.netflix.ninja" to "Netflix"))
        assertEquals(2, merged.size)
        assertNull(merged[0].options.single().directLink)
        assertEquals("shared/tv/com.netflix.ninja/fargo", merged[1].title.id)
    }

    @Test
    fun `does not attach shared link when release year contradicts or multiple candidates are ambiguous`() {
        val dune2021 = PersonalLibrary.MergedTitle(
            title = Title("movie/438631", "Dune", year = "2021"),
            age = "12A",
            options = listOf(WatchOption("Netflix", "com.netflix.ninja", "GB", included = true)),
            locating = false,
        )
        val dune1984 = SharedProgram(
            packageName = "com.netflix.ninja",
            title = "Dune",
            link = "https://www.netflix.com/title/1984",
            year = "1984",
            isMovie = true,
        )
        val appNames = mapOf("com.netflix.ninja" to "Netflix")

        val merged = SharedCatalog.merge(listOf(dune1984), listOf(dune2021), appNames)
        assertEquals(2, merged.size)
        assertNull(merged[0].options.single().directLink)
        assertEquals("1984", merged[1].title.year)
        assertEquals("https://www.netflix.com/title/1984", merged[1].options.single().directLink)
    }

    @Test
    fun `preserves shared card identity and position in holdStill when matching TMDB result arrives`() {
        val appNames = mapOf("com.netflix.ninja" to "Netflix")
        val shared = listOf(
            SharedProgram("com.netflix.ninja", "Inception", link = "https://www.netflix.com/title/70131314", year = "2010", isMovie = true),
        )
        val initialShown = SharedCatalog.merge(shared, emptyList(), appNames)
        val initialId = initialShown.single().title.id

        val incomingTmdb = listOf(
            PersonalLibrary.MergedTitle(Title("movie/1", "Inception: Making Of", year = "2010"), null, emptyList(), false),
            PersonalLibrary.MergedTitle(
                Title("movie/27205", "Inception", year = "2010"),
                age = "12A",
                options = listOf(WatchOption("Netflix", "com.netflix.ninja", "GB", included = true)),
                locating = false,
            ),
        )
        val mergedAfterTmdb = SharedCatalog.merge(shared, incomingTmdb, appNames)
        val held = PersonalLibrary.holdStill(initialShown, mergedAfterTmdb, keepOrder = true)

        assertEquals(2, held.size)
        assertEquals(initialId, held[0].title.id)
        assertEquals("12A", held[0].age)
        assertEquals("https://www.netflix.com/title/70131314", held[0].options.single().directLink)
    }

    @Test
    fun `keeps same-name films with different release years separate in deduplicate and merge`() {
        val dune1984 = SharedProgram("com.netflix.ninja", "Dune", link = "https://www.netflix.com/title/1984", year = "1984", isMovie = true)
        val dune2021 = SharedProgram("com.netflix.ninja", "Dune", link = "https://www.netflix.com/title/2021", year = "2021", isMovie = true)

        val deduped = SharedCatalog.deduplicate(listOf(dune1984, dune2021))
        assertEquals(2, deduped.size)
        assertEquals("1984", deduped[0].year)
        assertEquals("2021", deduped[1].year)

        val merged = SharedCatalog.merge(deduped, emptyList(), mapOf("com.netflix.ninja" to "Netflix"))
        assertEquals(2, merged.size)
        assertEquals("shared/movie/com.netflix.ninja/dune/1984", merged[0].title.id)
        assertEquals("shared/movie/com.netflix.ninja/dune/2021", merged[1].title.id)
        assertEquals("https://www.netflix.com/title/1984", merged[0].options.single().directLink)
        assertEquals("https://www.netflix.com/title/2021", merged[1].options.single().directLink)
    }

    @Test
    fun `honors disabled known services while still including apps outside the known-service list`() {
        val shared = listOf(
            SharedProgram("com.netflix.ninja", "Stranger Things", link = "https://www.netflix.com/title/1", isMovie = false),
            SharedProgram("bbc.iplayer.android", "Blue Planet", link = "https://www.bbc.co.uk/iplayer/episode/1", isMovie = false),
            SharedProgram("org.example.localtv", "Local News", link = "localtv://news", isMovie = false),
        )
        val appNames = mapOf(
            "com.netflix.ninja" to "Netflix",
            "bbc.iplayer.android" to "BBC iPlayer",
            "org.example.localtv" to "Local TV",
        )
        // User turned off Netflix in Your services, kept BBC iPlayer enabled.
        val merged = SharedCatalog.merge(
            shared,
            emptyList(),
            appNames,
            allowedServicePackages = setOf("bbc.iplayer.android"),
        )
        assertEquals(listOf("Blue Planet", "Local News"), merged.map { it.title.name })
    }

    @Test
    fun `backfills year when enriching an undated title so subsequent conflicting years stay separate`() {
        val undated = SharedProgram("com.netflix.ninja", "Dune", link = "https://www.netflix.com/title/u", year = null, isMovie = true)
        val dune1984 = SharedProgram("bbc.iplayer.android", "Dune", link = "https://www.bbc.co.uk/iplayer/1984", year = "1984", isMovie = true)
        val dune2021 = SharedProgram("com.disney.disneyplus", "Dune", link = "https://www.disneyplus.com/2021", year = "2021", isMovie = true)
        val appNames = mapOf(
            "com.netflix.ninja" to "Netflix",
            "bbc.iplayer.android" to "BBC iPlayer",
            "com.disney.disneyplus" to "Disney+",
        )

        val merged = SharedCatalog.merge(listOf(undated, dune1984, dune2021), emptyList(), appNames)
        assertEquals(2, merged.size)
        assertEquals("1984", merged[0].title.year)
        assertEquals(listOf("com.netflix.ninja", "bbc.iplayer.android"), merged[0].options.map { it.packageName })
        assertEquals("2021", merged[1].title.year)
        assertEquals(listOf("com.disney.disneyplus"), merged[1].options.map { it.packageName })
    }

    @Test
    fun `marks paid or priced preview rows as not included`() {
        val paidByAvailability = SharedCatalog.read(
            PreviewRow("com.amazon.amazonvideo.livingroom", "Paid Film", browsable = 1L, null, null, "prime://1", availability = SharedCatalog.AVAILABILITY_PAID_CONTENT, type = SharedCatalog.TYPE_MOVIE),
        )!!
        val paidByPrice = SharedCatalog.read(
            PreviewRow("com.apple.atve.androidtv.appletv", "Priced Film", browsable = 1L, null, null, "apple://1", offerPrice = "$4.99", type = SharedCatalog.TYPE_MOVIE),
        )!!
        assertEquals(false, paidByAvailability.included)
        assertEquals(false, paidByPrice.included)

        val merged = SharedCatalog.merge(
            listOf(paidByAvailability, paidByPrice),
            emptyList(),
            mapOf(
                "com.amazon.amazonvideo.livingroom" to "Prime Video",
                "com.apple.atve.androidtv.appletv" to "Apple TV",
            ),
        )
        assertEquals(listOf(false, false), merged.map { it.options.single().included })
    }

    @Test
    fun `ranks an added included shared option ahead of an existing rental option`() {
        val tmdbRental = PersonalLibrary.MergedTitle(
            title = Title("movie/27205", "Inception", year = "2010"),
            age = "12A",
            options = listOf(WatchOption("Apple TV", "com.apple.atve.androidtv.appletv", "GB", included = false)),
            locating = false,
        )
        val sharedIncluded = SharedProgram(
            packageName = "bbc.iplayer.android",
            title = "Inception",
            link = "https://www.bbc.co.uk/iplayer/episode/1",
            year = "2010",
            included = true,
            isMovie = true,
        )
        val merged = SharedCatalog.merge(
            listOf(sharedIncluded),
            listOf(tmdbRental),
            mapOf(
                "com.apple.atve.androidtv.appletv" to "Apple TV",
                "bbc.iplayer.android" to "BBC iPlayer",
            ),
            currentCountry = "GB",
        )
        assertEquals(listOf("bbc.iplayer.android", "com.apple.atve.androidtv.appletv"), merged.single().options.map { it.packageName })
    }

    @Test
    fun `leaves region and profileId unspecified for apps with multiple Tellyport profiles`() {
        val shared = listOf(
            SharedProgram("com.netflix.ninja", "Stranger Things", link = "https://www.netflix.com/title/1", isMovie = false),
            SharedProgram("bbc.iplayer.android", "Blue Planet", link = "https://www.bbc.co.uk/iplayer/episode/1", isMovie = false),
        )
        val merged = SharedCatalog.merge(
            shared,
            emptyList(),
            mapOf("com.netflix.ninja" to "Netflix", "bbc.iplayer.android" to "BBC iPlayer"),
            appRegions = mapOf(
                "com.netflix.ninja" to listOf(AppRegion("US", "New York", "us-1"), AppRegion("GB", "London", "gb-1")),
                "bbc.iplayer.android" to listOf(AppRegion("GB", "London", "gb-1")),
            ),
        )
        val netflixOpt = merged[0].options.single()
        assertNull(netflixOpt.regionName)
        assertNull(netflixOpt.profileId)
        assertEquals("", netflixOpt.country)

        val iplayerOpt = merged[1].options.single()
        assertEquals("London", iplayerOpt.regionName)
        assertEquals("gb-1", iplayerOpt.profileId)
        assertEquals("GB", iplayerOpt.country)
    }

    @Test
    fun `reads trimmed preview rowName and keeps the first non-blank rowName when deduplicating`() {
        val first = SharedCatalog.read(
            PreviewRow(
                packageName = "bbc.iplayer.android",
                title = "Blue Planet",
                browsable = 1L,
                poster = null,
                thumbnail = null,
                link = "iplayer://bp",
                type = SharedCatalog.TYPE_TV_SERIES,
                rowName = "  Trending on iPlayer  ",
            ),
        )!!
        val second = SharedCatalog.read(
            PreviewRow(
                packageName = "bbc.iplayer.android",
                title = "Blue Planet",
                browsable = 1L,
                poster = null,
                thumbnail = null,
                link = "iplayer://bp-2",
                type = SharedCatalog.TYPE_TV_SERIES,
                rowName = "Box Sets",
            ),
        )!!
        assertEquals("Trending on iPlayer", first.rowName)
        val deduped = SharedCatalog.deduplicate(listOf(first.copy(rowName = null), second))
        assertEquals("Box Sets", deduped.single().rowName)
        val keepsFirst = SharedCatalog.deduplicate(listOf(first, second))
        assertEquals("Trending on iPlayer", keepsFirst.single().rowName)
    }

    @Test
    fun `keeps owned personal-library option ahead of a higher-ranked streaming preview row`() {
        val appNames = mapOf(
            "com.netflix.ninja" to "Netflix",
            MediaServerKind.JELLYFIN.packageName to "Jellyfin",
            "bbc.iplayer.android" to "BBC iPlayer",
        )
        val appOrder = listOf("com.netflix.ninja", "bbc.iplayer.android", MediaServerKind.JELLYFIN.packageName)
        val rank = { pkg: String -> appOrder.indexOf(pkg).let { if (it < 0) appOrder.size else it } }

        val owned = PersonalLibrary.merge(
            listOf(LibraryItem("jf-1", "Dune", "2021", MediaServerKind.JELLYFIN)),
            emptyList(),
            appNames,
        )
        val sharedNetflix = SharedProgram(
            packageName = "com.netflix.ninja",
            title = "Dune",
            link = "https://www.netflix.com/title/81199139",
            year = "2021",
            included = true,
            isMovie = true,
        )

        val mergedOwned = SharedCatalog.merge(
            listOf(sharedNetflix),
            owned,
            appNames,
            currentCountry = "GB",
            rank = rank,
        )
        assertEquals(
            listOf(MediaServerKind.JELLYFIN.packageName, "com.netflix.ninja"),
            mergedOwned.single().options.map { it.packageName },
        )
        assertEquals(listOf(true, false), mergedOwned.single().options.map { it.owned })

        // Non-owned options still sort by the user's app rank.
        val unowned = listOf(
            PersonalLibrary.MergedTitle(
                title = Title("movie/438631", "Dune", year = "2021"),
                age = "12A",
                options = listOf(WatchOption("BBC iPlayer", "bbc.iplayer.android", "GB", included = true)),
                locating = false,
            ),
        )
        val mergedUnowned = SharedCatalog.merge(
            listOf(sharedNetflix),
            unowned,
            appNames,
            currentCountry = "GB",
            rank = rank,
        )
        assertEquals(
            listOf("com.netflix.ninja", "bbc.iplayer.android"),
            mergedUnowned.single().options.map { it.packageName },
        )
    }

    @Test
    fun `reads AVAILABILITY_PURCHASED as owned and ranks purchased ahead of free and rent options in merge`() {
        val purchased = SharedCatalog.read(
            PreviewRow(
                packageName = "com.google.android.videos",
                title = "Dune",
                browsable = 1L,
                poster = null,
                thumbnail = "https://example.invalid/dune.jpg",
                link = "https://play.google.com/store/movies/details?id=dune",
                releaseDate = "2021-10-22",
                availability = SharedCatalog.AVAILABILITY_PURCHASED,
                offerPrice = "£13.99",
                type = SharedCatalog.TYPE_MOVIE,
            ),
        )!!
        assertEquals(true, purchased.owned)
        assertEquals(true, purchased.included)

        val paidDuplicate = purchased.copy(owned = false, included = false, link = null)
        val deduped = SharedCatalog.deduplicate(listOf(paidDuplicate, purchased))
        assertEquals(1, deduped.size)
        assertEquals(true, deduped.single().owned)
        assertEquals(true, deduped.single().included)

        // Google TV is registered in Services and matches TMDB's "Google Play Movies" provider name.
        assertEquals(
            listOf("googletv"),
            Services.forProvider("Google Play Movies", "GB").map { it.id },
        )

        // Existing TMDB result has Netflix (free/included) first and Google TV (rent/buy) second.
        // Merging the purchased PreviewPrograms row upgrades Google TV to owned and puts it first.
        val tmdbResult = listOf(
            PersonalLibrary.MergedTitle(
                title = Title("movie/438631", "Dune", year = "2021"),
                age = "12A",
                options = listOf(
                    WatchOption("Netflix", "com.netflix.ninja", "GB", included = true),
                    WatchOption("Google TV", "com.google.android.videos", "GB", included = false),
                ),
                locating = false,
            ),
        )
        val appNames = mapOf(
            "com.netflix.ninja" to "Netflix",
            "com.google.android.videos" to "Google TV",
        )
        val merged = SharedCatalog.merge(
            listOf(purchased),
            tmdbResult,
            appNames,
            currentCountry = "GB",
        )
        val options = merged.single().options
        assertEquals(listOf("com.google.android.videos", "com.netflix.ninja"), options.map { it.packageName })
        assertEquals(listOf(true, false), options.map { it.owned })
        assertEquals(listOf(true, true), options.map { it.included })
        assertEquals("https://play.google.com/store/movies/details?id=dune", options[0].directLink)
    }

    @Test
    fun `reads YouTube TYPE_CLIP rows for Videos while rejecting non-YouTube clips and excluding clips from search and catalog`() {
        val ytClip = SharedCatalog.read(
            PreviewRow(
                packageName = "com.google.android.youtube.tv",
                title = "How Rockets Work",
                browsable = 1L,
                poster = null,
                thumbnail = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
                link = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                type = SharedCatalog.TYPE_CLIP,
                rowName = "Recommended",
            ),
        )!!
        assertEquals(true, ytClip.isClip)
        assertEquals(false, ytClip.isMovie)

        // Non-YouTube TYPE_CLIP rows are still ignored.
        val otherClip = SharedCatalog.read(
            PreviewRow(
                packageName = "com.netflix.ninja",
                title = "Trailer Clip",
                browsable = 1L,
                poster = null,
                thumbnail = null,
                link = "netflix://trailer",
                type = SharedCatalog.TYPE_CLIP,
            ),
        )
        assertEquals(null, otherClip)

        // Duplicate YouTube clips with the same video ID collapse even if their titles differ.
        val dupClip = ytClip.copy(title = "How Rockets Work (HD)", art = null)
        val deduped = SharedCatalog.deduplicate(listOf(ytClip, dupClip))
        assertEquals(1, deduped.size)

        // Clips are excluded from film/show Search merge and ServiceCatalog browsing.
        val merged = SharedCatalog.merge(
            listOf(ytClip),
            emptyList(),
            mapOf("com.google.android.youtube.tv" to "YouTube"),
        )
        assertEquals(emptyList<PersonalLibrary.MergedTitle>(), merged)
        assertEquals(false, ServiceCatalog.canBrowse("com.google.android.youtube.kids", listOf(ytClip.copy(packageName = "com.google.android.youtube.kids"))))
        val sections = ServiceCatalog.build(
            packageName = "com.google.android.youtube.tv",
            serviceName = "YouTube",
            country = "GB",
            sharedPrograms = listOf(ytClip),
        )
        assertEquals(emptyList<CatalogEntry>(), sections.films)
        assertEquals(emptyList<CatalogEntry>(), sections.shows)
        assertEquals(emptyList<CatalogNamedRow>(), sections.namedRows)
    }

    @Test
    fun `allows TYPE_CLIP from standalone video apps and Curiosity Stream while keeping movie trailers out`() {
        val allowed = listOf(
            "tv.standard.nebula" to "Nebula",
            "com.curiosity.curiositystream.androidtv" to "Curiosity Stream",
            "com.curiosity.curiositystream" to "Curiosity Stream",
            "tv.twitch.android.app" to "Twitch",
            "com.fgl27.twitch" to "SmartTV Client for Twitch",
            "com.vimeo.android.videoapp" to "Vimeo",
            "com.tiktok.tv" to "TikTok TV",
            "com.dailymotion.dailymotion" to "Dailymotion",
            "com.ted.android.tv" to "TED TV",
            "com.liskovsoft.smarttubetv.beta" to "SmartTube",
        )
        for ((pkg, name) in allowed) {
            val clip = SharedCatalog.read(
                PreviewRow(
                    packageName = pkg,
                    title = "Sample Video on $name",
                    browsable = 1L,
                    poster = null,
                    thumbnail = "https://example.invalid/thumb.jpg",
                    link = "https://example.invalid/watch/123",
                    type = SharedCatalog.TYPE_CLIP,
                ),
            )
            assertEquals("expected $pkg TYPE_CLIP to be read", true, clip?.isClip)
            assertEquals(false, clip?.isMovie)
        }

        // Movie/TV streaming apps' TYPE_CLIP rows (trailers/promos) stay excluded.
        for (pkg in listOf("com.netflix.ninja", "com.amazon.amazonvideo.livingroom", "com.crunchyroll.crunchyroid")) {
            val trailer = SharedCatalog.read(
                PreviewRow(
                    packageName = pkg,
                    title = "Season 2 Trailer",
                    browsable = 1L,
                    poster = null,
                    thumbnail = null,
                    link = "https://example.invalid/trailer",
                    type = SharedCatalog.TYPE_CLIP,
                ),
            )
            assertEquals("expected $pkg TYPE_CLIP to be ignored", null, trailer)
        }

        // Non-YouTube clips route to Videos and classify as PickKind.VIDEO when saved to Watch later.
        val nebulaClip = SharedCatalog.read(
            PreviewRow(
                packageName = "tv.standard.nebula",
                title = "Jet Lag Finale",
                browsable = 1L,
                poster = null,
                thumbnail = "https://example.invalid/jetlag.jpg",
                link = "https://nebula.tv/videos/jetlag",
                type = SharedCatalog.TYPE_CLIP,
            ),
        )!!
        val recs = Recommendations.fromSharedPrograms(
            programs = listOf(nebulaClip),
            appNames = mapOf("tv.standard.nebula" to "Nebula"),
        )
        assertEquals(1, recs.size)
        assertEquals(true, Recommendations.isVideo(recs.single()))
        val saved = WatchLater.from(recs.single())
        assertEquals(PickKind.VIDEO, WatchLater.kind(saved, emptyMap()))

        // Distinct non-YouTube clips sharing a title stay separate when their playback links differ.
        val twitchA = SharedCatalog.read(
            PreviewRow(
                packageName = "tv.twitch.android.app",
                title = "Live Stream",
                browsable = 1L,
                poster = null,
                thumbnail = null,
                link = "twitch://stream/alice",
                type = SharedCatalog.TYPE_CLIP,
            ),
        )!!
        val twitchB = twitchA.copy(link = "twitch://stream/bob")
        val dedupedTwitch = SharedCatalog.deduplicate(listOf(twitchA, twitchB))
        assertEquals(2, dedupedTwitch.size)
        val twitchRecs = Recommendations.fromSharedPrograms(
            programs = dedupedTwitch,
            appNames = mapOf("tv.twitch.android.app" to "Twitch"),
        )
        val mergedTwitch = Recommendations.blendVideos(local = twitchRecs)
        assertEquals(2, mergedTwitch.size)
        assertEquals(2, mergedTwitch.map(WatchLater::key).toSet().size)
        val savedAlice = WatchLater.from(mergedTwitch[0]).copy(savedAt = 100L)
        val playedBob = WatchItem(
            title = "Live Stream",
            packageName = "tv.twitch.android.app",
            link = "twitch://stream/bob",
            at = 200L,
        )
        val playedAlice = playedBob.copy(link = "twitch://stream/alice")
        assertEquals(false, WatchLater.finishStarted(listOf(savedAlice), listOf(playedBob)).single().done)
        assertEquals(true, WatchLater.finishStarted(listOf(savedAlice), listOf(playedAlice)).single().done)
        val afterWatchingBob = Recommendations.blendVideos(local = twitchRecs, watching = listOf(playedBob))
        assertEquals(listOf("twitch://stream/alice"), afterWatchingBob.map { it.directLink })
        val ytUploadSameTitle = FollowedYouTubeUpdate(
            FollowedYouTubeChannel("UC0intLFzLaudFG-xAvUEO-A", "Creator"),
            YouTubeChannelVideo("ytLive00001", "Live Stream", 100L),
        )
        assertEquals(2, Recommendations.blendVideos(local = twitchRecs, uploads = listOf(ytUploadSameTitle)).size)

        // Curiosity Stream is recognized in Services for both TV and mobile packages and TMDB matching.
        assertEquals("curiositystream", Services.forPackage("com.curiosity.curiositystream.androidtv")?.id)
        assertEquals("curiositystream", Services.forPackage("com.curiosity.curiositystream")?.id)
        assertEquals(listOf("curiositystream"), Services.forProvider("Curiosity Stream", "US").map { it.id })
    }

    @Test
    fun `detects Shorts on PreviewPrograms clips, caps clip recommendations to 1 per channel when over 5, and routes Shorts to their own row`() {
        val shortByUrl = SharedCatalog.read(
            PreviewRow(
                packageName = "com.google.android.youtube.tv",
                title = "Vertical Clip",
                browsable = 1L,
                poster = null,
                thumbnail = null,
                link = "https://www.youtube.com/shorts/dQw4w9WgXcQ?feature=share",
                type = SharedCatalog.TYPE_CLIP,
                author = "Creator A",
            ),
        )!!
        val shortByDuration = SharedCatalog.read(
            PreviewRow(
                packageName = "tv.standard.nebula",
                title = "Quick Explainer",
                browsable = 1L,
                poster = null,
                thumbnail = null,
                link = "https://nebula.tv/videos/quick",
                type = SharedCatalog.TYPE_CLIP,
                durationMillis = 120_000L,
                author = "Creator B",
            ),
        )!!
        val shortByAspect = SharedCatalog.read(
            PreviewRow(
                packageName = "com.vimeo.android.videoapp",
                title = "Portrait Reel",
                browsable = 1L,
                poster = null,
                thumbnail = null,
                link = "https://vimeo.com/12345",
                type = SharedCatalog.TYPE_CLIP,
                posterAspectRatio = SharedCatalog.ASPECT_RATIO_2_3,
                durationMillis = 300_000L,
            ),
        )!!
        val shortByApp = SharedCatalog.read(
            PreviewRow(
                packageName = "com.tiktok.tv",
                title = "Dance Clip",
                browsable = 1L,
                poster = null,
                thumbnail = null,
                link = "tiktok://video/1",
                type = SharedCatalog.TYPE_CLIP,
            ),
        )!!
        val fullVideo = SharedCatalog.read(
            PreviewRow(
                packageName = "tv.standard.nebula",
                title = "Full Documentary",
                browsable = 1L,
                poster = null,
                thumbnail = null,
                link = "https://nebula.tv/videos/full",
                type = SharedCatalog.TYPE_CLIP,
                durationMillis = 1_800_000L,
                posterAspectRatio = 0L,
                author = "Creator B",
            ),
        )!!
        val moviePoster = SharedCatalog.read(
            PreviewRow(
                packageName = "com.netflix.ninja",
                title = "Feature Film",
                browsable = 1L,
                poster = null,
                thumbnail = null,
                link = "netflix://movie/1",
                type = SharedCatalog.TYPE_MOVIE,
                posterAspectRatio = SharedCatalog.ASPECT_RATIO_MOVIE_POSTER,
                durationMillis = 90_000L,
            ),
        )!!

        assertEquals(true, shortByUrl.isShort)
        assertEquals(true, shortByDuration.isShort)
        assertEquals(true, shortByAspect.isShort)
        assertEquals(true, shortByApp.isShort)
        assertEquals(false, fullVideo.isShort)
        assertEquals(false, moviePoster.isShort)

        val appNames = mapOf(
            "com.google.android.youtube.tv" to "YouTube",
            "tv.standard.nebula" to "Nebula",
            "com.vimeo.android.videoapp" to "Vimeo",
            "com.tiktok.tv" to "TikTok",
        )
        val recs = Recommendations.fromSharedPrograms(
            programs = listOf(shortByUrl, shortByDuration, fullVideo),
            appNames = appNames,
        )
        // With showShorts = true (default), Shorts stay in Videos; with false, they are excluded.
        val withShorts = Recommendations.blendVideos(local = recs)
        assertEquals(
            setOf("Vertical Clip", "Quick Explainer", "Full Documentary"),
            withShorts.map { it.title }.toSet(),
        )
        val withoutShorts = Recommendations.blendVideos(local = recs, includeShorts = false)
        assertEquals(listOf("Full Documentary"), withoutShorts.map { it.title })

        val videoRows = UpNext.rows(recommendations = withShorts)
        assertEquals(
            setOf("Vertical Clip", "Quick Explainer", "Full Documentary"),
            videoRows[HomeSection.VIDEOS]!!.filterIsInstance<UpNext.Recommendation>().map { it.title.title }.toSet(),
        )

        // When more than 5 clip recommendations exist, cap to 1 per channel/author.
        val manyClips = (1..6).flatMap { ch ->
            listOf(
                SharedProgram(
                    packageName = "tv.standard.nebula",
                    title = "Channel $ch Video 1",
                    link = "https://nebula.tv/v/$ch/1",
                    isMovie = false,
                    isClip = true,
                    author = "Creator $ch",
                ),
                SharedProgram(
                    packageName = "tv.standard.nebula",
                    title = "Channel $ch Video 2",
                    link = "https://nebula.tv/v/$ch/2",
                    isMovie = false,
                    isClip = true,
                    author = "Creator $ch",
                ),
            )
        }
        val manyRecs = Recommendations.fromSharedPrograms(
            programs = manyClips,
            appNames = mapOf("tv.standard.nebula" to "Nebula"),
        )
        val blendedMany = Recommendations.blendVideos(local = manyRecs, maxLocalPerApp = 20)
        assertEquals(6, blendedMany.size)
        assertEquals(6, blendedMany.map { it.author }.toSet().size)

        // Diversification runs before maxLocalPerApp so 10 clips from one creator don't crowd out 5 other creators.
        val skewedClips = (1..10).map { i ->
            SharedProgram(
                packageName = "tv.standard.nebula",
                title = "Creator A Video $i",
                link = "https://nebula.tv/a/$i",
                isMovie = false,
                isClip = true,
                author = "Creator A",
            )
        } + (1..5).map { ch ->
            SharedProgram(
                packageName = "tv.standard.nebula",
                title = "Other Creator $ch Video",
                link = "https://nebula.tv/other/$ch",
                isMovie = false,
                isClip = true,
                author = "Other $ch",
            )
        }
        val skewedRecs = Recommendations.fromSharedPrograms(
            programs = skewedClips,
            appNames = mapOf("tv.standard.nebula" to "Nebula"),
        )
        val blendedSkewed = Recommendations.blendVideos(local = skewedRecs, maxLocalPerApp = 10)
        assertEquals(6, blendedSkewed.size)
        assertEquals(6, blendedSkewed.map { it.author }.toSet().size)
    }
}
