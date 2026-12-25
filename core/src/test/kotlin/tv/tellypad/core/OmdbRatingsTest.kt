package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OmdbRatingsTest {
    @Test
    fun `parses IMDb, Rotten Tomatoes, and Metacritic scores and formats them`() {
        val json = """
            {
              "Response": "True",
              "imdbRating": "8.8",
              "Metascore": "74",
              "Ratings": [
                {"Source": "Internet Movie Database", "Value": "8.8/10"},
                {"Source": "Rotten Tomatoes", "Value": "87%"},
                {"Source": "Metacritic", "Value": "74/100"}
              ]
            }
        """.trimIndent()

        val result = OmdbRatings.parse(json)
        assertEquals(
            OmdbResult.Found(ExternalRatings(imdb = "8.8", rottenTomatoes = "87%", metacritic = "74")),
            result,
        )
        assertEquals(
            "IMDb 8.8 · Rotten Tomatoes 87% · Metacritic 74",
            (result as OmdbResult.Found).ratings.format(),
        )
    }

    @Test
    fun `skips N-A values and falls back to Ratings array entries`() {
        val json = """
            {
              "Response": "True",
              "imdbRating": "N/A",
              "Metascore": "N/A",
              "Ratings": [
                {"Source": "Internet Movie Database", "Value": "7.5/10"},
                {"Source": "Rotten Tomatoes", "Value": "N/A"},
                {"Source": "Metacritic", "Value": "68/100"}
              ]
            }
        """.trimIndent()

        val result = OmdbRatings.parse(json) as OmdbResult.Found
        assertEquals(ExternalRatings(imdb = "7.5", rottenTomatoes = null, metacritic = "68"), result.ratings)
        assertEquals("IMDb 7.5 · Metacritic 68", result.ratings.format())
    }

    @Test
    fun `distinguishes refused key, used-up key and missing title or empty scores`() {
        assertEquals(
            OmdbResult.KeyRefused,
            OmdbRatings.parse("""{"Response":"False","Error":"Invalid API key!"}"""),
        )
        assertEquals(
            OmdbResult.LimitReached,
            OmdbRatings.parse("""{"Response":"False","Error":"Request limit reached!"}"""),
        )
        assertEquals(
            OmdbResult.NotFound,
            OmdbRatings.parse("""{"Response":"False","Error":"Movie not found!"}"""),
        )
        assertEquals(
            OmdbResult.NotFound,
            OmdbRatings.parse("""{"Response":"True","imdbRating":"N/A","Metascore":"N/A","Ratings":[]}"""),
        )
    }

    @Test
    fun `validates IMDb IDs and extracts them from TMDB details`() {
        assertTrue(OmdbRatings.isValidImdbId("tt1375666"))
        assertTrue(OmdbRatings.isValidImdbId("tt12345678"))
        assertFalse(OmdbRatings.isValidImdbId("tt123"))
        assertFalse(OmdbRatings.isValidImdbId("1375666"))
        assertFalse(OmdbRatings.isValidImdbId("tt1375666&apikey=x"))

        val withValid = Tmdb.details("""{"external_ids":{"imdb_id":"tt1375666","wikidata_id":"Q25188"}}""")
        assertEquals("tt1375666", withValid.imdbId)
        assertEquals("Q25188", withValid.wikidataId)

        val withInvalid = Tmdb.details("""{"external_ids":{"imdb_id":"not-an-id"}}""")
        assertNull(withInvalid.imdbId)
    }
}
