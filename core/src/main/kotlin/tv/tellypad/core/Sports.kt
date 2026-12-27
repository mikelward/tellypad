package tv.tellypad.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/** A supported sports league backed by ESPN's public scoreboard and teams endpoints. */
data class SportLeague(
    /** Stable league key (`<sport>/<slug>`), e.g. `soccer/eng.1`. */
    val id: String,
    val sport: String,
    val slug: String,
    val name: String,
    /** Display group in Tellypad settings (e.g. "Football", "Cricket", "Tennis"). */
    val category: String = "",
    /** What a game's card calls it, when [name] is worded for a list of leagues. */
    val gameLabel: String = name,
    /** Whether its games are usually written with the visiting team first, as in American leagues. */
    val visitorFirst: Boolean = false,
)

/** A sport category grouping related [SportLeague] entries in Settings. */
data class SportCategory(
    val name: String,
    val leagues: List<SportLeague>,
)

/** A team within a [SportLeague], fetched from ESPN's teams endpoint. */
data class SportTeam(
    val id: String,
    val leagueId: String,
    val name: String,
    val abbreviation: String = "",
)

/** A sports league or team followed by the user (stays on the TV). */
@Serializable
data class FollowedSport(
    val leagueId: String,
    val leagueName: String,
    /** Null when following the entire league; otherwise the ESPN team ID. */
    val teamId: String? = null,
    val teamName: String? = null,
) {
    val key: String get() = if (teamId == null) "league:$leagueId" else "team:$leagueId:$teamId"
    val label: String get() = teamName ?: leagueName
}

/**
 * A live, upcoming, or finished game from ESPN's scoreboard endpoint. It leaves out the score, so
 * nothing can spoil it.
 */
@Serializable
data class SportEvent(
    val id: String,
    val leagueId: String,
    val leagueName: String,
    val name: String,
    val shortName: String = name,
    val homeTeamId: String? = null,
    val homeTeamName: String? = null,
    val awayTeamId: String? = null,
    val awayTeamName: String? = null,
    val startMillis: Long,
    /** Scheduled end timestamp when provided by ESPN (e.g. multi-day Test matches). */
    val endMillis: Long? = null,
    val state: State,
    val broadcasts: List<String> = emptyList(),
    /** Addresses of each team's badge and the competition's logo, best for a dark background first. */
    val homeLogos: List<String> = emptyList(),
    val awayLogos: List<String> = emptyList(),
    val leagueLogos: List<String> = emptyList(),
    /**
     * The day (`2026-12-28`) or month (`2026-12`) of the ESPN schedule this came from, where each is a
     * request of its own. It can differ from the start's date in UTC.
     */
    val scheduleDate: String? = null,
    /** Set while a cricket match has stopped for the day. ESPN still has it as [State.LIVE]. */
    val stumps: Stumps? = null,
    /** At half time, which ESPN also has as [State.LIVE]. */
    val halfTime: Boolean = false,
    /** Postponed, canceled or abandoned, which ESPN also has as [State.FINAL]. */
    val calledOff: Boolean = false,
    /** When ESPN last had this one, where that's known better than from its league's last full refresh. */
    val checkedAtMillis: Long = 0L,
) {
    /** Being played now, rather than waiting for the next day's play. */
    val isLive: Boolean get() = state == State.LIVE && stumps == null

    /** Whether this sport's games end at "full time". */
    val endsAtFullTime: Boolean get() = leagueId.substringBefore('/') in FULL_TIME_SPORTS

    /** This game, as far along as [latest] has it. */
    internal fun updatedFrom(latest: SportEvent): SportEvent = copy(
        startMillis = latest.startMillis,
        state = latest.state,
        stumps = latest.stumps,
        halfTime = latest.halfTime,
        calledOff = latest.calledOff,
        checkedAtMillis = latest.checkedAtMillis,
    )

    /** The end of a day's play, and which [day] it was if known. */
    @Serializable
    data class Stumps(val day: Int? = null)

    @Serializable
    enum class State { LIVE, UPCOMING, FINAL }

    private companion object {
        val FULL_TIME_SPORTS = setOf("soccer", "rugby", "rugby-league", "australian-football")
    }
}

/** A live or upcoming game surfaced on Home's Following row. */
data class FollowedGame(
    val event: SportEvent,
    /** First matching [FollowedSport] entry, used for Hold OK → Unfollow. */
    val followed: FollowedSport,
    /** Matching on-TV live channel from the TV's EPG, preferred when present. */
    val liveChannel: LiveChannel? = null,
    /** Best streaming app (and optional Tellyport region) when not matched on a live channel. */
    val watchOption: WatchOption? = null,
    /** All league IDs that produced this deduplicated card (e.g. Grand Slams + ATP). */
    val coveredLeagueIds: Set<String> = setOf(event.leagueId),
) {
    val key: String get() = "game:${event.leagueId}:${event.id}"
}

/** Pure-Kotlin sports schedule parsing, broadcaster-to-app mapping, and local EPG matching. */
object Sports {
    /**
     * Sports whose scoreboards take a range of dates. ESPN rejects one for the team sports
     * (checked 2026-12-26).
     */
    val DATE_RANGE_SPORTS = setOf("tennis", "racing", "golf", "mma")

    /** Upcoming games are surfaced up to 7 days before kickoff. */
    const val UPCOMING_WINDOW_MILLIS = 7L * 24 * 60 * 60 * 1000L

    /** Minimum interval between background ESPN scoreboard refreshes. */
    const val REFRESH_INTERVAL_MILLIS = 15L * 60 * 1000L

    /** Minimum interval between checks of a league with a followed game on. */
    const val GAME_CHECK_INTERVAL_MILLIS = 2L * 60 * 1000L

    /** Cached LIVE events older than this past kickoff are suppressed so finished games aren't shown live. */
    const val MAX_LIVE_AGE_MILLIS = 4L * 60 * 60 * 1000L

    /** Longer live window for five-set tennis matches, UFC fight cards, and motorsport races without an endDate. */
    const val MAX_LONG_EVENT_LIVE_AGE_MILLIS = 8L * 60 * 60 * 1000L

    /** Maximum tennis matches surfaced per tournament so early rounds don't flood Home's Following row. */
    const val MAX_TENNIS_MATCHES_PER_TOURNAMENT = 4

    /** Games fetched longer ago than this aren't called live, or stopped for the day, until they're checked. */
    const val MAX_LIVE_STALE_MILLIS = 60L * 60 * 1000L

    /** Half time seen longer ago than this may well be over, so the game is only called live. */
    const val MAX_HALF_TIME_STALE_MILLIS = 5L * 60 * 1000L

    /** Virtual league key aggregating international Test matches (men's and women's). */
    const val INTERNATIONAL_TESTS_LEAGUE_ID = "cricket/test"

    /** Virtual league key aggregating One-Day Internationals (men's and women's). */
    const val INTERNATIONAL_ODIS_LEAGUE_ID = "cricket/odi"

    /** Virtual league key aggregating Twenty20 Internationals (men's and women's). */
    const val INTERNATIONAL_T20IS_LEAGUE_ID = "cricket/t20i"

    /** Virtual league key aggregating the four tennis Grand Slams across ATP and WTA. */
    const val TENNIS_GRAND_SLAMS_LEAGUE_ID = "tennis/grand-slams"

