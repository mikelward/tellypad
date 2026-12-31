package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WikidataLinksTest {

    @Test
    fun `validates QIDs and rejects malformed values`() {
        assertTrue(WikidataLinks.isValidQid("Q25188"))
        assertTrue(WikidataLinks.isValidQid(" Q1 "))
        assertFalse(WikidataLinks.isValidQid("Q0"))
        assertFalse(WikidataLinks.isValidQid("25188"))
        assertFalse(WikidataLinks.isValidQid("Q123&extra=1"))
        assertFalse(WikidataLinks.isValidQid(""))
    }

    @Test
    fun `parses claims preferring preferred rank and ignoring deprecated statements`() {
        val json = """
            {
              "entities": {
                "Q25188": {
                  "claims": {
                    "P1874": [
                      {
                        "rank": "deprecated",
                        "mainsnak": { "datavalue": { "value": "99999999" } }
                      },
                      {
                        "rank": "normal",
                        "mainsnak": { "datavalue": { "value": "70131314" } }
                      },
                      {
                        "rank": "preferred",
                        "mainsnak": { "datavalue": { "value": "70131315" } }
                      }
                    ],
                    "P8055": [
                      {
                        "rank": "normal",
                        "mainsnak": { "datavalue": { "value": "amzn1.dv.gti.abc123" } }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val claims = WikidataLinks.parseClaims(json, "Q25188")
        assertEquals("70131315", claims["P1874"])
        assertEquals("amzn1.dv.gti.abc123", claims["P8055"])
    }

    @Test
    fun `builds deep links for supported streaming services and respects movie vs series`() {
        val claims = mapOf(
            "P1874" to "80057281",
            "P7595" to "movie123",
            "P7596" to "series456",
            "P8055" to "B07ZPDN57Q",
            "P14462" to "amzn1.dv.gti.xyz",
            "P9586" to "umc.cmc.mov",
            "P9751" to "umc.cmc.show",
            "P6466" to "hulu-mov",
            "P6467" to "hulu-ser",
            "P827" to "b006m86d",
            "P1651" to "dQw4w9WgXcQ",
            "P7299" to "in-the-mood-for-love",
            "P11330" to "GRMG8ZQZR",
        )

        assertEquals("https://www.netflix.com/title/80057281", WikidataLinks.deepLinkFor("com.netflix.ninja", claims, isMovie = true))
        assertEquals("https://www.netflix.com/title/80057281", WikidataLinks.deepLinkFor("com.netflix.mediaclient", claims, isMovie = true))
        assertEquals("https://www.disneyplus.com/movies/wd/movie123", WikidataLinks.deepLinkFor("com.disney.disneyplus", claims, isMovie = true))
        assertEquals("https://www.disneyplus.com/series/wd/series456", WikidataLinks.deepLinkFor("com.disney.disneyplus", claims, isMovie = false))
        val disneyWithBrowse = claims + ("P13902" to "entity-f6174ebf-cb92-453c-a52b-62bb3576e402")
        assertEquals(
            "https://www.disneyplus.com/browse/entity-f6174ebf-cb92-453c-a52b-62bb3576e402",
            WikidataLinks.deepLinkFor("com.disney.disneyplus", disneyWithBrowse, isMovie = true),
        )
        assertEquals(
            "https://www.disneyplus.com/browse/entity-f6174ebf-cb92-453c-a52b-62bb3576e402",
            WikidataLinks.deepLinkFor("com.disney.disneyplus", disneyWithBrowse, isMovie = false),
        )
        assertEquals("https://app.primevideo.com/detail?gti=amzn1.dv.gti.xyz", WikidataLinks.deepLinkFor("com.amazon.amazonvideo.livingroom", claims, isMovie = true))
        assertEquals("https://www.primevideo.com/dp/B07ZPDN57Q", WikidataLinks.deepLinkFor("com.amazon.amazonvideo.livingroom", mapOf("P8055" to "B07ZPDN57Q"), isMovie = true))
        assertEquals("https://tv.apple.com/movie/umc.cmc.mov", WikidataLinks.deepLinkFor("com.apple.atve.androidtv.appletv", claims, isMovie = true))
        assertEquals("https://tv.apple.com/show/umc.cmc.show", WikidataLinks.deepLinkFor("com.apple.atve.androidtv.appletv", claims, isMovie = false))
        assertEquals("https://www.hulu.com/movie/hulu-mov", WikidataLinks.deepLinkFor("com.hulu.livingroomplus", claims, isMovie = true))
        assertEquals("https://www.hulu.com/series/hulu-ser", WikidataLinks.deepLinkFor("com.hulu.livingroomplus", claims, isMovie = false))
        assertEquals("https://www.hulu.com/movie/hulu-mov", WikidataLinks.deepLinkFor("com.hulu.plus", claims, isMovie = true))
        assertEquals("https://www.bbc.co.uk/iplayer/episodes/b006m86d", WikidataLinks.deepLinkFor("bbc.iplayer.android", claims, isMovie = false))
        assertEquals("https://www.bbc.co.uk/iplayer/episodes/b006m86d", WikidataLinks.deepLinkFor("uk.co.bbc.iplayer", claims, isMovie = false))
        assertNull(WikidataLinks.deepLinkFor("com.google.android.youtube.tv", claims, isMovie = true))
        assertEquals("https://mubi.com/films/in-the-mood-for-love", WikidataLinks.deepLinkFor("com.mubi", claims, isMovie = true))
        assertEquals("https://www.crunchyroll.com/series/GRMG8ZQZR", WikidataLinks.deepLinkFor("com.crunchyroll.crunchyroid", claims, isMovie = false))
        assertNull(WikidataLinks.deepLinkFor("com.crunchyroll.crunchyroid", mapOf("P4110" to "heroman"), isMovie = false))

        // HBO Max accepts live (show|movie)/<uuid> IDs and ignores dead pre-2023 urn:hbo:... IDs.
        assertTrue(WikidataLinks.supportsPackage("com.wbd.stream"))
        assertEquals(
            "https://play.hbomax.com/show/9ec0e921-f78f-42e9-a461-5237794afd78",
            WikidataLinks.deepLinkFor("com.wbd.stream", mapOf("P8298" to "show/9ec0e921-f78f-42e9-a461-5237794afd78"), isMovie = false),
        )
        assertEquals(
            "https://play.hbomax.com/movie/dfa50804-e6f6-4fa2-a732-693dbc50527b",
            WikidataLinks.deepLinkFor("com.wbd.stream", mapOf("P8298" to "movie/dfa50804-e6f6-4fa2-a732-693dbc50527b"), isMovie = true),
        )
        assertNull(
            WikidataLinks.deepLinkFor("com.wbd.stream", mapOf("P8298" to "feature/urn:hbo:feature:GZDaHTAHoeJfDVQEAABSi"), isMovie = true),
        )

        // Tubi and Fandango at Home direct links.
        assertTrue(WikidataLinks.supportsPackage("com.tubitv"))
        val tubiClaims = mapOf("P7760" to "391453", "P7761" to "10")
        assertEquals("https://tubitv.com/movies/391453", WikidataLinks.deepLinkFor("com.tubitv", tubiClaims, isMovie = true))
        assertEquals("https://tubitv.com/series/10", WikidataLinks.deepLinkFor("com.tubitv", tubiClaims, isMovie = false))
        assertTrue(WikidataLinks.supportsPackage("air.com.vudu.air.DownloaderTablet"))
        assertEquals(
            "https://athome.fandango.com/content/browse/details/wd/12422",
            WikidataLinks.deepLinkFor("air.com.vudu.air.DownloaderTablet", mapOf("P7334" to "12422"), isMovie = true),
        )
        assertNull(WikidataLinks.deepLinkFor("com.unknown.app", claims, isMovie = true))
    }

    @Test
    fun `parseClaims skips legacy urn HBO Max statements in favor of a live UUID statement`() {
        val json = """
            {
              "entities": {
                "Q12345": {
                  "claims": {
                    "P8298": [
                      {
                        "rank": "normal",
                        "mainsnak": { "datavalue": { "value": "feature/urn:hbo:feature:GZDaHTAHoeJfDVQEAABSi" } }
                      },
                      {
                        "rank": "normal",
                        "mainsnak": { "datavalue": { "value": "show/9ec0e921-f78f-42e9-a461-5237794afd78" } }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val parsed = WikidataLinks.parseClaims(json, "Q12345")
        assertEquals("show/9ec0e921-f78f-42e9-a461-5237794afd78", parsed["P8298"])
    }

    @Test
    fun `Tmdb details parses wikidata_id from external_ids`() {
        val json = """
            {
              "watch/providers": { "results": {} },
              "release_dates": { "results": [] },
              "external_ids": {
                "wikidata_id": "Q25188"
              }
            }
        """.trimIndent()
        val details = Tmdb.details(json)
        assertEquals("Q25188", details.wikidataId)
    }
}
