package tv.tellypad

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import tv.tellypad.core.FollowedSeries
import tv.tellypad.core.Following
import tv.tellypad.core.TellypadLog
import tv.tellypad.data.TmdbSource
import java.io.IOException

/**
 * Follows the TV series called [title], looked up in TMDB, and returns what to say about it. [packageName] is
 * the app it was watched in, if there is one. Null if there's no TMDB key.
 */
internal suspend fun TellypadApp.followShow(title: String, art: String?, packageName: String?): String? {
    val saved = home.state.first()
    val originProfileId = saved.activeProfileId
    val key = saved.usableKey ?: return null
    val source = titles.value ?: TmdbSource(key)
    val match = try {
        withContext(Dispatchers.IO) { Following.matchShow(title, source.search(title)) }
    } catch (e: IOException) {
        TellypadLog.failure(e, "following: couldn't look up a show")
        return getString(R.string.could_not_open, title)
    } ?: return getString(R.string.no_tv_series_found, title)
    val latest = home.state.first()
    if (latest.activeProfileId != originProfileId) return null
    if (Following.isFollowed(latest.followedSeries, match.id)) return getString(R.string.already_following_show, match.name)
    val series = FollowedSeries(tmdbId = match.id, name = match.name, art = match.art ?: art, packageName = packageName)
    home.toggleFollow(series, source, watchable.firstOrNull(), episodeFallback)
    return getString(R.string.following_show, match.name)
}
