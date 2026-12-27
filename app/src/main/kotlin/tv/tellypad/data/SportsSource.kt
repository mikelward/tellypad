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
    /**
     * @param saved this league's games from last time, to keep for a later day that can't be loaded
     * @throws IOException if today's games can't be loaded.
     */
    suspend fun scoreboard(league: SportLeague, saved: List<SportEvent> = emptyList()): List<SportEvent>

    /**
     * Only the games on now or about now, for much less than [scoreboard] asks for.
     * @throws IOException if they can't be loaded.
     */
    suspend fun current(league: SportLeague): List<SportEvent>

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

    override suspend fun scoreboard(league: SportLeague, saved: List<SportEvent>): List<SportEvent> {
        if (league.sport == "cricket") {
            return runInterruptible(dispatcher) { cricketScoreboard(league, saved) }
        }
        return runInterruptible(dispatcher) {
            val byId = LinkedHashMap<String, SportEvent>()
            for (slug in slugs(league)) addWeek(league, slug, saved, byId)
            byId.values.toList()
        }
    }

    override suspend fun current(league: SportLeague): List<SportEvent> = runInterruptible(dispatcher) {
        val internationalFormat = Sports.internationalCricketFormat(league.id)
        if (internationalFormat != null) {
            Sports.parseScorepanel(league, fetchScorepanel(""), internationalFormat)
        } else {
            slugs(league).flatMap { Sports.parseScoreboard(league, fetch("$BASE/${league.sport}/$it/scoreboard")) }
        }
    }

    private fun slugs(league: SportLeague): List<String> =
        if (league.id == Sports.TENNIS_GRAND_SLAMS_LEAGUE_ID) listOf("atp", "wta") else listOf(league.slug)

    /**
     * Adds the games from yesterday to a week from now. ESPN takes a range of dates only for some
     * sports; for the rest, this asks for the current games and then each month or day it needs.
     */
    private fun addWeek(league: SportLeague, slug: String, saved: List<SportEvent>, out: MutableMap<String, SportEvent>) {
        val now = today()
        val start = now.minusDays(1)
        val end = now.plusDays(7)
        val baseUrl = "$BASE/${league.sport}/$slug/scoreboard"
        val ranged = if (league.sport in Sports.DATE_RANGE_SPORTS) fetchRange(league, baseUrl, start, end) else null
        val current = ranged ?: fetch(baseUrl)
        for (event in Sports.parseScoreboard(league, current)) out.putIfAbsent(event.id, event)
        if (ranged != null) return
        addSchedules(league, Sports.schedules(current, from = start, through = end), saved, out) { dateKey ->
            Sports.parseScoreboard(league, fetch("$baseUrl?dates=$dateKey&limit=100"))
                .filter { Sports.isWithin(it, from = start, through = end) }
        }
    }

    /** The games from [start] to [end], or null if ESPN no longer takes a range for this league. */
    private fun fetchRange(
        league: SportLeague,
        baseUrl: String,
        start: java.time.LocalDate,
        end: java.time.LocalDate,
    ): String? = try {
        fetch("$baseUrl?dates=${DATE_FORMAT.format(start)}-${DATE_FORMAT.format(end)}&limit=100")
    } catch (e: IOException) {
        if (e.message != "ESPN returned 400") throw e
        TellypadLog.failure(e, "sports: ESPN rejected date range for %s, asking by month or day", safe(league.id))
        null
    }

    override suspend fun teams(league: SportLeague): List<SportTeam> {
        if (Sports.internationalCricketFormat(league.id) != null) {
            return Sports.internationalCricketTeams(league.id)
        }
        if (league.id == Sports.TENNIS_GRAND_SLAMS_LEAGUE_ID) {
            return emptyList()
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

    private fun cricketScoreboard(league: SportLeague, saved: List<SportEvent>): List<SportEvent> {
        val now = today()
        val end = now.plusDays(7)
        val byId = LinkedHashMap<String, SportEvent>()
        val internationalFormat = Sports.internationalCricketFormat(league.id)
        if (internationalFormat != null) {
            for (event in Sports.parseScorepanel(league, fetchScorepanel(""), internationalFormat)) {
                byId.putIfAbsent(event.id, event)
            }
            addSchedules(league, (1L..7L).map { now.plusDays(it).toString() }, saved, byId) { dateKey ->
                Sports.parseScorepanel(league, fetchScorepanel(dateKey), internationalFormat)
            }
            return byId.values.toList()
        }
        fetchCricketSlugWithCalendar(league, league.slug, now, end, saved, byId)
        return byId.values.toList()
    }

    /**
     * Adds the games of each of [schedules], a day (`2026-12-28`) or month (`2026-12`). One that can't
     * be loaded keeps its [saved] upcoming games, so it neither holds back the current scores nor
     * drops games that were already showing.
     */
    private fun addSchedules(
        league: SportLeague,
        schedules: List<String>,
        saved: List<SportEvent>,
        out: MutableMap<String, SportEvent>,
        load: (dateKey: String) -> List<SportEvent>,
    ) {
        val failed = mutableListOf<String>()
        for (schedule in schedules) {
            try {
                for (event in load(schedule.replace("-", ""))) {
                    out.putIfAbsent(event.id, event.copy(scheduleDate = schedule))
                }
            } catch (e: IOException) {
                TellypadLog.failure(e, "sports: couldn't load a schedule for %s, keeping its saved games", safe(league.id))
                failed += schedule
            }
        }
        // Last, so a saved game never replaces one that another schedule just loaded.
        for (event in Sports.savedGamesFor(saved, failed)) out.putIfAbsent(event.id, event)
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
        saved: List<SportEvent>,
        out: MutableMap<String, SportEvent>,
    ) {
        val baseUrl = "$BASE/cricket/$slug/scoreboard"
        val initialBody = fetch(baseUrl)
        for (event in Sports.parseScoreboard(league, initialBody)) {
            out.putIfAbsent(event.id, event)
        }
        val dates = Sports.upcomingCalendarDates(initialBody, after = now, through = end)
        addSchedules(league, dates.map { it.toString() }, saved, out) { dateKey ->
            Sports.parseScoreboard(league, fetch("$baseUrl?dates=$dateKey"))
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
        // A month of a league with long play-by-play, such as the NRL, is about 1.5 MB.
        private const val MAX_BYTES = 3_000_000
        private const val SCOREPANEL_CACHE_MILLIS = 60_000L
        private val DATE_FORMAT = java.time.format.DateTimeFormatter.BASIC_ISO_DATE
    }
}
