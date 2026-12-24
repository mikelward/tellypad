package tv.tellypad.core

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalLibraryTest {
    @Test
    fun `normalizes http and https base URLs, defaults missing scheme to http, and rejects invalid ones`() {
        assertEquals("http://192.168.1.10:32400", PersonalLibrary.normalizeBaseUrl(" http://192.168.1.10:32400/ "))
        assertEquals("http://192.168.1.10:32400", PersonalLibrary.normalizeBaseUrl("192.168.1.10:32400"))
        assertEquals("http://plex.local", PersonalLibrary.normalizeBaseUrl("plex.local/"))
        assertEquals("https://media.example.com/jellyfin", PersonalLibrary.normalizeBaseUrl("https://media.example.com/jellyfin///"))
        assertNull(PersonalLibrary.normalizeBaseUrl("ftp://192.168.1.10"))
        assertNull(PersonalLibrary.normalizeBaseUrl("http://"))
        assertNull(PersonalLibrary.normalizeBaseUrl("192.168.1.10:99999"))
        assertNull(PersonalLibrary.normalizeBaseUrl("not a url"))
    }

    @Test
    fun `builds Plex and Jellyfin requests with token in headers rather than URL`() {
        val plex = MediaServerConfig(MediaServerKind.PLEX, "http://192.168.1.10:32400/", "plex-secret")
        val plexReq = PersonalLibrary.searchRequest(plex, "the bear")!!
        assertEquals("http://192.168.1.10:32400/hubs/search?query=the+bear&limit=10", plexReq.url)
        assertFalse(plexReq.url.contains("plex-secret"))
        assertEquals("plex-secret", plexReq.headers["X-Plex-Token"])

        val jellyfin = MediaServerConfig(MediaServerKind.JELLYFIN, "http://192.168.1.10:8096", "jf-secret")
        val jfReq = PersonalLibrary.searchRequest(jellyfin, "severance")!!
        assertTrue(jfReq.url.startsWith("http://192.168.1.10:8096/Items?searchTerm=severance"))
        assertFalse(jfReq.url.contains("jf-secret"))
        assertEquals("jf-secret", jfReq.headers["X-Emby-Token"])

        assertNull(PersonalLibrary.searchRequest(plex.copy(token = "  "), "bear"))
    }

    @Test
    fun `parses Plex movies and shows while ignoring episodes and music`() {
        val json = """
            {
              "MediaContainer": {
                "Hub": [
                  {
                    "type": "movie",
                    "Metadata": [
                      {"ratingKey": "101", "type": "movie", "title": "The Matrix", "year": 1999}
                    ]
                  },
                  {
                    "type": "show",
                    "Metadata": [
                      {"ratingKey": "202", "type": "show", "title": "The Bear", "year": 2022},
                      {"ratingKey": "203", "type": "episode", "title": "System", "year": 2022}
                    ]
                  },
                  {
                    "type": "artist",
                    "Metadata": [
                      {"ratingKey": "303", "type": "artist", "title": "The Bear Band"}
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        assertEquals(
            listOf(
                LibraryItem("101", "The Matrix", "1999", MediaServerKind.PLEX),
                LibraryItem("202", "The Bear", "2022", MediaServerKind.PLEX),
            ),
            PersonalLibrary.parse(MediaServerKind.PLEX, json),
        )
    }

    @Test
    fun `parses Jellyfin and Emby movies and series`() {
        val json = """
            {
              "Items": [
                {"Id": "abc", "Type": "Movie", "Name": "Dune", "ProductionYear": 2021},
                {"Id": "def", "Type": "Series", "Name": "Severance", "ProductionYear": 2022},
                {"Id": "ghi", "Type": "Audio", "Name": "Dune Soundtrack", "ProductionYear": 2021}
              ]
            }
        """.trimIndent()
        assertEquals(
            listOf(
                LibraryItem("abc", "Dune", "2021", MediaServerKind.JELLYFIN),
                LibraryItem("def", "Severance", "2022", MediaServerKind.JELLYFIN),
            ),
            PersonalLibrary.parse(MediaServerKind.JELLYFIN, json),
        )
        assertEquals(
            MediaServerKind.EMBY,
            PersonalLibrary.parse(MediaServerKind.EMBY, json).first().server,
        )
    }

    @Test(expected = SerializationException::class)
    fun `rejects non-object JSON`() {
        PersonalLibrary.parse(MediaServerKind.PLEX, "[]")
    }

    @Test
    fun `merges library items by name and year without conflating remakes or duplicating IDs`() {
        val dune1984 = PersonalLibrary.MergedTitle(
            Title("movie/841", "Dune", "1984"),
            age = "PG",
            options = listOf(WatchOption("Netflix", "com.netflix.ninja", "GB", true)),
            locating = false,
        )
        val dune2021 = PersonalLibrary.MergedTitle(
            Title("movie/438631", "Dune", "2021"),
            age = "12A",
            options = listOf(WatchOption("HBO Max", "com.wbd.stream", "US", true)),
            locating = false,
        )
        val owned2021 = LibraryItem("jf-1", "Dune", "2021", MediaServerKind.JELLYFIN)
        val owned1984 = LibraryItem("jf-2", "Dune", "1984", MediaServerKind.JELLYFIN)
        val ownedDuplicate2021 = LibraryItem("jf-3", "Dune", "2021", MediaServerKind.JELLYFIN)

        val installed = mapOf(MediaServerKind.JELLYFIN.packageName to "Jellyfin")

        // Remake with matching year merges only with 2021, leaving 1984 untouched.
        val merged = PersonalLibrary.merge(listOf(owned2021), listOf(dune1984, dune2021), installed)
        assertEquals(listOf("movie/438631", "movie/841"), merged.map { it.title.id })
        assertEquals(listOf("Jellyfin", "HBO Max"), merged[0].options.map { it.serviceName })
        assertEquals(listOf("Netflix"), merged[1].options.map { it.serviceName })

        // Multiple library items with the same name & year never reuse the same TMDB ID.
        val dupMerged = PersonalLibrary.merge(listOf(owned2021, ownedDuplicate2021), listOf(dune2021), installed)
        assertEquals(listOf("movie/438631", "jellyfin/jf-3"), dupMerged.map { it.title.id })

        // Yearless library item with two same-name TMDB remakes stays distinct rather than guessing.
        val ambiguous = PersonalLibrary.merge(listOf(LibraryItem("jf-9", "Dune", null, MediaServerKind.JELLYFIN)), listOf(dune1984, dune2021), installed)
        assertEquals(listOf("jellyfin/jf-9", "movie/841", "movie/438631"), ambiguous.map { it.title.id })

        // Both years owned match their respective TMDB entries.
        val both = PersonalLibrary.merge(listOf(owned1984, owned2021), listOf(dune1984, dune2021), installed)
        assertEquals(listOf("movie/841", "movie/438631"), both.map { it.title.id })

        // When preserveOrder is true (late library response), online order doesn't shift.
        val lateExtra = LibraryItem("jf-5", "Dune Behind the Scenes", "2021", MediaServerKind.JELLYFIN)
        val preserved = PersonalLibrary.merge(listOf(owned2021, lateExtra), listOf(dune1984, dune2021), installed, preserveOrder = true)
        assertEquals(listOf("movie/841", "movie/438631", "jellyfin/jf-5"), preserved.map { it.title.id })
        assertEquals(listOf("Netflix"), preserved[0].options.map { it.serviceName })
        assertEquals(listOf("Jellyfin", "HBO Max"), preserved[1].options.map { it.serviceName })

        // When keepLibraryId is true (library arrived first), the card keeps its library ID when TMDB enriches it.
        val keptId = PersonalLibrary.merge(listOf(owned2021), listOf(dune1984, dune2021), installed, keepLibraryId = true)
        assertEquals(listOf("jellyfin/jf-1", "movie/841"), keptId.map { it.title.id })
        assertEquals("12A", keptId[0].age)
        assertEquals(listOf("Jellyfin", "HBO Max"), keptId[0].options.map { it.serviceName })

        // When the media server app isn't installed, keep the results but don't offer the missing app.
        val notInstalled = PersonalLibrary.merge(listOf(owned2021, lateExtra), listOf(dune1984, dune2021), emptyMap())
        assertEquals(listOf("movie/438631", "jellyfin/jf-5", "movie/841"), notInstalled.map { it.title.id })
        assertEquals(listOf("HBO Max"), notInstalled[0].options.map { it.serviceName })
        assertTrue(notInstalled[1].options.isEmpty())
    }
}
