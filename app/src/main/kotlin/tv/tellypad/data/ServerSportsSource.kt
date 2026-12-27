package tv.tellypad.data

import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import tv.tellypad.core.GermanFootball
import tv.tellypad.core.SportEvent
import tv.tellypad.core.SportLeague
import tv.tellypad.core.SportTeam
import tv.tellypad.core.TellypadLog
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Bundesliga games from Tellypad's own server at [address] (`server/`), and every other league from [others]. */
open class ServerSportsSource(
    private val address: String,
    private val others: SportsSource,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : SportsSource {
    override suspend fun scoreboard(league: SportLeague, saved: List<SportEvent>): List<SportEvent> =
        if (isOurs(league)) load { GermanFootball.games(league, it, nowMillis()) } else others.scoreboard(league, saved)

    override suspend fun current(league: SportLeague): List<SportEvent> =
        if (isOurs(league)) load { GermanFootball.games(league, it, nowMillis()) } else others.current(league)

    override suspend fun teams(league: SportLeague): List<SportTeam> =
        if (isOurs(league)) load { GermanFootball.teams(league, it) } else others.teams(league)

    private fun isOurs(league: SportLeague) = league.id == GermanFootball.LEAGUE_ID

    private suspend fun <T> load(parse: (String) -> T): T = runInterruptible(dispatcher) {
        val body = fetch("$address/v1/football/ger.1")
        try {
            parse(body)
        } catch (e: IllegalArgumentException) {
            throw IOException("Tellypad's server gave an unreadable answer", e)
        }
    }

    /** Separate so tests can substitute responses without talking to the network. */
    protected open fun fetch(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        connection.setRequestProperty("Accept", "application/json")
        return try {
            val code = connection.responseCode
            if (code !in 200..299) {
                TellypadLog.warning("sports: Tellypad's server returned HTTP %s", safe(code))
                throw IOException("Tellypad's server returned $code")
            }
            connection.inputStream.use { it.readUpTo(MAX_BYTES).decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_BYTES = 200_000
    }
}
