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
                Title("tv/1", "The Kitchen", "2022", "https://image.tmdb.org/t/p/w300/b.jpg", 8.2),
                Title("movie/3", "Bears"),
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
}
