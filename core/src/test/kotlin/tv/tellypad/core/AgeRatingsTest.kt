package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgeRatingsTest {
    @Test
    fun `minimumAge normalizes US, UK, AU, DE, and unrated certifications`() {
        assertEquals(0, AgeRatings.minimumAge("G"))
        assertEquals(0, AgeRatings.minimumAge("U"))
        assertEquals(0, AgeRatings.minimumAge("TV-Y"))
        assertEquals(7, AgeRatings.minimumAge("TV-Y7-FV"))
        assertEquals(6, AgeRatings.minimumAge("FSK 6"))
        assertEquals(10, AgeRatings.minimumAge("PG"))
        assertEquals(12, AgeRatings.minimumAge("12A"))
        assertEquals(13, AgeRatings.minimumAge("PG-13"))
        assertEquals(14, AgeRatings.minimumAge("TV-14"))
        assertEquals(15, AgeRatings.minimumAge("15"))
        assertEquals(15, AgeRatings.minimumAge("MA15+"))
        assertEquals(17, AgeRatings.minimumAge("R"))
        assertEquals(17, AgeRatings.minimumAge("TV-MA"))
        assertEquals(18, AgeRatings.minimumAge("NC-17"))
        assertEquals(18, AgeRatings.minimumAge("18"))
        assertNull(AgeRatings.minimumAge("NR"))
        assertNull(AgeRatings.minimumAge(""))
    }

    @Test
    fun `kid profiles exclude R-rated and horror titles while keeping family titles`() {
        val rHorror = Title(
            id = "movie/1",
            name = "The Conjuring",
            genreIds = setOf(27, 53),
            details = TitleDetails(ages = mapOf("US" to "R", "GB" to "15"), genreIds = setOf(27, 53)),
        )
        val pgHorror = Title(
            id = "movie/2",
            name = "Poltergeist",
            genreIds = setOf(27),
            details = TitleDetails(ages = mapOf("US" to "PG"), genreIds = setOf(27)),
        )
        val pgFamily = Title(
            id = "movie/3",
            name = "Paddington",
            genreIds = setOf(10751, 35),
            details = TitleDetails(ages = mapOf("US" to "PG", "GB" to "PG"), genreIds = setOf(10751, 35)),
        )
        val gAnimated = Title(
            id = "movie/4",
            name = "My Neighbor Totoro",
            genreIds = setOf(16, 10751),
            details = TitleDetails(ages = mapOf("US" to "G", "GB" to "U"), genreIds = setOf(16, 10751)),
        )
        val pg13Action = Title(
            id = "movie/5",
            name = "Spider-Man",
            genreIds = setOf(28, 12),
            details = TitleDetails(ages = mapOf("US" to "PG-13", "GB" to "12A"), genreIds = setOf(28, 12)),
        )
        val unratedDrama = Title(
            id = "movie/6",
            name = "Indie Drama",
            genreIds = setOf(18),
            details = TitleDetails(ages = emptyMap(), genreIds = setOf(18)),
        )
        val unratedKids = Title(
            id = "tv/7",
            name = "Bluey",
            genreIds = setOf(16, 10762),
            details = TitleDetails(ages = emptyMap(), genreIds = setOf(16, 10762)),
        )

        // ALL allows everything.
        assertTrue(AgeRatings.allowsTitle(rHorror, ProfileAgeRange.ALL, "US"))
        assertTrue(AgeRatings.allowsTitle(unratedDrama, ProfileAgeRange.ALL, "US"))

        // YOUNG_KIDS (up to 7): allows G/U and unrated Kids, blocks PG, PG-13, R, Horror, and unrated Drama.
        assertTrue(AgeRatings.allowsTitle(gAnimated, ProfileAgeRange.YOUNG_KIDS, "US"))
        assertTrue(AgeRatings.allowsTitle(unratedKids, ProfileAgeRange.YOUNG_KIDS, "US"))
        assertFalse(AgeRatings.allowsTitle(pgFamily, ProfileAgeRange.YOUNG_KIDS, "US"))
        assertFalse(AgeRatings.allowsTitle(rHorror, ProfileAgeRange.YOUNG_KIDS, "US"))
        assertFalse(AgeRatings.allowsTitle(pgHorror, ProfileAgeRange.YOUNG_KIDS, "US"))
        assertFalse(AgeRatings.allowsTitle(unratedDrama, ProfileAgeRange.YOUNG_KIDS, "US"))

        // OLDER_KIDS (up to 12): allows G and PG Family, blocks Horror (even PG), PG-13 (US), R, and unrated Drama.
        assertTrue(AgeRatings.allowsTitle(gAnimated, ProfileAgeRange.OLDER_KIDS, "US"))
        assertTrue(AgeRatings.allowsTitle(pgFamily, ProfileAgeRange.OLDER_KIDS, "US"))
        assertFalse(AgeRatings.allowsTitle(pgHorror, ProfileAgeRange.OLDER_KIDS, "US"))
        assertFalse(AgeRatings.allowsTitle(pg13Action, ProfileAgeRange.OLDER_KIDS, "US"))
        assertFalse(AgeRatings.allowsTitle(rHorror, ProfileAgeRange.OLDER_KIDS, "US"))
        assertFalse(AgeRatings.allowsTitle(unratedDrama, ProfileAgeRange.OLDER_KIDS, "US"))

        // TEENS (up to 15): allows PG-13, blocks R and TV-MA.
        assertTrue(AgeRatings.allowsTitle(pg13Action, ProfileAgeRange.TEENS, "US"))
        assertFalse(AgeRatings.allowsTitle(rHorror, ProfileAgeRange.TEENS, "US"))
    }

    @Test
    fun `Recommendations filters candidates and detailed titles by ProfileAgeRange`() {
        val watchable = Watchable(
            home = "US",
            packages = mapOf("netflix" to "com.netflix.ninja"),
            names = mapOf("netflix" to "Netflix"),
        )
        val offer = listOf(Offer("Netflix", "US", included = true))
        val horror = Title(
            id = "movie/1",
            name = "Scary Movie",
            genreIds = setOf(27),
            details = TitleDetails(offers = offer, ages = mapOf("US" to "R"), genreIds = setOf(27)),
        )
        val family = Title(
            id = "movie/2",
            name = "Toy Story",
            genreIds = setOf(16, 10751),
            details = TitleDetails(offers = offer, ages = mapOf("US" to "G"), genreIds = setOf(16, 10751)),
        )

        val candidates = Recommendations.selectTmdbCandidates(
            perSeed = listOf(listOf(horror, family)),
            followedIds = emptySet(),
            ageRange = ProfileAgeRange.OLDER_KIDS,
        )
        assertEquals(listOf("movie/2"), candidates.map { it.id })

        val resolved = Recommendations.fromTmdbCandidates(
            detailed = listOf(horror, family),
            followedIds = emptySet(),
            watching = emptyList(),
            watchable = watchable,
            ageRange = ProfileAgeRange.OLDER_KIDS,
        )
        assertEquals(listOf("Toy Story"), resolved.map { it.title })
    }

    @Test
    fun `Tmdb parses genre_ids and genres from JSON`() {
        val page = Tmdb.page(
            """{"results":[{"id":1,"title":"Spooky","genre_ids":[27,53],"vote_count":100,"vote_average":7.0,"popularity":10.0}],"total_pages":1}""",
            isMovie = true,
        )
        assertEquals(setOf(27, 53), page.titles.single().genreIds)

        val details = Tmdb.details(
            """{"genres":[{"id":16,"name":"Animation"},{"id":10751,"name":"Family"}]}""",
        )
        assertEquals(setOf(16, 10751), details.genreIds)
    }

    @Test
    fun `Profiles setAgeRange updates ageRange and clears cached TMDB recommendations`() {
        val rec = RecommendedTitle("rec/movie/1", "R Movie", "netflix", "Netflix", tmdbId = "movie/1")
        val profile = UserProfile(
            id = "kids",
            name = "Kids",
            data = ProfileData(cachedTmdbRecommendations = listOf(rec), tmdbRecommendationsCheckedAtMillis = 999L),
        )
        val updated = Profiles.setAgeRange(listOf(profile), "kids", ProfileAgeRange.YOUNG_KIDS).single()
        assertEquals(ProfileAgeRange.YOUNG_KIDS, updated.ageRange)
        assertTrue(updated.data.cachedTmdbRecommendations.isEmpty())
        assertEquals(0L, updated.data.tmdbRecommendationsCheckedAtMillis)
    }
}
