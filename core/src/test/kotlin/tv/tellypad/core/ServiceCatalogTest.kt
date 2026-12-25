package tv.tellypad.core

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceCatalogTest {

    @Test
    fun `parses TMDB watch providers and matches services including NOW, HBO Max, Paramount+, Peacock, fuboTV and YouTube TV`() {
        val json = """
            {
              "results": [
                {"provider_id": 591, "provider_name": "Now TV"},
                {"provider_id": 39, "provider_name": "Now TV Cinema"},
                {"provider_id": 1899, "provider_name": "Max"},
                {"provider_id": 384, "provider_name": "HBO Max"},
                {"provider_id": 531, "provider_name": "Paramount Plus"},
                {"provider_id": 386, "provider_name": "Peacock"},
                {"provider_id": 257, "provider_name": "fuboTV"},
                {"provider_id": 2528, "provider_name": "YouTube TV"},
                {"provider_id": 999, "provider_name": "   "},
                {"provider_name": "Missing ID"}
              ]
            }
        """.trimIndent()

        val providers = ServiceCatalog.parseProviders(json)
        assertEquals(8, providers.size)
        assertEquals(listOf(39, 591), ServiceCatalog.providerIdsForService("now", "GB", providers))
        assertEquals(listOf(384, 1899), ServiceCatalog.providerIdsForService("hbomax", "US", providers))
        assertEquals(listOf(531), ServiceCatalog.providerIdsForService("paramount-us", "US", providers))
        assertEquals(listOf(531), ServiceCatalog.providerIdsForService("paramount-intl", "GB", providers))
        assertEquals(listOf(386), ServiceCatalog.providerIdsForService("peacock", "US", providers))
        assertEquals(listOf(257), ServiceCatalog.providerIdsForService("fubo", "US", providers))
        assertEquals(listOf(2528), ServiceCatalog.providerIdsForService("youtubetv", "US", providers))
    }

    @Test(expected = SerializationException::class)
    fun `rejects non-object provider payloads`() {
        ServiceCatalog.parseProviders("[]")
    }

    @Test
    fun `builds discover query params for Popular and New sorts`() {
        val popular = ServiceCatalog.discoverParams(listOf(39, 591), "GB", isMovie = true, sort = CatalogSort.POPULAR)
        assertEquals("GB", popular["watch_region"])
        assertEquals("39|591", popular["with_watch_providers"])
        assertEquals("flatrate|free|ads", popular["with_watch_monetization_types"])
        assertEquals("popularity.desc", popular["sort_by"])
        assertFalse("vote_count.gte" in popular)

        val newShows = ServiceCatalog.discoverParams(listOf(1899), "US", isMovie = false, sort = CatalogSort.NEW)
        assertEquals("first_air_date.desc", newShows["sort_by"])
        assertEquals("10", newShows["vote_count.gte"])

        val newMovies = ServiceCatalog.discoverParams(listOf(1899), "US", isMovie = true, sort = CatalogSort.NEW, includeRentBuy = true)
        assertEquals("primary_release_date.desc", newMovies["sort_by"])
        assertFalse("with_watch_monetization_types" in newMovies)

        val topRatedSciFiMovie = ServiceCatalog.discoverParams(
            listOf(8),
            "US",
            isMovie = true,
            sort = CatalogSort.TOP_RATED,
            genre = CatalogGenre.SCI_FI_FANTASY,
        )
        assertEquals("vote_average.desc", topRatedSciFiMovie["sort_by"])
        assertEquals("200", topRatedSciFiMovie["vote_count.gte"])
        assertEquals("878|14", topRatedSciFiMovie["with_genres"])

        val topRatedSciFiTv = ServiceCatalog.discoverParams(
            listOf(8),
            "US",
            isMovie = false,
            sort = CatalogSort.TOP_RATED,
            genre = CatalogGenre.SCI_FI_FANTASY,
        )
        assertEquals("10765", topRatedSciFiTv["with_genres"])
        assertEquals(null, CatalogGenre.HORROR.genreIds(isMovie = false))
        assertEquals("27", CatalogGenre.HORROR.genreIds(isMovie = true))
    }

    @Test
    fun `genre-filtered build keeps direct links on matched TMDB titles without appending unmatched shared rows`() {
        val tmdbFilms = listOf(Title("movie/1", "Dune", year = "2021", score = 8.0))
        val shared = listOf(
            SharedProgram("com.wbd.stream", "Dune", link = "max://dune", year = "2021", isMovie = true),
            SharedProgram("com.wbd.stream", "Unrelated Comedy", link = "max://comedy", year = "2024", isMovie = true),
        )
        val sections = ServiceCatalog.build(
            packageName = "com.wbd.stream",
            serviceName = "HBO Max",
            country = "US",
            tmdbFilms = tmdbFilms,
            sharedPrograms = shared,
            genre = CatalogGenre.SCI_FI_FANTASY,
        )
        assertEquals(listOf("Dune"), sections.films.map { it.title.name })
        assertEquals("max://dune", sections.films.single().option.directLink)
    }

    @Test
    fun `merges TMDB titles with on-TV shared programs for the same app and attaches direct links`() {
        val tmdbFilms = listOf(
            Title("movie/1", "Dune", year = "2021", art = "https://img/dune.jpg", score = 8.0),
            Title("movie/2", "Inception", year = "2010", art = null, score = 8.4),
        )
        val tmdbShows = listOf(
            Title("tv/10", "The Last of Us", year = "2023", art = "https://img/tlou.jpg", score = 8.6),
        )
        val shared = listOf(
            SharedProgram("com.wbd.stream", "Dune", art = "https://local/dune.jpg", link = "max://movie/dune", year = "2021", isMovie = true),
            SharedProgram("com.wbd.stream", "Inception", art = "https://local/inc.jpg", link = "max://movie/inc", year = "2010", isMovie = true),
            SharedProgram("com.wbd.stream", "Local Exclusive", art = "https://local/ex.jpg", link = "max://show/ex", year = "2025", isMovie = false),
            SharedProgram("com.netflix.ninja", "Other App Show", art = null, link = "nflx://other", year = "2024", isMovie = false),
        )

        val sections = ServiceCatalog.build(
            packageName = "com.wbd.stream",
            serviceName = "HBO Max",
            country = "US",
            regionName = "New York",
            profileId = "ny",
            tmdbFilms = tmdbFilms,
            tmdbShows = tmdbShows,
            sharedPrograms = shared,
        )

        assertEquals(2, sections.films.size)
        assertEquals("max://movie/dune", sections.films[0].option.directLink)
        assertEquals("https://img/dune.jpg", sections.films[0].title.art)
        assertEquals("New York", sections.films[0].option.regionName)
        assertEquals("ny", sections.films[0].option.profileId)
        assertEquals("https://local/inc.jpg", sections.films[1].title.art)
        assertEquals("max://movie/inc", sections.films[1].option.directLink)

        assertEquals(2, sections.shows.size)
        assertEquals("The Last of Us", sections.shows[0].title.name)
        assertEquals("Local Exclusive", sections.shows[1].title.name)
        assertEquals("max://show/ex", sections.shows[1].option.directLink)
    }

    @Test
    fun `canBrowse is true for TMDB services and apps with shared rows, false for unmapped apps without shared rows`() {
        assertTrue(ServiceCatalog.canBrowse("com.bskyb.nowtv.beta"))
        assertTrue(ServiceCatalog.canBrowse("com.wbd.stream"))
        assertTrue(ServiceCatalog.canBrowse("com.google.android.youtube.tvunplugged"))
        assertFalse(ServiceCatalog.canBrowse("com.plexapp.android"))
        assertTrue(
            ServiceCatalog.canBrowse(
                "com.plexapp.android",
                listOf(SharedProgram("com.plexapp.android", "Home Movie", isMovie = true)),
            ),
        )
        assertFalse(ServiceCatalog.canBrowse("com.example.calculator"))
    }

    @Test
    fun `holdStill keeps already-shown entries in place with stable keys and appends new TMDB titles`() {
        val local = ServiceCatalog.build(
            packageName = "com.wbd.stream",
            serviceName = "HBO Max",
            country = "US",
            sharedPrograms = listOf(
                SharedProgram("com.wbd.stream", "Local Exclusive", link = "max://local", year = "2025", isMovie = true),
                SharedProgram("com.wbd.stream", "Dune", link = "max://dune", year = "2021", isMovie = true),
            ),
        )
        val merged = ServiceCatalog.build(
            packageName = "com.wbd.stream",
            serviceName = "HBO Max",
            country = "US",
            tmdbFilms = listOf(
                Title("movie/99", "The Batman", year = "2022", score = 7.7),
                Title("movie/1", "Dune", year = "2021", art = "https://img/dune.jpg", score = 8.0),
            ),
            sharedPrograms = listOf(
                SharedProgram("com.wbd.stream", "Local Exclusive", link = "max://local", year = "2025", isMovie = true),
                SharedProgram("com.wbd.stream", "Dune", link = "max://dune", year = "2021", isMovie = true),
            ),
        )
        val held = ServiceCatalog.holdStill(local, merged)
        assertEquals(listOf("Local Exclusive", "Dune", "The Batman"), held.films.map { it.title.name })
        // Stable keys stay unchanged for the two already-shown entries while Dune is enriched with TMDB data.
        assertEquals(local.films[0].stableKey, held.films[0].stableKey)
        assertEquals(local.films[1].stableKey, held.films[1].stableKey)
        assertEquals("movie/1", held.films[1].title.id)
        assertEquals(8.0, held.films[1].title.score)
        assertEquals("max://dune", held.films[1].option.directLink)
    }

    @Test
    fun `holdStill does not match an undated shared title to an arbitrary remake or duplicate its key`() {
        val local = ServiceCatalog.build(
            packageName = "com.wbd.stream",
            serviceName = "HBO Max",
            country = "US",
            sharedPrograms = listOf(
                SharedProgram("com.wbd.stream", "Dune", link = "max://dune-undated", year = null, isMovie = true),
            ),
        )
        val merged = ServiceCatalog.build(
            packageName = "com.wbd.stream",
            serviceName = "HBO Max",
            country = "US",
            tmdbFilms = listOf(
                Title("movie/841", "Dune", year = "1984", score = 6.2),
                Title("movie/438631", "Dune", year = "2021", score = 7.8),
            ),
            sharedPrograms = listOf(
                SharedProgram("com.wbd.stream", "Dune", link = "max://dune-undated", year = null, isMovie = true),
            ),
        )
        val held = ServiceCatalog.holdStill(local, merged)
        assertEquals(3, held.films.size)
        assertEquals(local.films[0].stableKey, held.films[0].stableKey)
        assertEquals("shared/movie/com.wbd.stream/dune", held.films[0].title.id)
        assertEquals("max://dune-undated", held.films[0].option.directLink)
        assertEquals(listOf("movie/841", "movie/438631"), held.films.drop(1).map { it.title.id })
        assertEquals(held.films.map { it.stableKey }.distinct(), held.films.map { it.stableKey })
    }

    @Test
    fun `holdStill appends discovery titles even when the initial shared row is full`() {
        val twentyShared = (1..ServiceCatalog.MAX_PER_ROW).map { i ->
            SharedProgram("com.wbd.stream", "Shared Film $i", year = "2020", isMovie = true)
        }
        val local = ServiceCatalog.build("com.wbd.stream", "HBO Max", "US", sharedPrograms = twentyShared)
        val merged = ServiceCatalog.build(
            "com.wbd.stream",
            "HBO Max",
            "US",
            tmdbFilms = listOf(Title("movie/999", "Discovered Hit", year = "2025")),
            sharedPrograms = twentyShared,
        )
        val held = ServiceCatalog.holdStill(local, merged)
        assertEquals(ServiceCatalog.MAX_PER_ROW + 1, held.films.size)
        assertEquals("Shared Film 1", held.films.first().title.name)
        assertEquals("Discovered Hit", held.films.last().title.name)
    }

    @Test
    fun `build sorts shared-only catalogs newest first by releaseDate with year fallback when CatalogSort NEW is selected`() {
        val shared = listOf(
            SharedProgram("com.plexapp.android", "Older Film", year = "2018", isMovie = true),
            SharedProgram("com.plexapp.android", "Jan Release", year = "2025", releaseDate = "2025-01-10", isMovie = true),
            SharedProgram("com.plexapp.android", "Undated Film", year = null, isMovie = true),
            SharedProgram("com.plexapp.android", "Dec Release", year = "2025", releaseDate = "2025-12-20", isMovie = true),
        )
        val popular = ServiceCatalog.build("com.plexapp.android", "Plex", "US", sharedPrograms = shared, sort = CatalogSort.POPULAR)
        assertEquals(listOf("Older Film", "Jan Release", "Undated Film", "Dec Release"), popular.films.map { it.title.name })

        val newest = ServiceCatalog.build("com.plexapp.android", "Plex", "US", sharedPrograms = shared, sort = CatalogSort.NEW)
        assertEquals(listOf("Dec Release", "Jan Release", "Older Film", "Undated Film"), newest.films.map { it.title.name })
    }

    @Test
    fun `availableRegions lists mapped regions first, appends other Tellyport profiles without duplicates, and includes home when unmapped`() {
        val uk = AppRegion("GB", "London", "ldn")
        val us = AppRegion("US", "New York", "ny")
        val jp = AppRegion("JP", "Tokyo", "jp")

        // App mapped to UK; Tellyport also has US and JP -> UK first, then US, JP.
        assertEquals(
            listOf(uk, us, jp),
            ServiceCatalog.availableRegions(mapped = listOf(uk), allProfiles = listOf(us, uk, jp), homeCountry = "GB"),
        )

        // Unmapped app in GB when Tellyport has US and JP -> home GB first, then US, JP.
        assertEquals(
            listOf(AppRegion("GB", "GB", null), us, jp),
            ServiceCatalog.availableRegions(mapped = emptyList(), allProfiles = listOf(us, jp), homeCountry = "GB"),
        )

        // No Tellyport profiles at all -> empty list.
        assertEquals(emptyList<AppRegion>(), ServiceCatalog.availableRegions(emptyList(), emptyList(), "GB"))
    }

    @Test
    fun `groups shared programs with rowName into namedRows, keeps directLink enrichment on TMDB rows, and omits namedRows when genre-filtered`() {
        val shared = listOf(
            SharedProgram("bbc.iplayer.android", "Slow Horses", link = "iplayer://sh", year = "2022", isMovie = false, rowName = "Trending on iPlayer"),
            SharedProgram("bbc.iplayer.android", "Doctor Who", link = "iplayer://dw", year = "2024", releaseDate = "2024-05-11", isMovie = false, rowName = "Trending on iPlayer"),
            SharedProgram("bbc.iplayer.android", "Happy Valley", link = "iplayer://hv", year = "2014", isMovie = false, rowName = "Drama"),
            SharedProgram("bbc.iplayer.android", "Unnamed Film", link = "iplayer://uf", year = "2023", isMovie = true, rowName = null),
        )
        val tmdbShows = listOf(Title("tv/10", "Slow Horses", year = "2022", score = 8.4))
        val sections = ServiceCatalog.build(
            packageName = "bbc.iplayer.android",
            serviceName = "BBC iPlayer",
            country = "GB",
            regionName = "London",
            profileId = "ldn",
            tmdbShows = tmdbShows,
            sharedPrograms = shared,
        )

        assertEquals(listOf("Trending on iPlayer", "Drama"), sections.namedRows.map { it.name })
        assertEquals(listOf("Slow Horses", "Doctor Who"), sections.namedRows[0].entries.map { it.title.name })
        assertEquals("iplayer://sh", sections.namedRows[0].entries[0].option.directLink)
        assertEquals(listOf("Happy Valley"), sections.namedRows[1].entries.map { it.title.name })
        // Named-row items enrich matching TMDB shows with directLink, while only unnamed items append to Films/Shows.
        assertEquals(listOf("Slow Horses"), sections.shows.map { it.title.name })
        assertEquals("iplayer://sh", sections.shows.single().option.directLink)
        assertEquals(listOf("Unnamed Film"), sections.films.map { it.title.name })
        // Named-row stableKeys stay distinct from TMDB/generic row keys.
        assertFalse(sections.namedRows[0].entries[0].stableKey == sections.shows.single().stableKey)

        // CatalogSort.NEW sorts entries within each named row newest-first.
        val newest = ServiceCatalog.build(
            packageName = "bbc.iplayer.android",
            serviceName = "BBC iPlayer",
            country = "GB",
            sharedPrograms = shared,
            sort = CatalogSort.NEW,
        )
        assertEquals(listOf("Doctor Who", "Slow Horses"), newest.namedRows[0].entries.map { it.title.name })

        // Genre filter hides unfiltered namedRows while still enriching matching TMDB titles.
        val filtered = ServiceCatalog.build(
            packageName = "bbc.iplayer.android",
            serviceName = "BBC iPlayer",
            country = "GB",
            tmdbShows = tmdbShows,
            sharedPrograms = shared,
            genre = CatalogGenre.DRAMA,
        )
        assertTrue(filtered.namedRows.isEmpty())
        assertEquals("iplayer://sh", filtered.shows.single().option.directLink)

        // holdStill preserves namedRows order and keys when TMDB rows arrive later.
        val localOnly = ServiceCatalog.build("bbc.iplayer.android", "BBC iPlayer", "GB", sharedPrograms = shared)
        val held = ServiceCatalog.holdStill(localOnly, sections)
        assertEquals(localOnly.namedRows.map { it.name }, held.namedRows.map { it.name })
        assertEquals(localOnly.namedRows[0].entries.map { it.stableKey }, held.namedRows[0].entries.map { it.stableKey })
        assertEquals(listOf("Slow Horses"), held.shows.map { it.title.name })
    }
}
