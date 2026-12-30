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
}
