package tv.tellypad.data

import com.mikelward.androidlog.safe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import tv.tellypad.core.SportEvent
import tv.tellypad.core.SportLeague
import tv.tellypad.core.SportTeam
import tv.tellypad.core.Sports
import tv.tellypad.core.TellypadLog
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Fetches live/upcoming sports schedules and team lists. */
interface SportsSource {
    /** @throws IOException if the source can't be reached. */
    suspend fun scoreboard(league: SportLeague): List<SportEvent>

    /** @throws IOException if the source can't be reached. */
    suspend fun teams(league: SportLeague): List<SportTeam>
}

/**
 * Unofficial ESPN public JSON endpoints (`site.api.espn.com`), used only when the user follows a
 * league or team or browses teams in Tellypad settings.
 */
open class EspnSportsSource(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val today: () -> java.time.LocalDate = { java.time.LocalDate.now(java.time.ZoneOffset.UTC) },
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : SportsSource {
    private val scorepanelCache = HashMap<String, Pair<Long, String>>()

    override suspend fun scoreboard(league: SportLeague): List<SportEvent> {
        if (league.sport == "cricket") {
            return runInterruptible(dispatcher) { cricketScoreboard(league) }
        }
        val now = today()
        val start = now.minusDays(1)
        val end = now.plusDays(7)
        val range = "${DATE_FORMAT.format(start)}-${DATE_FORMAT.format(end)}"
        val rangedUrl = "$BASE/${league.sport}/${league.slug}/scoreboard?dates=$range&limit=100"
        val body = runInterruptible(dispatcher) {
            try {
                fetch(rangedUrl)
            } catch (e: IOException) {
                if (e.message == "ESPN returned 400") {
                    TellypadLog.failure(e, "sports: ESPN rejected date range for %s, falling back", safe(league.id))
                    fetch("$BASE/${league.sport}/${league.slug}/scoreboard")
                } else {
                    throw e
                }
            }
        }
        return Sports.parseScoreboard(league, body)
    }

    override suspend fun teams(league: SportLeague): List<SportTeam> {
        if (Sports.internationalCricketFormat(league.id) != null) {
            return Sports.internationalCricketTeams(league.id)
        }
        if (league.sport == "cricket") {
            val url = "$STANDINGS_BASE/cricket/${league.slug}/standings"
            val body = runInterruptible(dispatcher) { fetch(url) }
            return Sports.parseStandingsTeams(league, body)
        }
        val url = "$BASE/${league.sport}/${league.slug}/teams?limit=100"
        val body = runInterruptible(dispatcher) { fetch(url) }
        return Sports.parseTeams(league, body)
    }

    private fun cricketScoreboard(league: SportLeague): List<SportEvent> {
        val now = today()
        val end = now.plusDays(7)
        val byId = LinkedHashMap<String, SportEvent>()
        val internationalFormat = Sports.internationalCricketFormat(league.id)
        if (internationalFormat != null) {
            for (offset in 0L..7L) {
                val date = now.plusDays(offset)
                val dateKey = if (offset == 0L) "" else DATE_FORMAT.format(date)
                val body = fetchScorepanel(dateKey)
                for (event in Sports.parseScorepanel(league, body, internationalFormat)) {
                    byId.putIfAbsent(event.id, event)
                }
            }
            return byId.values.toList()
        }
        fetchCricketSlugWithCalendar(league, league.slug, now, end, byId)
        return byId.values.toList()
    }

    private fun fetchScorepanel(dateKey: String): String {
        val now = nowMillis()
        synchronized(scorepanelCache) {
            scorepanelCache.entries.removeIf { now - it.value.first >= SCOREPANEL_CACHE_MILLIS }
            scorepanelCache[dateKey]?.let { return it.second }
        }
        val url = if (dateKey.isEmpty()) "$BASE/cricket/scorepanel" else "$BASE/cricket/scorepanel?dates=$dateKey"
        val body = fetch(url)
        synchronized(scorepanelCache) {
            scorepanelCache.entries.removeIf { now - it.value.first >= SCOREPANEL_CACHE_MILLIS }
            scorepanelCache[dateKey] = now to body
        }
        return body
    }

    private fun fetchCricketSlugWithCalendar(
        league: SportLeague,
        slug: String,
        now: java.time.LocalDate,
        end: java.time.LocalDate,
        out: MutableMap<String, SportEvent>,
    ) {
        val baseUrl = "$BASE/cricket/$slug/scoreboard"
        val initialBody = fetch(baseUrl)
        for (event in Sports.parseScoreboard(league, initialBody)) {
            out.putIfAbsent(event.id, event)
        }
        for (date in Sports.upcomingCalendarDates(initialBody, after = now, through = end)) {
            val datedUrl = "$baseUrl?dates=${DATE_FORMAT.format(date)}"
            val body = fetch(datedUrl)
            for (event in Sports.parseScoreboard(league, body)) {
                out.putIfAbsent(event.id, event)
            }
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
                TellypadLog.warning("sports: ESPN returned HTTP %s", safe(code))
                throw IOException("ESPN returned $code")
            }
            connection.inputStream.use { it.readUpTo(MAX_BYTES).decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val BASE = "https://site.api.espn.com/apis/site/v2/sports"
        private const val STANDINGS_BASE = "https://site.api.espn.com/apis/v2/sports"
        private const val MAX_BYTES = 1_500_000
        private const val SCOREPANEL_CACHE_MILLIS = 60_000L
        private val DATE_FORMAT = java.time.format.DateTimeFormatter.BASIC_ISO_DATE
    }
}
