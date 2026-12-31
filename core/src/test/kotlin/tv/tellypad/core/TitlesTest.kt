package tv.tellypad.core

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TitlesTest {
    private val details = """{
        "id": 1,
        "watch/providers": {"results": {
            "GB": {"link": "x", "flatrate": [{"provider_name": "Disney Plus"}], "buy": [{"provider_name": "Apple TV Store"}, {"provider_name": "Amazon Video"}]},
            "US": {"flatrate": [{"provider_name": "Hulu"}, {"provider_name": "Paramount Plus Essential"}], "ads": [{"provider_name": "Netflix Standard with Ads"}]}
        }},
        "content_ratings": {"results": [{"iso_3166_1": "GB", "rating": "15"}, {"iso_3166_1": "US", "rating": ""}]}
    }"""

    @Test
    fun `reads films and shows, leaving out people and what isn't known`() {
        val found = Tmdb.search(
            """{"results": [
                {"id": 1, "media_type": "tv", "name": "The Kitchen", "first_air_date": "2022-06-23", "vote_average": 8.2, "vote_count": 900, "backdrop_path": "/b.jpg", "poster_path": "/p.jpg"},
                {"id": 2, "media_type": "person", "name": "A Cook"},
                {"id": 3, "media_type": "movie", "title": "Bears", "release_date": "", "vote_average": 10.0, "vote_count": 1, "backdrop_path": null},
                {"id": "no", "media_type": "movie", "title": "Odd"},
                {"id": 4, "media_type": "movie"}
            ]}""",
        )
        assertEquals(
            listOf(
                Title("tv/1", "The Kitchen", "2022", "https://image.tmdb.org/t/p/w300/b.jpg", 8.2, votes = 900, releaseDate = "2022-06-23"),
                Title("movie/3", "Bears", votes = 1),
            ),
            found,
        )
    }

    @Test
    fun `an unexpected answer is empty, and one that isn't TMDB's is an error`() {
        assertEquals(emptyList<Title>(), Tmdb.search("""{"results": {"a": 1}}"""))
        assertEquals(TitleDetails(), Tmdb.details("""{"watch/providers": [], "release_dates": 4}"""))
        assertThrows(SerializationException::class.java) { Tmdb.search("<html>") }
    }

    @Test
    fun `reads age ratings of shows and films`() {
        assertEquals(mapOf("GB" to "15"), Tmdb.details(details).ages)
        val film = """{"release_dates": {"results": [{"iso_3166_1": "GB", "release_dates": [{"certification": ""}, {"certification": "PG"}]}]}}"""
        assertEquals(mapOf("GB" to "PG"), Tmdb.details(film).ages)
    }

    @Test
    fun `reads what a title is about and how long it is`() {
        val found = Tmdb.searchMovies("""{"results": [{"id": 1, "title": "Heat", "overview": " A thief plans one last job. "}, {"id": 2, "title": "Odd", "overview": ""}]}""")
        assertEquals(listOf("A thief plans one last job.", null), found.map { it.overview })
        assertEquals(170, Tmdb.details("""{"runtime": 170}""").runtimeMinutes)
        assertEquals(50, Tmdb.details("""{"episode_run_time": [50]}""").runtimeMinutes)
        listOf("""{"runtime": 0}""", """{"runtime": null}""", """{"episode_run_time": []}""", """{"episode_run_time": [25, 50]}""").forEach {
            assertEquals(it, null, Tmdb.details(it).runtimeMinutes)
        }
    }

    private fun options(home: String, vararg packages: Pair<String, String>) =
        Titles.options(Title("tv/1", "x", details = Tmdb.details(details)), Watchable(home, mapOf(*packages), mapOf("apple" to "TV by Apple")))

    @Test
    fun `offers only services that are here, included ones first`() {
        assertEquals(
            listOf(WatchOption("Disney+", "disney", "GB", true), WatchOption("TV by Apple", "apple", "GB", false)),
            options("GB", "appletv" to "apple", "disney" to "disney", "hulu" to "hulu"),
        )
        assertEquals(emptyList<WatchOption>(), options("FR", "disney" to "disney"))
        assertEquals(emptyList<WatchOption>(), Titles.options(Title("tv/1", "Not looked up yet"), Watchable("GB")))
    }

    @Test
    fun `Paramount+ is a different app in the US`() {
        val both = arrayOf("paramount-us" to "us", "paramount-intl" to "intl")
        assertEquals(listOf("us"), options("US", *both).map { it.packageName })
        assertEquals(listOf("paramount-intl"), Services.forProvider("Paramount Plus", "GB").map { it.id })
    }

    @Test
    fun `renting on Prime Video is Prime Video too`() {
        assertEquals(listOf(WatchOption("Prime Video", "prime", "GB", false)), options("GB", "prime" to "prime"))
    }

    @Test
    fun `names match without capitals or punctuation`() {
        assertTrue(Titles.sameName("Paris, Texas", "paris texas"))
        assertFalse(Titles.sameName("Paris", "Paris, Texas"))
    }

    @Test
    fun `finds offers in an app's Tellyport region, preferring no region switch`() {
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("disney" to "disney", "hulu" to "hulu", "paramount-us" to "p-us"),
            names = mapOf("hulu" to "Hulu"),
            appRegions = mapOf(
                "hulu" to listOf(AppRegion("US", "New York", "ny")),
                "p-us" to listOf(AppRegion("US", "New York", "ny")),
            ),
        )
        assertEquals(
            listOf(
                WatchOption("Disney+", "disney", "GB", true),
                WatchOption("Hulu", "hulu", "US", true, regionName = "New York", profileId = "ny"),
                WatchOption("Paramount+ (US)", "p-us", "US", true, regionName = "New York", profileId = "ny"),
            ),
            Titles.options(Title("tv/1", "x", details = Tmdb.details(details)), watchable),
        )
    }

    @Test
    fun `offers one app in each of its mapped regions, preferring the active region`() {
        val title = Title(
            "movie/7",
            "Global Film",
            details = TitleDetails(
                listOf(
                    Offer("Netflix", "GB", included = true),
                    Offer("Netflix", "US", included = true),
                ),
            ),
        )
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("netflix" to "com.netflix.ninja"),
            names = mapOf("com.netflix.ninja" to "Netflix"),
            appRegions = mapOf(
                "com.netflix.ninja" to listOf(
                    AppRegion("GB", "London", "ldn"),
                    AppRegion("US", "New York", "ny"),
                ),
            ),
            activeCountry = "US",
        )
        assertEquals(
            listOf(
                WatchOption("Netflix", "com.netflix.ninja", "US", true, regionName = "New York", profileId = "ny"),
                WatchOption("Netflix", "com.netflix.ninja", "GB", true, regionName = "London", profileId = "ldn"),
            ),
            Titles.options(title, watchable),
        )

        // When two profiles share a country (London and Manchester), prefer the active profile ID.
        val sameCountry = Watchable(
            home = "GB",
            packages = mapOf("netflix" to "com.netflix.ninja"),
            names = mapOf("com.netflix.ninja" to "Netflix"),
            appRegions = mapOf(
                "com.netflix.ninja" to listOf(
                    AppRegion("GB", "London", "ldn"),
                    AppRegion("GB", "Manchester", "man"),
                ),
            ),
            activeCountry = "GB",
            activeProfileId = "man",
        )
        assertEquals(
            listOf("man", "ldn"),
            Titles.options(title, sameCountry).map { it.profileId },
        )
    }

    @Test
    fun `knows UK, AU and US services without duplicate packages`() {
        val allPackages = Services.all.flatMap { it.packages }
        assertEquals(allPackages.distinct(), allPackages)
        assertEquals(listOf("channel5"), Services.forProvider("My5", "GB").map { it.id })
        assertEquals(listOf("u"), Services.forProvider("UKTV Play", "GB").map { it.id })
        assertEquals(listOf("7plus"), Services.forProvider("7plus", "AU").map { it.id })
        assertEquals(listOf("9now"), Services.forProvider("9Now", "AU").map { it.id })
        assertEquals(listOf("tenplay"), Services.forProvider("10 Play", "AU").map { it.id })
        assertEquals(listOf("fandango"), Services.forProvider("Fandango at Home", "US").map { it.id })
        assertEquals(listOf("amcplus"), Services.forProvider("AMC+", "US").map { it.id })
        assertEquals(listOf("youtubetv"), Services.forProvider("YouTube TV", "US").map { it.id })
        assertEquals("YouTube TV", Services.forPackage("com.google.android.youtube.tvunplugged")?.name)
        assertEquals("YouTube TV", Services.forPackage("com.google.android.apps.youtube.unplugged")?.name)
    }

    @Test
    fun `home sections can be reordered and hidden, except Apps`() {
        val defaultLayout = HomeLayout()
        assertEquals(
            listOf(
                HomeSection.CONTINUE_WATCHING,
                HomeSection.FOLLOWING,
                HomeSection.WATCH_LATER,
                HomeSection.DOCK,
                HomeSection.APPS,
            ),
            defaultLayout.visible,
        )

        val dockUp = defaultLayout.move(HomeSection.DOCK, -1)
        assertEquals(
            listOf(
                HomeSection.CONTINUE_WATCHING,
                HomeSection.FOLLOWING,
                HomeSection.DOCK,
                HomeSection.WATCH_LATER,
                HomeSection.APPS,
            ),
            dockUp.visible,
        )

        val hidden = dockUp.setVisible(HomeSection.CONTINUE_WATCHING, false).setVisible(HomeSection.APPS, false)
        assertEquals(
            listOf(HomeSection.FOLLOWING, HomeSection.DOCK, HomeSection.WATCH_LATER, HomeSection.APPS),
            hidden.visible,
        )
        assertTrue(hidden.isVisible(HomeSection.APPS))
        assertFalse(hidden.isVisible(HomeSection.CONTINUE_WATCHING))

        // Legacy saved layouts containing RECOMMENDATIONS normalize cleanly without duplicating or crashing.
        val legacy = HomeLayout(
            order = listOf(HomeSection.CONTINUE_WATCHING, HomeSection.DOCK, HomeSection.FOLLOWING, HomeSection.RECOMMENDATIONS, HomeSection.APPS),
            hidden = setOf(HomeSection.RECOMMENDATIONS),
        )
        assertEquals(
            listOf(HomeSection.CONTINUE_WATCHING, HomeSection.WATCH_LATER, HomeSection.DOCK, HomeSection.FOLLOWING, HomeSection.APPS),
            legacy.visible,
        )
    }

    @Test
    fun `prefers the currently active Tellyport region over the TV's home country`() {
        val title = Title(
            "tv/42",
            "The Show",
            details = TitleDetails(
                listOf(
                    Offer("BBC iPlayer", "GB", included = true),
                    Offer("Hulu", "US", included = true),
                ),
            ),
        )
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("iplayer" to "bbc.iplayer", "hulu" to "com.hulu.livingroomplus"),
            names = mapOf("bbc.iplayer" to "BBC iPlayer", "com.hulu.livingroomplus" to "Hulu"),
            appRegions = mapOf(
                "bbc.iplayer" to listOf(AppRegion("GB", "London", "ldn")),
                "com.hulu.livingroomplus" to listOf(AppRegion("US", "New York", "ny")),
            ),
            activeCountry = "US",
        )
        assertEquals(listOf("Hulu", "BBC iPlayer"), Titles.options(title, watchable).map { it.serviceName })
    }

    @Test
    fun `a film that needs a paid plan is offered only to those who have it`() {
        for ((id, provider, plan) in listOf(Triple("youtube", "YouTube Premium", "youtube-premium"), Triple("itvx", "ITVX Premium", "itvx-premium"))) {
            val film = Title("movie/1", "Film", details = TitleDetails(listOf(Offer(provider, "GB", included = true))))
            val without = Watchable("GB", mapOf(id to "app"))
            assertEquals(emptyList<WatchOption>(), Titles.options(film, without))
            assertEquals(listOf("app"), Titles.options(film, without.copy(plans = setOf(plan))).map { it.packageName })
        }
    }

    @Test
    fun `offers films to rent, buy, or watch free on YouTube`() {
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("youtube" to "com.google.android.youtube.tv", "netflix" to "com.netflix.ninja"),
            names = mapOf("com.google.android.youtube.tv" to "YouTube", "com.netflix.ninja" to "Netflix"),
        )
        val rented = Title("movie/1", "Film", details = TitleDetails(listOf(Offer("YouTube", "GB", included = false))))
        val free = Title("movie/2", "Free Film", details = TitleDetails(listOf(Offer("YouTube Free", "GB", included = true))))
        val both = Title(
            "movie/3",
            "Both",
            details = TitleDetails(listOf(Offer("YouTube", "GB", included = false), Offer("Netflix", "GB", included = true))),
        )
        assertEquals(listOf(WatchOption("YouTube", "com.google.android.youtube.tv", "GB", false)), Titles.options(rented, watchable))
        assertEquals(listOf(WatchOption("YouTube", "com.google.android.youtube.tv", "GB", true)), Titles.options(free, watchable))
        assertEquals(listOf("Netflix", "YouTube"), Titles.options(both, watchable).map { it.serviceName })
    }

    @Test
    fun `matches add-on channels only when opted in and host app is installed`() {
        val title = Title(
            "tv/99",
            "Prestige Show",
            details = TitleDetails(listOf(Offer("HBO Max Amazon Channel", "US", included = true))),
        )
        val base = Watchable(
            home = "US",
            packages = mapOf("prime" to "com.amazon.amazonvideo.livingroom"),
            names = mapOf("com.amazon.amazonvideo.livingroom" to "Prime Video"),
        )
        // Not opted in -> ignored.
        assertEquals(emptyList<WatchOption>(), Titles.options(title, base))
        // Opted in -> opens Prime Video.
        val optedIn = base.copy(channels = setOf("prime-hbomax"))
        assertEquals(
            listOf(WatchOption("HBO Max (Prime Video)", "com.amazon.amazonvideo.livingroom", "US", true)),
            Titles.options(title, optedIn),
        )
        // Host app missing -> ignored even if opted in.
        assertEquals(emptyList<WatchOption>(), Titles.options(title, optedIn.copy(packages = emptyMap())))
    }

    @Test
    fun `matches US regional PBS stations, PBS Kids, and PBS Prime Video channels`() {
        val show = Title(
            "tv/108255",
            "All Creatures Great and Small",
            details = TitleDetails(
                listOf(
                    Offer("Thirteen", "US", included = true),
                    Offer("WETA+", "US", included = true),
                    Offer("KQED", "US", included = true),
                    Offer("PBS Masterpiece Amazon Channel", "US", included = true),
                ),
            ),
        )
        val pbsOnly = Watchable(
            home = "US",
            packages = mapOf("pbs" to "com.pbs.video", "prime" to "com.amazon.amazonvideo.livingroom"),
            names = mapOf("com.pbs.video" to "PBS", "com.amazon.amazonvideo.livingroom" to "Prime Video"),
        )
        assertEquals(
            listOf(WatchOption("PBS", "com.pbs.video", "US", true)),
            Titles.options(show, pbsOnly),
        )
        val withMasterpiece = pbsOnly.copy(channels = setOf("prime-pbs-masterpiece"))
        assertEquals(
            listOf("PBS", "PBS Masterpiece (Prime Video)"),
            Titles.options(show, withMasterpiece).map { it.serviceName },
        )

        val kidsShow = Title(
            "tv/123",
            "Daniel Tiger",
            details = TitleDetails(listOf(Offer("PBS Kids", "US", included = true))),
        )
        val withKids = Watchable(
            home = "US",
            packages = mapOf("pbskids" to "org.pbskids.video"),
            names = mapOf("org.pbskids.video" to "PBS Kids"),
        )
        assertEquals(
            listOf(WatchOption("PBS Kids", "org.pbskids.video", "US", true)),
            Titles.options(kidsShow, withKids),
        )

        assertEquals(listOf("prime-pbs-documentaries"), Services.channelsForProvider("PBS Documentaries Amazon Channel").map { it.id })
        assertEquals(listOf("prime-pbs-living"), Services.channelsForProvider("PBS Living Amazon Channel").map { it.id })
        assertEquals(listOf("prime-pbs-kids"), Services.channelsForProvider("PBS Kids Amazon Channel").map { it.id })
        assertEquals(listOf("prime-pbs-america"), Services.channelsForProvider("PBS America Amazon Channel").map { it.id })
    }

    @Test
    fun `ranks popular prefix matches like The Grinch ahead of obscure exact matches`() {
        val obscureExact = Title("movie/1", "Grin", year = "2019", popularity = 0.6, votes = 3)
        val grinch2018 = Title("movie/2", "The Grinch", year = "2018", score = 6.9, popularity = 85.0, votes = 4500)
        val grinch2000 = Title("movie/3", "How the Grinch Stole Christmas", year = "2000", score = 6.8, popularity = 70.0, votes = 7500)
        val unrelated = Title("tv/4", "Something Else", year = "2020", popularity = 5.0, votes = 20)

        val ranked = Tmdb.rank("grin", listOf(obscureExact, unrelated, grinch2018, grinch2000))
        assertEquals(
            listOf("How the Grinch Stole Christmas", "The Grinch", "Grin", "Something Else"),
            ranked.map { it.name },
        )

        // A popular exact title still beats a prefix match.
        val up = Title("movie/10", "Up", score = 8.0, popularity = 90.0, votes = 20000)
        val upInTheAir = Title("movie/11", "Up in the Air", score = 7.0, popularity = 20.0, votes = 4000)
        assertEquals(listOf("Up", "Up in the Air"), Tmdb.rank("up", listOf(upInTheAir, up)).map { it.name })
    }

    @Test
    fun `searchMovies and searchShows parse results without media_type and keep up to 20 ranked results`() {
        val movieJson = """{"results": [{"id": 1, "title": "The Grinch", "release_date": "2018-11-08", "vote_average": 6.9, "vote_count": 4500, "popularity": 85.0}]}"""
        val tvJson = """{"results": [{"id": 2, "name": "Grimm", "first_air_date": "2011-10-28", "vote_average": 8.3, "vote_count": 3200, "popularity": 60.0}]}"""
        val movies = Tmdb.searchMovies(movieJson)
        val shows = Tmdb.searchShows(tvJson)
        assertEquals("movie/1", movies.single().id)
        assertEquals(4500, movies.single().votes)
        assertEquals("tv/2", shows.single().id)

        val many = (1..30).map { i -> Title("movie/$i", "Grin $i", votes = i * 10, popularity = i.toDouble()) }
        assertEquals(20, Tmdb.rank("grin", many).size)
    }

    @Test
    fun `services the user put higher come first, after included ones and those without a region switch`() {
        val title = Title(
            "movie/1",
            "x",
            details = TitleDetails(
                listOf(
                    Offer("Apple TV Store", "GB", false),
                    Offer("Amazon Video", "GB", false),
                    Offer("Netflix", "US", true),
                    Offer("Disney Plus", "GB", true),
                    Offer("MUBI", "GB", true),
                ),
            ),
        )
        val watchable = Watchable(
            "GB",
            listOf("appletv", "prime", "netflix", "disney", "mubi").associateWith { it },
            appRegions = mapOf("netflix" to listOf(AppRegion("US"))),
        )
        fun order(vararg apps: String) = Titles.options(title, watchable.copy(appOrder = apps.toList())).map { it.packageName }

        assertEquals(listOf("disney", "mubi", "netflix", "appletv", "prime"), order())
        assertEquals(listOf("mubi", "disney", "netflix", "prime", "appletv"), order("prime", "netflix", "mubi", "disney", "appletv"))
    }

    @Test
    fun `services that open the title come before ones that search for it, each in order`() {
        val (a, b, c) = listOf("a", "b", "c").map { WatchOption(it, it, "GB", included = true) }
        val all = listOf(a, b, c)
        assertEquals(listOf(listOf(b), listOf(a, c)), Titles.byLink(all, setOf(b)))
        assertEquals(listOf(listOf(a, c), listOf(b)), Titles.byLink(all, setOf(c, a)))
        assertEquals(listOf(all), Titles.byLink(all, emptySet()))
        assertEquals(listOf(all), Titles.byLink(all, all.toSet()))
        assertEquals(emptyList<List<WatchOption>>(), Titles.byLink(emptyList(), emptySet()))
    }

    @Test
    fun `moving a service passes the next one shown, and the rest keep the usual order`() {
        val shown = setOf("netflix", "prime", "appletv")
        fun shownOrder(chosen: List<String>) = Services.order(chosen).filter { it in shown }
        // Until it's changed, the ones with the most direct links come first.
        assertEquals(listOf("appletv", "netflix", "prime"), shownOrder(emptyList()))

        val up = Services.move(emptyList(), shown, "prime", -1)
        assertEquals(listOf("appletv", "prime", "netflix"), shownOrder(up))
        assertEquals(listOf("appletv", "netflix", "prime"), shownOrder(Services.move(up, shown, "prime", 1)))
        assertEquals(up, Services.move(up, shown, "appletv", -1))
        assertEquals(Services.all.map { it.id }.toSet(), up.toSet())
        assertEquals("netflix", Services.order(listOf("gone", "netflix")).first())
    }
}