    enum class InternationalCricketFormat { TEST, ODI, T20I }

    fun internationalCricketFormat(leagueId: String): InternationalCricketFormat? = when (leagueId) {
        INTERNATIONAL_TESTS_LEAGUE_ID -> InternationalCricketFormat.TEST
        INTERNATIONAL_ODIS_LEAGUE_ID -> InternationalCricketFormat.ODI
        INTERNATIONAL_T20IS_LEAGUE_ID -> InternationalCricketFormat.T20I
        else -> null
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** Curated leagues covering UK, AU, and US viewers, grouped by sport category. */
    val leagues: List<SportLeague> = listOf(
        // Football
        SportLeague("soccer/eng.1", "soccer", "eng.1", "Premier League", "Football"),
        SportLeague("soccer/uefa.champions", "soccer", "uefa.champions", "Champions League", "Football"),
        SportLeague("soccer/uefa.europa", "soccer", "uefa.europa", "Europa League", "Football"),
        SportLeague("soccer/eng.fa", "soccer", "eng.fa", "FA Cup", "Football"),
        SportLeague("soccer/eng.2", "soccer", "eng.2", "EFL Championship", "Football"),
        SportLeague("soccer/eng.w.1", "soccer", "eng.w.1", "WSL", "Football"),
        SportLeague("soccer/sco.1", "soccer", "sco.1", "Scottish Premiership", "Football"),
        SportLeague("soccer/aus.1", "soccer", "aus.1", "A-League", "Football"),
        SportLeague("soccer/fifa.world", "soccer", "fifa.world", "FIFA World Cup", "Football"),
        SportLeague("soccer/esp.1", "soccer", "esp.1", "La Liga", "Football"),
        SportLeague("soccer/ita.1", "soccer", "ita.1", "Serie A", "Football"),
        SportLeague("soccer/ger.1", "soccer", "ger.1", "Bundesliga", "Football"),
        SportLeague("soccer/fra.1", "soccer", "fra.1", "Ligue 1", "Football"),
        SportLeague("soccer/usa.1", "soccer", "usa.1", "MLS", "Football", visitorFirst = true),
        // Cricket
        SportLeague(INTERNATIONAL_TESTS_LEAGUE_ID, "cricket", "test", "International Test matches", "Cricket", gameLabel = "Test cricket"),
        SportLeague(INTERNATIONAL_ODIS_LEAGUE_ID, "cricket", "odi", "International ODIs", "Cricket", gameLabel = "One-day cricket"),
        SportLeague(INTERNATIONAL_T20IS_LEAGUE_ID, "cricket", "t20i", "International T20s", "Cricket", gameLabel = "T20 cricket"),
        SportLeague("cricket/8048", "cricket", "8048", "IPL", "Cricket"),
        SportLeague("cricket/8044", "cricket", "8044", "Big Bash League", "Cricket"),
        SportLeague("cricket/19601", "cricket", "19601", "The Hundred", "Cricket"),
        SportLeague("cricket/8053", "cricket", "8053", "Vitality Blast", "Cricket"),
        SportLeague("cricket/8052", "cricket", "8052", "County Championship", "Cricket"),
        SportLeague("cricket/8679", "cricket", "8679", "PSL", "Cricket"),
        SportLeague("cricket/8623", "cricket", "8623", "CPL", "Cricket"),
        SportLeague("cricket/8654", "cricket", "8654", "Super Smash", "Cricket"),
        // Tennis
        SportLeague(TENNIS_GRAND_SLAMS_LEAGUE_ID, "tennis", "grand-slams", "Grand Slams", "Tennis"),
        SportLeague("tennis/atp", "tennis", "atp", "ATP", "Tennis"),
        SportLeague("tennis/wta", "tennis", "wta", "WTA", "Tennis"),
        // Motorsport
        SportLeague("racing/f1", "racing", "f1", "Formula 1", "Motorsport"),
        SportLeague("racing/irl", "racing", "irl", "IndyCar Series", "Motorsport"),
        SportLeague("racing/nascar-premier", "racing", "nascar-premier", "NASCAR Cup Series", "Motorsport"),
        // Rugby
        SportLeague("rugby-league/3", "rugby-league", "3", "NRL", "Rugby"),
        SportLeague("rugby/180659", "rugby", "180659", "Six Nations", "Rugby"),
        SportLeague("rugby/289234", "rugby", "289234", "International Test Rugby", "Rugby", gameLabel = "Test rugby"),
        SportLeague("rugby/267979", "rugby", "267979", "Premiership Rugby", "Rugby"),
        SportLeague("rugby/242041", "rugby", "242041", "Super Rugby Pacific", "Rugby"),
        // Australian rules
        SportLeague("australian-football/afl", "australian-football", "afl", "AFL", "Australian rules"),
        // Golf
        SportLeague("golf/pga", "golf", "pga", "PGA Tour", "Golf"),
        SportLeague("golf/eur", "golf", "eur", "DP World Tour", "Golf"),
        SportLeague("golf/lpga", "golf", "lpga", "LPGA", "Golf"),
        // Basketball
        SportLeague("basketball/nba", "basketball", "nba", "NBA", "Basketball", visitorFirst = true),
        SportLeague("basketball/wnba", "basketball", "wnba", "WNBA", "Basketball", visitorFirst = true),
        // American football
        SportLeague("football/nfl", "football", "nfl", "NFL", "American football", visitorFirst = true),
        // Baseball
        SportLeague("baseball/mlb", "baseball", "mlb", "MLB", "Baseball", visitorFirst = true),
        // Ice hockey
        SportLeague("hockey/nhl", "hockey", "nhl", "NHL", "Ice hockey", visitorFirst = true),
        // MMA
        SportLeague("mma/ufc", "mma", "ufc", "UFC", "MMA"),
    )

    /** Leagues grouped by sport in display order for Settings. */
    val categories: List<SportCategory> = leagues
        .groupBy { it.category }
        .map { (name, items) -> SportCategory(name, items) }

    private val iccFullMembers: List<Triple<String, String, String>> = listOf(
        Triple("40", "Afghanistan", "AFG"),
        Triple("2", "Australia", "AUS"),
        Triple("25", "Bangladesh", "BAN"),
        Triple("1", "England", "ENG"),
        Triple("6", "India", "IND"),
        Triple("29", "Ireland", "IRE"),
        Triple("5", "New Zealand", "NZ"),
        Triple("7", "Pakistan", "PAK"),
        Triple("3", "South Africa", "SA"),
        Triple("8", "Sri Lanka", "SL"),
        Triple("4", "West Indies", "WI"),
        Triple("9", "Zimbabwe", "ZIM"),
    )

    /** ICC Full Member nations with their ESPN team IDs for an international cricket league. */
    fun internationalCricketTeams(leagueId: String): List<SportTeam> =
        iccFullMembers.map { (id, name, abbr) -> SportTeam(id, leagueId, name, abbr) }

    private val leagueById = leagues.associateBy { it.id }

    fun league(id: String): SportLeague? = leagueById[id]

    fun isFollowed(followed: List<FollowedSport>, key: String): Boolean =
        followed.any { it.key == key }

    fun toggle(followed: List<FollowedSport>, candidate: FollowedSport): List<FollowedSport> =
        if (isFollowed(followed, candidate.key)) {
            followed.filterNot { it.key == candidate.key }
        } else {
            followed + candidate
        }

    fun unfollow(followed: List<FollowedSport>, key: String): List<FollowedSport> =
        followed.filterNot { it.key == key }

    fun needsRefresh(checkedAtMillis: Long, nowMillis: Long): Boolean =
        checkedAtMillis <= 0L || (nowMillis - checkedAtMillis) >= REFRESH_INTERVAL_MILLIS

    /** Whether a [followed] game in [events] is being played, or should have started, so could change soon. */
    fun hasGameOn(leagueId: String, followed: List<FollowedSport>, events: List<SportEvent>, nowMillis: Long): Boolean =
        events.any { event ->
            event.leagueId == leagueId &&
                (event.isLive || event.state == SportEvent.State.UPCOMING && nowMillis - event.startMillis in 0..MAX_LIVE_AGE_MILLIS) &&
                matchFollowed(followed, event) != null
        }

    /** [events], as far along as [latest] has them. Adds and removes none. */
    fun updateEvents(events: List<SportEvent>, latest: List<SportEvent>): List<SportEvent> {
        val byId = latest.associateBy { it.leagueId to it.id }
        return events.map { event -> byId[event.leagueId to event.id]?.let(event::updatedFrom) ?: event }
    }

    /**
     * [games], as far along as [latest] has them, and when that was. They keep their places, and what
     * opens them. One that [latest] leaves out stays as it was last known; [asKnown] says what to show.
     */
    fun updateGames(
        games: List<FollowedGame>,
        latest: List<SportEvent>,
        checkedAtByLeague: Map<String, Long>,
    ): List<FollowedGame> {
        val checked = latest.map { it.checkedBy(checkedAtByLeague[it.leagueId]) }
        return games.zip(updateEvents(games.map { it.event }, checked)) { game, event -> game.copy(event = event) }
    }

    /** What's still likely of [games]: live once half time may be over, then just the start time. */
    fun asKnown(games: List<FollowedGame>, nowMillis: Long): List<FollowedGame> =
        games.map { it.copy(event = asKnown(it.event, nowMillis)) }

    private fun SportEvent.checkedBy(leagueCheckedAtMillis: Long?): SportEvent =
        copy(checkedAtMillis = maxOf(leagueCheckedAtMillis ?: 0L, checkedAtMillis))

    private fun asKnown(event: SportEvent, nowMillis: Long): SportEvent {
        // When it was checked is dropped, so a check that finds nothing new changes nothing on Home.
        val known = event.copy(checkedAtMillis = 0L)
        if (event.state != SportEvent.State.LIVE) return known
        if (GermanFootball.lostTouch(event, nowMillis)) return known.copy(state = SportEvent.State.UPCOMING)
        if (event.checkedAtMillis == 0L) return known
        val age = nowMillis - event.checkedAtMillis
        return when {
            age > MAX_LIVE_STALE_MILLIS -> known.copy(state = SportEvent.State.UPCOMING, stumps = null, halfTime = false)
            age > MAX_HALF_TIME_STALE_MILLIS -> known.copy(halfTime = false)
            else -> known
        }
    }

    /** Parses ESPN `site.api.espn.com/apis/site/v2/sports/{sport}/{slug}/scoreboard` JSON. */
    fun parseScoreboard(league: SportLeague, body: String): List<SportEvent> {
        val root = parseObject(body, "sports: couldn't parse scoreboard") ?: return emptyList()
        val events = (root["events"] as? JsonArray) ?: return emptyList()
        val logos = leagueLogos(league, (root["leagues"] as? JsonArray)?.firstOrNull() as? JsonObject)
        if (league.sport == "tennis") {
            return events.flatMap { element ->
                val obj = element as? JsonObject ?: return@flatMap emptyList()
                parseTennisTournament(league, obj, logos)
            }
        }
        return events.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            parseEvent(league, obj, logos)
        }
    }

