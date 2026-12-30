package tv.tellypad.core

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** A single TV episode from TMDB (`last_episode_to_air` or `next_episode_to_air`). */
@Serializable
data class EpisodeInfo(
    val season: Int,
    val episode: Int,
    val name: String? = null,
    /** Normalized ISO date (`YYYY-MM-DD`). */
    val airDate: String,
) {
    /** Compact episode label such as `S2 E4`. */
    val code: String get() = "S$season E$episode"
}

/** A TV series the user follows so Tellypad can surface new and upcoming episodes on Home. */
@Serializable
data class FollowedSeries(
    /** TMDB ID, always of the form `tv/<id>`. */
    val tmdbId: String,
    val name: String,
    val art: String? = null,
    val packageName: String? = null,
    val serviceName: String? = null,
    val regionName: String? = null,
    val regionCountry: String? = null,
    val regionIcon: String? = null,
    val profileId: String? = null,
    val wikidataId: String? = null,
    val lastEpisode: EpisodeInfo? = null,
    val nextEpisode: EpisodeInfo? = null,
    /** UTC epoch millis when TMDB was last asked for this show's episode schedule. */
    val checkedAtMillis: Long = 0L,
) {
    val key: String get() = "follow:$tmdbId"
}

/** A surfaced new or upcoming episode for a followed series. */
data class FollowedUpdate(
    val series: FollowedSeries,
    val kind: Kind,
    val episode: EpisodeInfo,
) {
    enum class Kind { NEW, UPCOMING }

    val key: String get() = series.key
}

/** Pure-Kotlin rules for following TV series and surfacing new or upcoming episodes. */
object Following {
    /** Newly aired episodes stay surfaced for this many days after air date. */
    const val NEW_WINDOW_DAYS = 14L

    /** Upcoming episodes are surfaced up to this many days before air date. */
    const val UPCOMING_WINDOW_DAYS = 14L

    /** Minimum interval between background TMDB refreshes for a followed series. */
    const val REFRESH_INTERVAL_MILLIS = 6L * 60 * 60 * 1000L

    /** Whether [tmdbId] is a TMDB TV series ID that can be followed. */
    fun canFollow(tmdbId: String): Boolean = tmdbId.startsWith("tv/") && tmdbId.length > 3

    fun isFollowed(followed: List<FollowedSeries>, tmdbId: String): Boolean =
        followed.any { it.tmdbId == tmdbId }

    /** Adds [candidate] if not already followed, or removes it if already followed. */
    fun toggle(followed: List<FollowedSeries>, candidate: FollowedSeries): List<FollowedSeries> =
        if (isFollowed(followed, candidate.tmdbId)) {
            followed.filterNot { it.tmdbId == candidate.tmdbId }
        } else {
            followed + candidate
        }

    fun unfollow(followed: List<FollowedSeries>, tmdbId: String): List<FollowedSeries> =
        followed.filterNot { it.tmdbId == tmdbId }

    fun needsRefresh(series: FollowedSeries, nowMillis: Long): Boolean =
        series.checkedAtMillis <= 0L || (nowMillis - series.checkedAtMillis) >= REFRESH_INTERVAL_MILLIS

    /** Applies fresh TMDB [details] and optional best [option] to a [FollowedSeries]. */
    fun applyDetails(
        series: FollowedSeries,
        details: TitleDetails,
        option: WatchOption?,
        nowMillis: Long,
    ): FollowedSeries = series.copy(
        packageName = option?.packageName ?: series.packageName,
        serviceName = option?.serviceName ?: series.serviceName,
        regionName = option?.regionName ?: if (option != null) null else series.regionName,
        regionCountry = option?.country?.takeIf { option.regionName != null || option.profileId != null }
            ?: if (option != null) null else series.regionCountry,
        regionIcon = option?.regionIcon ?: if (option != null) null else series.regionIcon,
        profileId = option?.profileId ?: if (option != null) null else series.profileId,
        wikidataId = details.wikidataId ?: series.wikidataId,
        lastEpisode = details.lastEpisode ?: series.lastEpisode,
        nextEpisode = details.nextEpisode,
        checkedAtMillis = nowMillis,
    )

    /** Picks the best TV series in TMDB [results] whose name matches [title], or null if none. */
    fun matchShow(title: String, results: List<Title>): Title? =
        results.firstOrNull { canFollow(it.id) && Titles.sameName(it.name, title) }

    /**
     * Returns surfaced new and upcoming episodes as of [todayIso] (`YYYY-MM-DD`):
     * - [FollowedUpdate.Kind.NEW]: `lastEpisode` aired within the last [NEW_WINDOW_DAYS] days (or `nextEpisode` airs today), most recent first.
     * - [FollowedUpdate.Kind.UPCOMING]: `nextEpisode` airs within the next [UPCOMING_WINDOW_DAYS] days, soonest first.
     */
    fun updates(followed: List<FollowedSeries>, todayIso: String): List<FollowedUpdate> {
        val today = parseDate(todayIso) ?: return emptyList()
        val found = followed.mapNotNull { series -> classify(series, today) }
        val newOnes = found.filter { it.kind == FollowedUpdate.Kind.NEW }
            .sortedWith(compareByDescending<FollowedUpdate> { it.episode.airDate }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.series.name })
        val upcoming = found.filter { it.kind == FollowedUpdate.Kind.UPCOMING }
            .sortedWith(compareBy<FollowedUpdate> { it.episode.airDate }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.series.name })
        return newOnes + upcoming
    }

    private fun classify(series: FollowedSeries, today: LocalDate): FollowedUpdate? {
        val last = series.lastEpisode?.let { ep -> parseDate(ep.airDate)?.let { ep to it } }
        val next = series.nextEpisode?.let { ep -> parseDate(ep.airDate)?.let { ep to it } }
        val newCandidate = listOfNotNull(last, next)
            .filter { (_, date) -> ChronoUnit.DAYS.between(date, today) in 0..NEW_WINDOW_DAYS }
            .maxWithOrNull(compareBy<Pair<EpisodeInfo, LocalDate>> { it.second }.thenBy { it.first.season }.thenBy { it.first.episode })
        if (newCandidate != null) {
            return FollowedUpdate(series, FollowedUpdate.Kind.NEW, newCandidate.first)
        }
        if (next != null) {
            val daysUntil = ChronoUnit.DAYS.between(today, next.second)
            if (daysUntil in 1..UPCOMING_WINDOW_DAYS) {
                return FollowedUpdate(series, FollowedUpdate.Kind.UPCOMING, next.first)
            }
        }
        return null
    }

    private fun parseDate(iso: String): LocalDate? = try {
        LocalDate.parse(iso)
    } catch (e: DateTimeParseException) {
        TellypadLog.failure(e, "following: ignoring invalid episode air date")
        null
    }
}
