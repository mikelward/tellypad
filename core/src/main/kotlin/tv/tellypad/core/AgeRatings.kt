package tv.tellypad.core

import kotlinx.serialization.Serializable

/** Age range for a household profile, used to filter Home recommendations by certification and genre. */
@Serializable
enum class ProfileAgeRange(val maxAge: Int?) {
    /** No age-rating or genre filtering (default for adults and existing profiles). */
    ALL(null),

    /** Young children (up to ~7): G / U / TV-Y / TV-Y7 / TV-G; excludes Horror, Thriller, Crime, War. */
    YOUNG_KIDS(7),

    /** Older children (up to ~12): up to PG / 12A / 12 / TV-PG; excludes Horror. */
    OLDER_KIDS(12),

    /** Teens (up to ~15): up to PG-13 / TV-14 / 15 / M; excludes R / NC-17 / TV-MA / 16 / 18. */
    TEENS(15),
}

/**
 * Pure-Kotlin age-rating and genre filter for TMDB recommendations.
 * Maps certifications across common regions (US, GB, AU, NZ, CA, DE, AT, IE, etc.) to an
 * approximate minimum age so kid and teen profiles exclude mature titles like R-rated or horror films.
 */
object AgeRatings {
    private const val GENRE_ANIMATION = 16
    private const val GENRE_HORROR = 27
    private const val GENRE_THRILLER = 53
    private const val GENRE_CRIME = 80
    private const val GENRE_FAMILY = 10751
    private const val GENRE_WAR = 10752
    private const val GENRE_KIDS = 10762
    private const val GENRE_WAR_POLITICS = 10768

    private val KID_FRIENDLY_GENRES = setOf(GENRE_ANIMATION, GENRE_FAMILY, GENRE_KIDS)
    private val YOUNG_KIDS_BLOCKED_GENRES = setOf(GENRE_HORROR, GENRE_THRILLER, GENRE_CRIME, GENRE_WAR, GENRE_WAR_POLITICS)
    private val OLDER_KIDS_BLOCKED_GENRES = setOf(GENRE_HORROR)

    private val AGE_BY_CERTIFICATION: Map<String, Int> = mapOf(
        // General / all ages
        "G" to 0,
        "U" to 0,
        "AL" to 0,
        "ALL" to 0,
        "APTA" to 0,
        "E" to 0,
        "L" to 0,
        "C" to 0,
        "0" to 0,
        "FSK 0" to 0,
        "TV-Y" to 0,
        "TV-G" to 0,
        "TP" to 0,
        // Young kids (~6-8)
        "6" to 6,
        "6+" to 6,
        "FSK 6" to 6,
        "7" to 7,
        "7+" to 7,
        "TV-Y7" to 7,
        "TV-Y7-FV" to 7,
        "C8" to 8,
        "8+" to 8,
        // Older kids (~9-12)
        "9" to 9,
        "10" to 10,
        "10+" to 10,
        "PG" to 10,
        "TV-PG" to 10,
        "PG8" to 8,
        "11" to 11,
        "12" to 12,
        "12A" to 12,
        "12+" to 12,
        "PG-12" to 12,
        "PG12" to 12,
        "FSK 12" to 12,
        // Teens (~13-15)
        "PG-13" to 13,
        "PG13" to 13,
        "13" to 13,
        "13+" to 13,
        "RP13" to 13,
        "14" to 14,
        "14+" to 14,
        "14A" to 14,
        "TV-14" to 14,
        "15" to 15,
        "15A" to 15,
        "15+" to 15,
        "M" to 15,
        "MA15+" to 15,
        "MA 15+" to 15,
        // Mature / adult (16+)
        "16" to 16,
        "16+" to 16,
        "RP16" to 16,
        "FSK 16" to 16,
        "R" to 17,
        "TV-MA" to 17,
        "17+" to 17,
        "18" to 18,
        "18+" to 18,
        "18A" to 18,
        "R18" to 18,
        "R18+" to 18,
        "R-18" to 18,
        "FSK 18" to 18,
        "NC-17" to 18,
        "NC17" to 18,
        "X" to 18,
        "X18+" to 18,
        "XXX" to 18,
        "AO" to 18,
    )

    /** Returns an approximate minimum age for [certification], or null if unrecognized / unrated. */
    fun minimumAge(certification: String): Int? {
        val normalized = certification.trim().uppercase().replace(Regex("\\s+"), " ")
        if (normalized.isEmpty()) return null
        AGE_BY_CERTIFICATION[normalized]?.let { return it }
        val compact = normalized.replace(" ", "")
        return AGE_BY_CERTIFICATION[compact]
    }

    /** Fast pre-detail check on a candidate's TMDB genre IDs so blocked genres skip detail lookups. */
    fun allowsCandidate(title: Title, ageRange: ProfileAgeRange): Boolean =
        allowsGenres(title.genreIds, ageRange)

    /**
     * Full check after TMDB details are loaded, combining genre IDs and age certifications.
     * Prefers [preferredCountry]'s certification when recognized, otherwise uses the strictest
     * recognized certification across countries so mature titles are not let through by a looser
     * regional label.
     */
    fun allowsTitle(
        title: Title,
        ageRange: ProfileAgeRange,
        preferredCountry: String? = null,
    ): Boolean {
        val maxAge = ageRange.maxAge ?: return true
        val genres = title.genreIds + title.details?.genreIds.orEmpty()
        if (!allowsGenres(genres, ageRange)) return false

        val ages = title.details?.ages.orEmpty()
        val preferredAge = preferredCountry?.uppercase()?.let { ages[it] }?.let(::minimumAge)
        val resolvedAge = preferredAge ?: ages.values.mapNotNull(::minimumAge).maxOrNull()
        if (resolvedAge != null) return resolvedAge <= maxAge

        // When TMDB has no recognized age rating, keep kid profiles limited to explicit kid/family genres.
        return when (ageRange) {
            ProfileAgeRange.ALL,
            ProfileAgeRange.TEENS,
            -> true
            ProfileAgeRange.YOUNG_KIDS,
            ProfileAgeRange.OLDER_KIDS,
            -> genres.any { it in KID_FRIENDLY_GENRES }
        }
    }

    private fun allowsGenres(genres: Set<Int>, ageRange: ProfileAgeRange): Boolean = when (ageRange) {
        ProfileAgeRange.ALL,
        ProfileAgeRange.TEENS,
        -> true
        ProfileAgeRange.YOUNG_KIDS -> genres.none { it in YOUNG_KIDS_BLOCKED_GENRES }
        ProfileAgeRange.OLDER_KIDS -> genres.none { it in OLDER_KIDS_BLOCKED_GENRES }
    }
}