    /**
     * Parses ESPN `site.api.espn.com/apis/site/v2/sports/cricket/scorepanel` JSON.
     * When [internationalFormat] is non-null, only international matches (men's and women's) of
     * that format are kept, excluding domestic competitions.
     */
    fun parseScorepanel(
        league: SportLeague,
        body: String,
        internationalFormat: InternationalCricketFormat? = null,
    ): List<SportEvent> {
        val root = parseObject(body, "sports: couldn't parse scorepanel") ?: return emptyList()
        val scores = (root["scores"] as? JsonArray) ?: return emptyList()
        val result = mutableListOf<SportEvent>()
        val seen = HashSet<String>()
        for (score in scores) {
            val events = (score as? JsonObject)?.get("events") as? JsonArray ?: continue
            val logos = leagueLogos(league, (score["leagues"] as? JsonArray)?.firstOrNull() as? JsonObject)
            for (element in events) {
                val obj = element as? JsonObject ?: continue
                if (internationalFormat != null && !matchesInternationalFormat(obj, internationalFormat)) continue
                val parsed = parseEvent(league, obj, logos) ?: continue
                if (seen.add(parsed.id)) result += parsed
            }
        }
        return result
    }

    /** Extracts distinct `YYYY-MM-DD` dates from `leagues[].calendar` in an ESPN scoreboard response. */
    fun parseCalendarDates(body: String): List<String> {
        val root = parseObject(body, "sports: couldn't parse calendar") ?: return emptyList()
        val leaguesArr = (root["leagues"] as? JsonArray) ?: return emptyList()
        val dates = linkedSetOf<String>()
        for (entry in leaguesArr) {
            val calendar = (entry as? JsonObject)?.get("calendar") as? JsonArray ?: continue
            for (item in calendar) {
                val raw = (item as? JsonPrimitive)?.contentOrNull ?: continue
                if (raw.length >= 10 && raw[4] == '-' && raw[7] == '-') {
                    dates += raw.substring(0, 10)
                }
            }
        }
        return dates.toList()
    }

    /**
     * Parses `leagues[].calendar` from an ESPN scoreboard response and returns sorted distinct
     * valid dates strictly after [after] and on or before [through].
     */
    fun upcomingCalendarDates(body: String, after: LocalDate, through: LocalDate): List<LocalDate> =
        parseCalendarDates(body)
            .mapNotNull { raw ->
                try {
                    LocalDate.parse(raw)
                } catch (e: DateTimeParseException) {
                    TellypadLog.failure(e, "sports: ignoring invalid cricket calendar date")
                    null
                }
            }
            .filter { it.isAfter(after) && !it.isAfter(through) }
            .distinct()
            .sorted()

