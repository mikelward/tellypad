package tv.tellypad.core

import kotlinx.serialization.Serializable

/**
 * Something followed, as it goes to the user's other TVs: only what says which it is. Episode dates,
 * uploads, games, and which app and region it opens in are looked up by each TV for itself.
 */
@Serializable
data class SyncedFollow(
    val kind: Kind,
    /** A TMDB series ID, a YouTube channel ID, or an ESPN league ID. */
    val id: String,
    val name: String,
    val art: String? = null,
    /** For a team, within league [id]. */
    val teamId: String? = null,
    val teamName: String? = null,
) {
    enum class Kind { SERIES, YOUTUBE_CHANNEL, SPORT }

    val key: String get() = when (kind) {
        Kind.SERIES -> FollowedSeries(id, name).key
        Kind.YOUTUBE_CHANNEL -> FollowedYouTubeChannel(id, name).key
        Kind.SPORT -> FollowedSport(id, name, teamId, teamName).key
    }
}

/** What's followed on a TV. */
data class Follows(
    val series: List<FollowedSeries> = emptyList(),
    val youTubeChannels: List<FollowedYouTubeChannel> = emptyList(),
    val sports: List<FollowedSport> = emptyList(),
) {
    fun toSynced(): Map<String, SyncedFollow> =
        (
            series.map { SyncedFollow(SyncedFollow.Kind.SERIES, it.tmdbId, it.name, art = it.art) } +
                youTubeChannels.map { SyncedFollow(SyncedFollow.Kind.YOUTUBE_CHANNEL, it.channelId, it.name) } +
                sports.map { SyncedFollow(SyncedFollow.Kind.SPORT, it.leagueId, it.leagueName, teamId = it.teamId, teamName = it.teamName) }
            ).associateBy { it.key }

    /** Follows exactly what's in [synced], keeping what this TV already looked up and its order. */
    fun matching(synced: Map<String, SyncedFollow>): Follows {
        fun <T> match(current: List<T>, kind: SyncedFollow.Kind, key: (T) -> String, from: (SyncedFollow) -> T): List<T> {
            val known = current.mapTo(HashSet(), key)
            return current.filter { key(it) in synced } +
                synced.values.filter { it.kind == kind && it.key !in known }.map(from)
        }
        return Follows(
            series = match(
                series.distinctBy { it.key },
                SyncedFollow.Kind.SERIES,
                { it.key },
                { FollowedSeries(it.id, it.name, art = it.art) },
            ),
            youTubeChannels = match(
                youTubeChannels.distinctBy { it.key },
                SyncedFollow.Kind.YOUTUBE_CHANNEL,
                { it.key },
                { FollowedYouTubeChannel(it.id, it.name) },
            ),
            sports = match(
                sports.distinctBy { it.key },
                SyncedFollow.Kind.SPORT,
                { it.key },
                { FollowedSport(it.id, it.name, it.teamId, it.teamName) },
            ),
        )
    }
}
