package tv.tellypad.data

import android.net.Uri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import tv.tellypad.core.OmdbRatings
import tv.tellypad.core.TellypadLog
import tv.tellypad.core.TvMaze
import tv.tellypad.core.TvMazeEpisodes
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Looks up missing TV episode air dates from a secondary source using only a show's IMDb ID. */
interface EpisodeFallbackSource {
    /** Returns previous/next episodes for [imdbId], or null when not found or unreachable. */
    suspend fun episodes(imdbId: String): TvMazeEpisodes?
}

/**
 * Keyless TVmaze API v1 client (`https://api.tvmaze.com/`), licensed under CC BY-SA 4.0.
 * Called only during background followed-show refreshes when TMDB is missing `lastEpisode` or
 * `nextEpisode` and TMDB already knows the show's IMDb ID.
 */
open class TvMazeSource(
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : EpisodeFallbackSource {
    data class HttpAnswer(val code: Int, val body: String, val location: String? = null)

    override suspend fun episodes(imdbId: String): TvMazeEpisodes? {
        if (!OmdbRatings.isValidImdbId(imdbId)) return null
        val lookupUrl = Uri.parse(BASE).buildUpon()
            .appendPath("lookup")
            .appendPath("shows")
            .appendQueryParameter("imdb", imdbId)
            .build()
            .toString()
        val showId = try {
            val answer = withContext(io) { fetch(lookupUrl) }
            when (answer.code) {
                301, 302, 303, 307, 308 -> TvMaze.parseShowIdFromRedirect(answer.location)
                200 -> TvMaze.parseShowIdFromBody(answer.body)
                404 -> null
                429 -> {
                    TellypadLog.warning("tvmaze: rate limited on lookup")
                    null
                }
                else -> {
                    TellypadLog.warning("tvmaze: lookup returned HTTP %d", answer.code)
                    null
                }
            }
        } catch (e: IOException) {
            TellypadLog.failure(e, "tvmaze: lookup failed")
            return null
        } catch (e: SerializationException) {
            // Its message quotes the answer, so pass a sanitized exception to failure().
            TellypadLog.failure(IOException("TVmaze lookup wasn't readable: ${e.javaClass.simpleName}"), "tvmaze: lookup returned unreadable JSON")
            return null
        } ?: return null

        val showUrl = "$BASE/shows/$showId?embed[]=previousepisode&embed[]=nextepisode"
        return try {
            val answer = withContext(io) { fetch(showUrl) }
            when (answer.code) {
                200 -> TvMaze.parseEpisodes(answer.body).takeUnless { it.isEmpty }
                404 -> null
                429 -> {
                    TellypadLog.warning("tvmaze: rate limited on show episodes")
                    null
                }
                else -> {
                    TellypadLog.warning("tvmaze: show episodes returned HTTP %d", answer.code)
                    null
                }
            }
        } catch (e: IOException) {
            TellypadLog.failure(e, "tvmaze: show episodes failed")
            null
        } catch (e: SerializationException) {
            // Its message quotes the answer, so pass a sanitized exception to failure().
            TellypadLog.failure(IOException("TVmaze show wasn't readable: ${e.javaClass.simpleName}"), "tvmaze: show episodes returned unreadable JSON")
            null
        }
    }

    protected open fun fetch(url: String): HttpAnswer {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            val code = connection.responseCode
            val location = connection.getHeaderField("Location")
            val body = if (code == 200) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                ""
            }
            return HttpAnswer(code, body, location)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val BASE = "https://api.tvmaze.com"
        private const val TIMEOUT_MS = 6_000
        private const val USER_AGENT = "Tellypad"
    }
}