    /**
     * The ESPN schedules to ask for to get every game from [from] to [through], going by the calendar
     * in a scoreboard response: days (`2026-12-28`) or months (`2026-12`).
     *
     * A calendar by day lists either the days with games or, if it isn't a "whitelist", the days
     * without. One in rounds doesn't say which days have games, so its months are asked for whole:
     * they're small, as these leagues play weekly. Any other calendar gets every day.
     */
    fun schedules(body: String, from: LocalDate, through: LocalDate): List<String> {
        val days = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(through) }.map { it.toString() }.toList()
        val league = (parseObject(body, "sports: couldn't parse calendar")?.get("leagues") as? JsonArray)
            ?.firstOrNull() as? JsonObject
        val isInRounds = (league?.get("calendar") as? JsonArray).orEmpty().any { "entries" in (it as? JsonObject).orEmpty() }
        if (isInRounds) return days.map { it.substring(0, "2026-12".length) }.distinct()
        val isByDay = (league?.get("calendarType") as? JsonPrimitive)?.contentOrNull == "day"
        val listed = parseCalendarDates(body).toSet()
        if (!isByDay || listed.isEmpty()) return days
        return when ((league["calendarIsWhitelist"] as? JsonPrimitive)?.contentOrNull) {
            "true" -> days.filter { it in listed }
            "false" -> days.filter { it !in listed }
            else -> days
        }
    }

    /**
     * Whether any of [event] is from [from] to [through], give or take the day that ESPN's dates can
     * differ from UTC. One that started earlier still counts until it ends, like a golf tournament.
     */
    fun isWithin(event: SportEvent, from: LocalDate, through: LocalDate): Boolean {
        fun date(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
        return !date(event.endMillis ?: event.startMillis).isBefore(from.minusDays(1)) &&
            !date(event.startMillis).isAfter(through.plusDays(1))
    }

    /**
     * The upcoming games in [saved] that came from [schedules], which couldn't be loaded, or from a day
     * in a month of [schedules].
     */
    fun savedGamesFor(saved: List<SportEvent>, schedules: Collection<String>): List<SportEvent> =
        saved.filter { game ->
            game.state == SportEvent.State.UPCOMING && schedules.any { game.scheduleDate.orEmpty().startsWith(it) }
        }

    /** Parses ESPN `site.api.espn.com/apis/site/v2/sports/{sport}/{slug}/teams` JSON. */
    fun parseTeams(league: SportLeague, body: String): List<SportTeam> {
        val root = parseObject(body, "sports: couldn't parse teams") ?: return emptyList()
        val sports = (root["sports"] as? JsonArray) ?: return emptyList()
        val result = mutableListOf<SportTeam>()
        for (s in sports) {
            val leaguesArr = (s as? JsonObject)?.get("leagues") as? JsonArray ?: continue
            for (l in leaguesArr) {
                val teamsArr = (l as? JsonObject)?.get("teams") as? JsonArray ?: continue
                for (t in teamsArr) {
                    val teamObj = ((t as? JsonObject)?.get("team") as? JsonObject) ?: (t as? JsonObject) ?: continue
                    val id = teamObj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                    val name = teamObj["displayName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: teamObj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: continue
                    val abbr = teamObj["abbreviation"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    result += SportTeam(id, league.id, name, abbr)
                }
            }
        }
        return result.sortedBy { it.name.lowercase() }
    }

    /**
     * Parses teams from ESPN `site.api.espn.com/apis/v2/sports/cricket/{slug}/standings` JSON,
     * used for cricket leagues where ESPN's `/teams` route is unavailable.
     */
    fun parseStandingsTeams(league: SportLeague, body: String): List<SportTeam> {
        val root = parseObject(body, "sports: couldn't parse standings") ?: return emptyList()
        val byId = LinkedHashMap<String, SportTeam>()
        fun collect(node: JsonObject) {
            val entries = (node["standings"] as? JsonObject)?.get("entries") as? JsonArray
            entries?.forEach { entry ->
                val teamObj = (entry as? JsonObject)?.get("team") as? JsonObject ?: return@forEach
                val id = (teamObj["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@forEach
                val name = (teamObj["displayName"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: (teamObj["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: return@forEach
                val abbr = (teamObj["abbreviation"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                byId.putIfAbsent(id, SportTeam(id, league.id, name, abbr))
            }
            (node["children"] as? JsonArray)?.forEach { child ->
                (child as? JsonObject)?.let(::collect)
            }
        }
        collect(root)
        return byId.values.sortedBy { it.name.lowercase() }
    }

    /**
     * Returns surfaced live and upcoming games for [followed] sports, resolving on-TV EPG channels
     * first and broadcaster / per-country league apps second. Sorted games being played first, then soonest kickoff.
     */
    fun games(
        followed: List<FollowedSport>,
        events: List<SportEvent>,
        watchable: Watchable,
        liveChannels: List<LiveChannel>,
        nowMillis: Long,
        checkedAtByLeague: Map<String, Long> = emptyMap(),
    ): List<FollowedGame> {
        if (followed.isEmpty() || events.isEmpty()) return emptyList()
        val byDedupKey = LinkedHashMap<String, FollowedGame>()
        for (event in events) {
            if (event.state == SportEvent.State.FINAL) continue
            if (event.state == SportEvent.State.LIVE) {
                val anchorMillis = event.endMillis ?: event.startMillis
                val pastAnchor = nowMillis - anchorMillis
                val maxLiveAge = if (event.endMillis == null && isLongRunningEvent(event.leagueId)) {
                    MAX_LONG_EVENT_LIVE_AGE_MILLIS
                } else {
                    MAX_LIVE_AGE_MILLIS
                }
                if (pastAnchor > maxLiveAge) continue
            }
            if (event.state == SportEvent.State.UPCOMING) {
                val until = event.startMillis - nowMillis
                if (until < -4L * 60 * 60 * 1000L || until > UPCOMING_WINDOW_MILLIS) continue
            }
            val match = matchFollowed(followed, event) ?: continue
            val dedupKey = if (event.leagueId.startsWith("tennis/")) {
                "tennis:${event.id}"
            } else {
                "${event.leagueId}:${event.id}"
            }
            val existing = byDedupKey[dedupKey]
            if (existing != null) {
                if (event.leagueId !in existing.coveredLeagueIds) {
                    byDedupKey[dedupKey] = existing.copy(coveredLeagueIds = existing.coveredLeagueIds + event.leagueId)
                }
                continue
            }
            val channel = if (event.isLive) matchLiveChannel(event, liveChannels) else null
            val option = if (channel == null) resolveWatchOption(event, watchable) else null
            val known = asKnown(event.checkedBy(checkedAtByLeague[event.leagueId]), nowMillis)
            byDedupKey[dedupKey] = FollowedGame(known, match, liveChannel = channel, watchOption = option)
        }
        val sorted = byDedupKey.values.sortedWith(
            compareBy<FollowedGame> { !it.event.isLive }
                .thenBy { it.event.startMillis }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.event.name },
        )
        // Limit tennis cards per tournament so early Grand Slam / tour rounds don't flood Home's Following row.
        val tennisCounts = HashMap<String, Int>()
        return sorted.filter { game ->
            if (!game.event.leagueId.startsWith("tennis/")) return@filter true
            val tournamentKey = game.event.leagueName.lowercase()
            val count = tennisCounts[tournamentKey] ?: 0
            if (count >= MAX_TENNIS_MATCHES_PER_TOURNAMENT) return@filter false
            tennisCounts[tournamentKey] = count + 1
            true
        }
    }

    private fun isLongRunningEvent(leagueId: String): Boolean =
        leagueId.startsWith("tennis/") || leagueId.startsWith("mma/") || leagueId.startsWith("racing/")

    /**
     * Filters previously resolved [games] against [remaining] follows without changing each game's
     * frozen opening target, updating [FollowedGame.followed] when another follow still covers it.
     */
    fun retainFollowed(games: List<FollowedGame>, remaining: List<FollowedSport>): List<FollowedGame> =
        games.mapNotNull { game ->
            val match = game.coveredLeagueIds.firstNotNullOfOrNull { leagueId ->
                val candidate = if (leagueId == game.event.leagueId) game.event else game.event.copy(leagueId = leagueId)
                matchFollowed(remaining, candidate)
            } ?: return@mapNotNull null
            if (match == game.followed) game else game.copy(followed = match)
        }

    /** Matches an event against Android TV's on-device EPG channels (current program title). */
    fun matchLiveChannel(event: SportEvent, channels: List<LiveChannel>): LiveChannel? {
        if (channels.isEmpty()) return null
        val home = event.homeTeamName?.let(::normalize)
        val away = event.awayTeamName?.let(::normalize)
        val fullName = normalize(event.name)
        val leagueNorm = normalize(event.leagueName)
        channels.firstOrNull { ch ->
            val program = ch.nowPlaying?.let(::normalize) ?: return@firstOrNull false
            val bothTeams = !home.isNullOrBlank() && !away.isNullOrBlank() &&
                containsTeam(program, home) && containsTeam(program, away)
            val eventMatch = fullName.length >= 6 && program.contains(fullName)
            val raceMatch = home == null && away == null && leagueNorm.length >= 6 && program.contains(leagueNorm)
            bothTeams || eventMatch || raceMatch
        }?.let { return it }
        // TV guides usually name a tennis tournament ("Live: Australian Open") rather than both players.
        if (event.leagueId.startsWith("tennis/") && leagueNorm.length >= 6) {
            return channels.firstOrNull { ch ->
                val program = ch.nowPlaying?.let(::normalize) ?: return@firstOrNull false
                program.contains(leagueNorm)
            }
        }
        return null
    }

    /**
     * Resolves the best installed streaming service (and Tellyport region if needed) for [event]:
     * 1. The channels ESPN names, each only for apps in that channel's own country.
     * 2. Per-country league broadcast defaults across home country and Tellyport regions.
     */
    fun resolveWatchOption(event: SportEvent, watchable: Watchable): WatchOption? {
        // The home country first, then Tellyport regions.
        val countriesToCheck = buildList {
            add(watchable.home)
            watchable.appRegions.values.flatten().map { it.country }.distinct().forEach {
                if (it != watchable.home) add(it)
            }
        }
        val channels = event.broadcasts.mapNotNull(::channel)
        for (country in countriesToCheck) {
            val services = channels.filter { it.country == country }.flatMap { it.services }.distinct()
            pickInstalledService(services, watchable, country)?.let { return it }
        }
        for (country in countriesToCheck) {
            val defaults = if (event.leagueId == GermanFootball.LEAGUE_ID && country == "GB") {
                GermanFootball.servicesInUk(event.startMillis)
            } else {
                leagueDefaults[event.leagueId to country] ?: worldwide[event.leagueId].orEmpty()
            }
            pickInstalledService(defaults, watchable, country)?.let { return it }
        }
        return null
    }

    private fun pickInstalledService(
        serviceIds: List<String>,
        watchable: Watchable,
        country: String,
    ): WatchOption? {
        val homeMatches = mutableListOf<WatchOption>()
        val regionMatches = mutableListOf<WatchOption>()
        for (serviceId in serviceIds) {
            val pkg = watchable.packages[serviceId] ?: continue
            val service = Services.forPackage(pkg)
            val name = watchable.names[pkg] ?: service?.name ?: continue
            val regions = watchable.appRegions[pkg].orEmpty()
            if (regions.isEmpty()) {
                val servesHome = service?.servesCountry(watchable.home) != false
                if (servesHome && country == watchable.home) {
                    homeMatches += WatchOption(name, pkg, watchable.home, included = true)
                }
            } else {
                for (region in regions.filter { it.country == country }) {
                    if (service?.servesCountry(region.country) == false) continue
                    val opt = WatchOption(
                        name,
                        pkg,
                        region.country,
                        included = true,
                        regionName = region.name,
                        profileId = region.profileId,
                        regionIcon = region.icon?.trim()?.ifEmpty { null },
                    )
                    if (region.country == watchable.home) homeMatches += opt else regionMatches += opt
                }
            }
        }
        return homeMatches.firstOrNull() ?: regionMatches.firstOrNull()
    }

    /** A channel ESPN names, the [country] it's in and the services that carry it there. */
    private class Channel(val country: String, vararg services: String) {
        val services = services.toList()
    }

    /** Almost all of the channels ESPN names are American, wherever it's asked from. */
    private fun channel(raw: String): Channel? {
        val name = raw.trim().lowercase()
        return when {
            "peacock" in name -> Channel("US", "peacock")
            "paramount" in name || name == "cbs" -> Channel("US", "paramount-us", "youtubetv", "fubo")
            "espn" in name || name == "abc" -> Channel("US", "espn", "disney", "youtubetv", "fubo")
            "sky sports" in name || name == "sky" -> Channel("GB", "now", "skygo")
            "tnt sports" in name || "discovery" in name -> Channel("GB", "discovery")
            "prime video" in name || "amazon" in name -> Channel("US", "prime")
            "bbc" in name -> Channel("GB", "iplayer")
            "itv" in name -> Channel("GB", "itvx")
            "channel 4" in name -> Channel("GB", "channel4")
            "kayo" in name || "fox footy" in name || "fox league" in name || "fox cricket" in name || "fox sports" in name -> Channel("AU", "kayo", "foxtel")
            "stan" in name -> Channel("AU", "stan")
            "seven" in name || name == "7" || "7plus" in name || "7mate" in name -> Channel("AU", "7plus")
            "nine" in name || name == "9" || "9now" in name -> Channel("AU", "9now")
            name.split(' ').contains("ten") || "10 bold" in name || "10 play" in name -> Channel("AU", "tenplay", "paramount-intl")
            "nbc" in name || "usa net" in name || name == "usa" -> Channel("US", "peacock", "youtubetv", "fubo")
            "fox" in name || "fs1" in name || "fs2" in name -> Channel("US", "youtubetv", "fubo")
            "tnt" in name || "tbs" in name || "trutv" in name -> Channel("US", "hbomax", "youtubetv")
            "apple tv" in name -> Channel("US", "appletv")
            else -> null
        }
    }

    /** Leagues with the same service in every country. */
    private val worldwide: Map<String, List<String>> = mapOf("soccer/usa.1" to listOf("appletv"))

    /** Per-country league broadcast defaults (ordered by priority) for UK, AU, and US. */
    private val leagueDefaults: Map<Pair<String, String>, List<String>> = mapOf(
        ("soccer/eng.1" to "GB") to listOf("now", "skygo", "discovery", "prime"),
        ("soccer/eng.1" to "AU") to listOf("stan"),
        ("soccer/eng.1" to "US") to listOf("peacock", "youtubetv", "fubo"),
        ("soccer/uefa.champions" to "GB") to listOf("discovery", "prime"),
        ("soccer/uefa.champions" to "AU") to listOf("stan"),
        ("soccer/uefa.champions" to "US") to listOf("paramount-us"),
        ("soccer/eng.fa" to "GB") to listOf("discovery", "iplayer", "itvx"),
        ("soccer/eng.fa" to "AU") to listOf("stan"),
        ("soccer/eng.fa" to "US") to listOf("espn", "disney"),
        ("soccer/eng.2" to "GB") to listOf("now", "skygo"),
        ("soccer/eng.2" to "US") to listOf("paramount-us"),
        ("australian-football/afl" to "AU") to listOf("kayo", "7plus", "foxtel"),
        ("australian-football/afl" to "GB") to listOf("discovery"),
        ("rugby-league/3" to "AU") to listOf("kayo", "9now", "foxtel"),
        ("rugby-league/3" to "GB") to listOf("now", "skygo"),
        ("soccer/aus.1" to "AU") to listOf("paramount-intl", "tenplay"),
        ("racing/f1" to "GB") to listOf("now", "skygo", "channel4"),
        ("racing/f1" to "AU") to listOf("kayo", "foxtel"),
        ("racing/f1" to "US") to listOf("appletv", "espn", "youtubetv", "fubo"),
        ("basketball/nba" to "US") to listOf("espn", "peacock", "prime", "youtubetv", "fubo"),
        ("basketball/nba" to "GB") to listOf("now", "skygo", "prime"),
        ("basketball/nba" to "AU") to listOf("kayo", "espn", "disney", "foxtel"),
        ("football/nfl" to "US") to listOf("peacock", "paramount-us", "prime", "espn", "youtubetv", "fubo"),
        ("football/nfl" to "GB") to listOf("now", "skygo", "channel5"),
        ("football/nfl" to "AU") to listOf("kayo", "7plus", "espn", "disney", "foxtel"),
        ("baseball/mlb" to "US") to listOf("espn", "appletv", "youtubetv", "fubo"),
        ("baseball/mlb" to "GB") to listOf("discovery"),
        ("baseball/mlb" to "AU") to listOf("kayo", "espn", "disney"),
        ("hockey/nhl" to "US") to listOf("espn", "hbomax", "youtubetv", "fubo"),
        ("hockey/nhl" to "AU") to listOf("kayo", "espn", "disney"),
        (INTERNATIONAL_TESTS_LEAGUE_ID to "GB") to listOf("now", "skygo", "discovery"),
        (INTERNATIONAL_TESTS_LEAGUE_ID to "AU") to listOf("kayo", "7plus", "foxtel"),
        (INTERNATIONAL_TESTS_LEAGUE_ID to "US") to listOf("espn", "youtubetv", "fubo"),
        (INTERNATIONAL_ODIS_LEAGUE_ID to "GB") to listOf("now", "skygo", "discovery"),
        (INTERNATIONAL_ODIS_LEAGUE_ID to "AU") to listOf("kayo", "7plus", "foxtel"),
        (INTERNATIONAL_ODIS_LEAGUE_ID to "US") to listOf("espn", "youtubetv", "fubo"),
        (INTERNATIONAL_T20IS_LEAGUE_ID to "GB") to listOf("now", "skygo", "discovery"),
        (INTERNATIONAL_T20IS_LEAGUE_ID to "AU") to listOf("kayo", "7plus", "foxtel"),
        (INTERNATIONAL_T20IS_LEAGUE_ID to "US") to listOf("espn", "youtubetv", "fubo"),
        ("cricket/8048" to "GB") to listOf("now", "skygo"),
        ("cricket/8048" to "AU") to listOf("kayo", "foxtel"),
        ("cricket/8048" to "US") to listOf("espn", "youtubetv", "fubo"),
        ("cricket/8044" to "AU") to listOf("kayo", "7plus", "foxtel"),
        ("cricket/8044" to "GB") to listOf("now", "skygo"),
        ("cricket/8044" to "US") to listOf("espn", "youtubetv", "fubo"),
        ("cricket/19601" to "GB") to listOf("now", "skygo", "iplayer"),
        ("cricket/19601" to "AU") to listOf("kayo", "foxtel"),
        ("cricket/19601" to "US") to listOf("espn", "youtubetv", "fubo"),
        ("cricket/8053" to "GB") to listOf("now", "skygo", "youtube"),
        ("cricket/8053" to "AU") to listOf("kayo", "foxtel"),
        ("cricket/8052" to "GB") to listOf("youtube", "now", "skygo"),
        ("cricket/8679" to "GB") to listOf("now", "skygo"),
        ("cricket/8679" to "AU") to listOf("kayo", "foxtel"),
        ("cricket/8623" to "GB") to listOf("discovery"),
        ("cricket/8623" to "AU") to listOf("kayo", "foxtel"),
        ("cricket/8654" to "GB") to listOf("discovery"),
        ("cricket/8654" to "AU") to listOf("kayo", "foxtel"),
        (TENNIS_GRAND_SLAMS_LEAGUE_ID to "GB") to listOf("now", "skygo", "iplayer", "discovery"),
        (TENNIS_GRAND_SLAMS_LEAGUE_ID to "AU") to listOf("stan", "9now", "kayo"),
        (TENNIS_GRAND_SLAMS_LEAGUE_ID to "US") to listOf("espn", "peacock", "youtubetv", "fubo"),
        ("tennis/atp" to "GB") to listOf("now", "skygo", "iplayer", "discovery"),
        ("tennis/atp" to "AU") to listOf("stan", "kayo", "9now"),
        ("tennis/atp" to "US") to listOf("espn", "youtubetv", "fubo"),
        ("tennis/wta" to "GB") to listOf("now", "skygo", "iplayer", "discovery"),
        ("tennis/wta" to "AU") to listOf("stan", "kayo", "9now"),
        ("tennis/wta" to "US") to listOf("espn", "youtubetv", "fubo"),
        ("racing/irl" to "GB") to listOf("now", "skygo"),
        ("racing/irl" to "AU") to listOf("stan"),
        ("racing/irl" to "US") to listOf("youtubetv", "fubo", "peacock"),
        ("racing/nascar-premier" to "GB") to listOf("now", "skygo"),
        ("racing/nascar-premier" to "AU") to listOf("kayo", "foxtel"),
        ("racing/nascar-premier" to "US") to listOf("youtubetv", "fubo", "prime", "peacock"),
        ("rugby/180659" to "GB") to listOf("iplayer", "itvx"),
        ("rugby/180659" to "AU") to listOf("stan"),
        ("rugby/180659" to "US") to listOf("peacock"),
        ("rugby/289234" to "GB") to listOf("discovery", "now", "skygo"),
        ("rugby/289234" to "AU") to listOf("stan", "9now"),
        ("rugby/289234" to "US") to listOf("espn", "peacock"),
        ("rugby/267979" to "GB") to listOf("discovery"),
        ("rugby/267979" to "AU") to listOf("stan"),
        ("rugby/267979" to "US") to listOf("espn"),
        ("rugby/242041" to "AU") to listOf("stan", "9now"),
        ("rugby/242041" to "GB") to listOf("now", "skygo"),
        ("rugby/242041" to "US") to listOf("espn"),
        ("golf/pga" to "GB") to listOf("now", "skygo"),
        ("golf/pga" to "AU") to listOf("kayo", "foxtel"),
        ("golf/pga" to "US") to listOf("espn", "peacock", "paramount-us", "youtubetv", "fubo"),
        ("golf/eur" to "GB") to listOf("now", "skygo"),
        ("golf/eur" to "AU") to listOf("kayo", "foxtel"),
        ("golf/eur" to "US") to listOf("espn", "peacock", "youtubetv", "fubo"),
        ("golf/lpga" to "GB") to listOf("now", "skygo"),
        ("golf/lpga" to "AU") to listOf("kayo", "foxtel"),
        ("golf/lpga" to "US") to listOf("peacock", "youtubetv", "fubo"),
        ("basketball/wnba" to "US") to listOf("espn", "prime", "paramount-us", "youtubetv", "fubo"),
        ("basketball/wnba" to "GB") to listOf("now", "skygo", "discovery"),
        ("basketball/wnba" to "AU") to listOf("kayo", "espn", "disney"),
        ("mma/ufc" to "GB") to listOf("discovery"),
        ("mma/ufc" to "AU") to listOf("kayo", "foxtel"),
        ("mma/ufc" to "US") to listOf("espn", "paramount-us"),
        ("soccer/uefa.europa" to "GB") to listOf("discovery"),
        ("soccer/uefa.europa" to "AU") to listOf("stan"),
        ("soccer/uefa.europa" to "US") to listOf("paramount-us"),
        ("soccer/eng.w.1" to "GB") to listOf("now", "skygo", "iplayer"),
        ("soccer/eng.w.1" to "AU") to listOf("stan"),
        ("soccer/eng.w.1" to "US") to listOf("espn", "youtubetv"),
        ("soccer/sco.1" to "GB") to listOf("now", "skygo"),
        ("soccer/sco.1" to "US") to listOf("paramount-us"),
        ("soccer/fifa.world" to "GB") to listOf("iplayer", "itvx"),
        ("soccer/fifa.world" to "AU") to listOf("sbs"),
        ("soccer/fifa.world" to "US") to listOf("peacock", "youtubetv", "fubo"),
        ("soccer/esp.1" to "GB") to listOf("itvx", "now", "skygo"),
        ("soccer/esp.1" to "US") to listOf("espn"),
        ("soccer/ita.1" to "GB") to listOf("discovery"),
        ("soccer/ita.1" to "US") to listOf("paramount-us"),
        ("soccer/ger.1" to "US") to listOf("espn"),
        ("soccer/fra.1" to "US") to listOf("youtubetv", "fubo"),
    )

    private fun matchFollowed(followed: List<FollowedSport>, event: SportEvent): FollowedSport? {
        // Prefer an explicit team follow over a whole-league follow so Hold OK unfollows the team.
        followed.firstOrNull {
            it.leagueId == event.leagueId && it.teamId != null &&
                (it.teamId == event.homeTeamId || it.teamId == event.awayTeamId)
        }?.let { return it }
        return followed.firstOrNull { it.leagueId == event.leagueId && it.teamId == null }
    }

    private fun parseEvent(league: SportLeague, obj: JsonObject, leagueLogos: List<String>): SportEvent? {
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val shortName = obj["shortName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: name
        val dateStr = obj["date"]?.jsonPrimitive?.contentOrNull ?: return null
        val startMillis = parseTimestamp(dateStr, "sports: ignoring event with invalid timestamp") ?: return null
        val endMillis = obj["endDate"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?.let { parseTimestamp(it, "sports: ignoring invalid event end timestamp") }
            ?.takeIf { it > startMillis }
        val status = obj["status"] as? JsonObject
        val statusType = status?.get("type") as? JsonObject
        val state = when (statusType?.get("state")?.jsonPrimitive?.contentOrNull) {
            "in" -> SportEvent.State.LIVE
            "post" -> SportEvent.State.FINAL
            else -> SportEvent.State.UPCOMING
        }
        val stumps = if (state == SportEvent.State.LIVE) parseStumps(status, statusType) else null
        val competition = (obj["competitions"] as? JsonArray)?.firstOrNull() as? JsonObject
        val competitors = (competition?.get("competitors") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val home = competitors.firstOrNull { it["homeAway"]?.jsonPrimitive?.contentOrNull == "home" }
        val away = competitors.firstOrNull { it["homeAway"]?.jsonPrimitive?.contentOrNull == "away" }
        val homeTeam = home?.get("team") as? JsonObject
        val awayTeam = away?.get("team") as? JsonObject
        val broadcasts = parseBroadcasts(competition)

        return SportEvent(
            id = id,
            leagueId = league.id,
            leagueName = league.gameLabel,
            name = name,
            shortName = shortName,
            homeTeamId = (homeTeam?.get("id") as? JsonPrimitive)?.contentOrNull,
            homeTeamName = teamDisplayName(homeTeam, league.sport),
            awayTeamId = (awayTeam?.get("id") as? JsonPrimitive)?.contentOrNull,
            awayTeamName = teamDisplayName(awayTeam, league.sport),
            startMillis = startMillis,
            endMillis = endMillis,
            state = state,
            broadcasts = broadcasts,
            homeLogos = teamLogos(homeTeam),
            awayLogos = teamLogos(awayTeam),
            leagueLogos = leagueLogos,
            stumps = stumps,
            halfTime = state == SportEvent.State.LIVE && isHalfTime(statusType),
            calledOff = state == SportEvent.State.FINAL && isCalledOff(statusType),
        )
    }

    private val calledOffRegex = Regex("postponed|cancell?ed|abandoned", RegexOption.IGNORE_CASE)

    private fun isCalledOff(type: JsonObject?): Boolean = listOf("name", "description")
        .any { key -> (type?.get(key) as? JsonPrimitive)?.contentOrNull?.let(calledOffRegex::containsMatchIn) == true }

    private val halfTimeRegex = Regex("half[ -]?time", RegexOption.IGNORE_CASE)

    /** ESPN gives `"name": "STATUS_HALFTIME"` with `"description": "Halftime"`. */
    private fun isHalfTime(type: JsonObject?): Boolean = listOf("name", "description")
        .any { key -> (type?.get(key) as? JsonPrimitive)?.contentOrNull?.let(halfTimeRegex::containsMatchIn) == true }

    /** ESPN gives `"description": "Stumps"` with `"session": "Day 2"`, and calls the match "Live" elsewhere. */
    private fun parseStumps(status: JsonObject?, type: JsonObject?): SportEvent.Stumps? {
        val description = (type?.get("description") as? JsonPrimitive)?.contentOrNull
        if (!description.equals("Stumps", ignoreCase = true)) return null
        val session = (status?.get("session") as? JsonPrimitive)?.contentOrNull.orEmpty()
        return SportEvent.Stumps(dayRegex.find(session)?.groupValues?.get(1)?.toIntOrNull())
    }

    private val dayRegex = Regex("""\bday (\d+)""", RegexOption.IGNORE_CASE)

    private fun parseTimestamp(raw: String, errorMessage: String): Long? = try {
        OffsetDateTime.parse(raw).toInstant().toEpochMilli()
    } catch (e: DateTimeParseException) {
        TellypadLog.failure(e, errorMessage)
        null
    }

    private fun matchesInternationalFormat(obj: JsonObject, format: InternationalCricketFormat): Boolean {
        val competition = (obj["competitions"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return false
        val cls = competition["class"] as? JsonObject ?: return false
        val internationalId = (cls["internationalClassId"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (internationalId.isEmpty() || internationalId == "0") return false
        val eventType = (cls["eventType"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val className = (cls["name"] as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
        return when (format) {
            InternationalCricketFormat.TEST ->
                internationalId in setOf("1", "8") || eventType.equals("Test", ignoreCase = true) || "test" in className
            InternationalCricketFormat.ODI ->
                internationalId in setOf("2", "9") || eventType.equals("ODI", ignoreCase = true) || "one-day" in className
            InternationalCricketFormat.T20I ->
                internationalId in setOf("3", "10") || eventType.equals("T20", ignoreCase = true) || "twenty20" in className
        }
    }

    /** A team's badge, with the one for dark backgrounds first if there may be one. */
    private fun teamLogos(team: JsonObject?): List<String> {
        val logo = logoAddress(team?.get("logo"))
        // Football has these without saying so. Not for every team, so the usual badge follows.
        val dark = logoAddress(team?.get("logoDark"))
            ?: logo?.takeIf { FOOTBALL_BADGES in it }?.replace(FOOTBALL_BADGES, FOOTBALL_DARK_BADGES)
        return listOfNotNull(dark, logo).distinct()
    }

    private fun leagueLogos(league: SportLeague, obj: JsonObject?): List<String> {
        val logos = (obj?.get("logos") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val (dark, usual) = logos.partition { logo ->
            (logo["rel"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.contentOrNull == "dark" }
        }
        val found = (dark + usual).mapNotNull { logoAddress(it["href"]) }.distinct()
        // International tours have no logo of their own.
        return found.ifEmpty { if (league.sport == "cricket") listOf(CRICKET_ICON) else emptyList() }
    }

    /** Null unless it's on ESPN's image server, the only place `docs/PRIVACY.md` says logos come from. */
    private fun logoAddress(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.contentOrNull?.trim()
            ?.replaceFirst("http://", "https://")
            ?.takeIf { it.startsWith(LOGO_SERVER) }

    private const val LOGO_SERVER = "https://a.espncdn.com/"
    private const val FOOTBALL_BADGES = "/teamlogos/soccer/500/"
    private const val FOOTBALL_DARK_BADGES = "/teamlogos/soccer/500-dark/"
    private const val CRICKET_ICON = "${LOGO_SERVER}redesign/assets/img/icons/ESPN-icon-cricket.png"

    private fun teamDisplayName(team: JsonObject?, sport: String): String? {
        val display = (team?.get("displayName") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val short = (team?.get("shortDisplayName") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        if (sport != "cricket") return short ?: display
        val abbr = (team?.get("abbreviation") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        // Cricket often sets shortDisplayName to the 2-3 letter abbreviation ("AUS", "SS"); prefer
        // displayName so EPG program matching sees "Australia" or "Sydney Sixers".
        return if (short != null && !short.equals(abbr, ignoreCase = true)) short else display ?: short
    }

    private fun parseTennisTournament(league: SportLeague, obj: JsonObject, leagueLogos: List<String>): List<SportEvent> {
        val tournamentName = (obj["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return emptyList()
        if (league.id == TENNIS_GRAND_SLAMS_LEAGUE_ID && !isGrandSlam(tournamentName)) return emptyList()
        val fallbackDate = (obj["date"] as? JsonPrimitive)?.contentOrNull
        val fallbackStatus = obj["status"] as? JsonObject
        val groupings = obj["groupings"] as? JsonArray
        val competitions = if (!groupings.isNullOrEmpty()) {
            groupings.flatMap { group ->
                ((group as? JsonObject)?.get("competitions") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            }
        } else {
            (obj["competitions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        }
        return competitions.mapNotNull { comp ->
            parseTennisMatch(league, tournamentName, comp, fallbackDate, fallbackStatus, leagueLogos)
        }
    }

    private fun parseTennisMatch(
        league: SportLeague,
        tournamentName: String,
        comp: JsonObject,
        fallbackDate: String?,
        fallbackStatus: JsonObject?,
        leagueLogos: List<String>,
    ): SportEvent? {
        val id = (comp["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val dateStr = (comp["date"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: fallbackDate ?: return null
        val startMillis = parseTimestamp(dateStr, "sports: ignoring tennis match with invalid timestamp") ?: return null
        val status = (comp["status"] as? JsonObject) ?: fallbackStatus
        val statusType = status?.get("type") as? JsonObject
        val state = when ((statusType?.get("state") as? JsonPrimitive)?.contentOrNull) {
            "in" -> SportEvent.State.LIVE
            "post" -> SportEvent.State.FINAL
            else -> SportEvent.State.UPCOMING
        }
        val competitors = (comp["competitors"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val first = competitors.firstOrNull { (it["homeAway"] as? JsonPrimitive)?.contentOrNull == "home" }
            ?: competitors.getOrNull(0)
        val second = competitors.firstOrNull { (it["homeAway"] as? JsonPrimitive)?.contentOrNull == "away" }
            ?: competitors.getOrNull(1)
        val (firstId, firstName) = tennisCompetitor(first)
        val (secondId, secondName) = tennisCompetitor(second)
        val name = if (firstName != null && secondName != null) "$firstName vs $secondName" else tournamentName
        val shortName = if (firstName != null && secondName != null) {
            "${lastName(firstName)} v ${lastName(secondName)}"
        } else {
            tournamentName
        }
        return SportEvent(
            id = id,
            leagueId = league.id,
            leagueName = tournamentName,
            name = name,
            shortName = shortName,
            homeTeamId = firstId,
            homeTeamName = firstName,
            awayTeamId = secondId,
            awayTeamName = secondName,
            startMillis = startMillis,
            state = state,
            broadcasts = parseBroadcasts(comp),
            leagueLogos = leagueLogos,
            calledOff = state == SportEvent.State.FINAL && isCalledOff(statusType),
        )
    }

    private val grandSlamRegex = Regex(
        """\b(australian open|french open|roland[\s-]garros|wimbledon|u\.?s\.?\s+open)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun isGrandSlam(tournamentName: String): Boolean = grandSlamRegex.containsMatchIn(tournamentName)

    private fun tennisCompetitor(comp: JsonObject?): Pair<String?, String?> {
        if (comp == null) return null to null
        val entity = (comp["athlete"] as? JsonObject)
            ?: (comp["roster"] as? JsonObject)
            ?: (comp["team"] as? JsonObject)
        val id = (comp["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: (entity?.get("id") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val name = (entity?.get("displayName") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: (entity?.get("shortDisplayName") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: (entity?.get("shortName") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        return id to name
    }

    private fun lastName(fullName: String): String =
        fullName.trim().substringAfterLast(' ').ifEmpty { fullName.trim() }

    private fun parseBroadcasts(competition: JsonObject?): List<String> {
        if (competition == null) return emptyList()
        val names = linkedSetOf<String>()
        (competition["broadcasts"] as? JsonArray)?.forEach { b ->
            ((b as? JsonObject)?.get("names") as? JsonArray)?.forEach { n ->
                (n as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let(names::add)
            }
        }
        (competition["geoBroadcasts"] as? JsonArray)?.forEach { b ->
            val media = (b as? JsonObject)?.get("media") as? JsonObject
            (media?.get("shortName") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let(names::add)
        }
        return names.toList()
    }

    private fun parseObject(body: String, message: String): JsonObject? = try {
        json.parseToJsonElement(body).jsonObject
    } catch (e: SerializationException) {
        TellypadLog.failure(e, message)
        null
    } catch (e: IllegalArgumentException) {
        TellypadLog.failure(e, message)
        null
    }

    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun containsTeam(program: String, team: String): Boolean {
        if (program.contains(team)) return true
        // Match distinctive trailing nickname (e.g. "Arsenal" or "Lakers" or "Magpies").
        val lastWord = team.substringAfterLast(' ')
        return lastWord.length >= 4 && program.contains(lastWord)
    }
}
