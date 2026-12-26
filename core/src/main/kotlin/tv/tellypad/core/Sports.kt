package tv.tellypad.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/** A supported sports league backed by ESPN's public scoreboard and teams endpoints. */
data class SportLeague(
    /** Stable league key (`<sport>/<slug>`), e.g. `soccer/eng.1`. */
    val id: String,
    val sport: String,
    val slug: String,
    val name: String,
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

/** A live, upcoming, or finished game from ESPN's scoreboard endpoint. */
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
    val statusDetail: String = "",
    val scoreText: String? = null,
    val broadcasts: List<String> = emptyList(),
    /**
     * The date of the ESPN schedule this came from (`2026-12-28`), where each day is a request of its
     * own. It can differ from the start's date in UTC.
     */
    val scheduleDate: String? = null,
) {
    @Serializable
    enum class State { LIVE, UPCOMING, FINAL }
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
) {
    val key: String get() = "game:${event.leagueId}:${event.id}"
}

/** Pure-Kotlin sports schedule parsing, broadcaster-to-app mapping, and local EPG matching. */
object Sports {
    /** Upcoming games are surfaced up to 7 days before kickoff. */
    const val UPCOMING_WINDOW_MILLIS = 7L * 24 * 60 * 60 * 1000L

    /** Minimum interval between background ESPN scoreboard refreshes. */
    const val REFRESH_INTERVAL_MILLIS = 15L * 60 * 1000L

    /** Cached LIVE events older than this past kickoff are suppressed so finished games aren't shown live. */
    const val MAX_LIVE_AGE_MILLIS = 4L * 60 * 60 * 1000L

    /** Cached LIVE events fetched longer ago than this are suppressed if refreshes have failed. */
    const val MAX_LIVE_STALE_MILLIS = 60L * 60 * 1000L

    /** Virtual league key aggregating international Test matches (men's and women's). */
    const val INTERNATIONAL_TESTS_LEAGUE_ID = "cricket/test"

    /** Virtual league key aggregating One-Day Internationals (men's and women's). */
    const val INTERNATIONAL_ODIS_LEAGUE_ID = "cricket/odi"

    /** Virtual league key aggregating Twenty20 Internationals (men's and women's). */
    const val INTERNATIONAL_T20IS_LEAGUE_ID = "cricket/t20i"

    enum class InternationalCricketFormat { TEST, ODI, T20I }

    fun internationalCricketFormat(leagueId: String): InternationalCricketFormat? = when (leagueId) {
        INTERNATIONAL_TESTS_LEAGUE_ID -> InternationalCricketFormat.TEST
        INTERNATIONAL_ODIS_LEAGUE_ID -> InternationalCricketFormat.ODI
        INTERNATIONAL_T20IS_LEAGUE_ID -> InternationalCricketFormat.T20I
        else -> null
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** Curated leagues covering UK, AU, and US viewers. */
    val leagues: List<SportLeague> = listOf(
        SportLeague("soccer/eng.1", "soccer", "eng.1", "Premier League"),
        SportLeague("soccer/uefa.champions", "soccer", "uefa.champions", "Champions League"),
        SportLeague("soccer/eng.fa", "soccer", "eng.fa", "FA Cup"),
        SportLeague("soccer/eng.2", "soccer", "eng.2", "EFL Championship"),
        SportLeague("australian-football/afl", "australian-football", "afl", "AFL"),
        SportLeague("rugby-league/3", "rugby-league", "3", "NRL"),
        SportLeague("soccer/aus.1", "soccer", "aus.1", "A-League"),
        SportLeague("racing/f1", "racing", "f1", "Formula 1"),
        SportLeague("basketball/nba", "basketball", "nba", "NBA"),
        SportLeague("football/nfl", "football", "nfl", "NFL"),
        SportLeague("baseball/mlb", "baseball", "mlb", "MLB"),
        SportLeague("hockey/nhl", "hockey", "nhl", "NHL"),
        SportLeague(INTERNATIONAL_TESTS_LEAGUE_ID, "cricket", "test", "International Test matches"),
        SportLeague(INTERNATIONAL_ODIS_LEAGUE_ID, "cricket", "odi", "International ODIs"),
        SportLeague(INTERNATIONAL_T20IS_LEAGUE_ID, "cricket", "t20i", "International T20s"),
        SportLeague("cricket/8048", "cricket", "8048", "IPL"),
        SportLeague("cricket/8044", "cricket", "8044", "Big Bash League"),
        SportLeague("cricket/19601", "cricket", "19601", "The Hundred"),
        SportLeague("cricket/8053", "cricket", "8053", "Vitality Blast"),
        SportLeague("cricket/8052", "cricket", "8052", "County Championship"),
        SportLeague("cricket/8679", "cricket", "8679", "PSL"),
        SportLeague("cricket/8623", "cricket", "8623", "CPL"),
        SportLeague("cricket/8654", "cricket", "8654", "Super Smash"),
    )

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

    /** Parses ESPN `site.api.espn.com/apis/site/v2/sports/{sport}/{slug}/scoreboard` JSON. */
    fun parseScoreboard(league: SportLeague, body: String): List<SportEvent> {
        val root = parseObject(body, "sports: couldn't parse scoreboard") ?: return emptyList()
        val events = (root["events"] as? JsonArray) ?: return emptyList()
        return events.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            parseEvent(league, obj)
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
            for (element in events) {
                val obj = element as? JsonObject ?: continue
                if (internationalFormat != null && !matchesInternationalFormat(obj, internationalFormat)) continue
                val parsed = parseEvent(league, obj) ?: continue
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

    /** The upcoming games in [saved] that came from the schedules of [dates], which couldn't be loaded. */
    fun savedGamesFor(saved: List<SportEvent>, dates: Collection<LocalDate>): List<SportEvent> {
        val days = dates.mapTo(HashSet()) { it.toString() }
        return saved.filter { it.state == SportEvent.State.UPCOMING && it.scheduleDate in days }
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
     * first and broadcaster / per-country league apps second. Sorted LIVE first, then soonest kickoff.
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
        val surfaced = mutableListOf<FollowedGame>()
        val seen = HashSet<String>()
        for (event in events) {
            if (event.state == SportEvent.State.FINAL) continue
            if (event.state == SportEvent.State.LIVE) {
                val anchorMillis = event.endMillis ?: event.startMillis
                val pastAnchor = nowMillis - anchorMillis
                val leagueChecked = checkedAtByLeague[event.leagueId] ?: 0L
                val sinceChecked = if (leagueChecked > 0L) nowMillis - leagueChecked else 0L
                if (pastAnchor > MAX_LIVE_AGE_MILLIS || sinceChecked > MAX_LIVE_STALE_MILLIS) continue
            }
            if (event.state == SportEvent.State.UPCOMING) {
                val until = event.startMillis - nowMillis
                if (until < -4L * 60 * 60 * 1000L || until > UPCOMING_WINDOW_MILLIS) continue
            }
            val match = matchFollowed(followed, event) ?: continue
            val dedupKey = "${event.leagueId}:${event.id}"
            if (!seen.add(dedupKey)) continue
            val channel = if (event.state == SportEvent.State.LIVE) matchLiveChannel(event, liveChannels) else null
            val option = if (channel == null) resolveWatchOption(event, watchable) else null
            surfaced += FollowedGame(event, match, liveChannel = channel, watchOption = option)
        }
        return surfaced.sortedWith(
            compareBy<FollowedGame> { it.event.state != SportEvent.State.LIVE }
                .thenBy { it.event.startMillis }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.event.name },
        )
    }

    /**
     * Filters previously resolved [games] against [remaining] follows without changing each game's
     * frozen opening target, updating [FollowedGame.followed] when another follow still covers it.
     */
    fun retainFollowed(games: List<FollowedGame>, remaining: List<FollowedSport>): List<FollowedGame> =
        games.mapNotNull { game ->
            val match = matchFollowed(remaining, game.event) ?: return@mapNotNull null
            if (match == game.followed) game else game.copy(followed = match)
        }

    /** Matches an event against Android TV's on-device EPG channels (current program title). */
    fun matchLiveChannel(event: SportEvent, channels: List<LiveChannel>): LiveChannel? {
        if (channels.isEmpty()) return null
        val home = event.homeTeamName?.let(::normalize)
        val away = event.awayTeamName?.let(::normalize)
        val fullName = normalize(event.name)
        val leagueNorm = normalize(event.leagueName)
        return channels.firstOrNull { ch ->
            val program = ch.nowPlaying?.let(::normalize) ?: return@firstOrNull false
            val bothTeams = !home.isNullOrBlank() && !away.isNullOrBlank() &&
                containsTeam(program, home) && containsTeam(program, away)
            val eventMatch = fullName.length >= 6 && program.contains(fullName)
            val raceMatch = home == null && away == null && leagueNorm.length >= 6 && program.contains(leagueNorm)
            bothTeams || eventMatch || raceMatch
        }
    }

    /**
     * Resolves the best installed streaming service (and Tellyport region if needed) for [event]:
     * 1. Explicit ESPN broadcast network names mapped to installed services.
     * 2. Per-country league broadcast defaults across home country and Tellyport regions.
     */
    fun resolveWatchOption(event: SportEvent, watchable: Watchable): WatchOption? {
        val candidateServiceIds = buildList {
            for (network in event.broadcasts) {
                addAll(servicesForBroadcast(network))
            }
        }.distinct()
        pickInstalledService(candidateServiceIds, watchable)?.let { return it }

        // Fall back to per-country league defaults: check home country first, then Tellyport regions.
        val countriesToCheck = buildList {
            add(watchable.home)
            watchable.appRegions.values.flatten().map { it.country }.distinct().forEach {
                if (it != watchable.home) add(it)
            }
        }
        for (country in countriesToCheck) {
            val defaults = leagueDefaults[event.leagueId to country].orEmpty()
            pickInstalledService(defaults, watchable, preferredCountry = country)?.let { return it }
        }
        return null
    }

    private fun pickInstalledService(
        serviceIds: List<String>,
        watchable: Watchable,
        preferredCountry: String? = null,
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
                if (servesHome && (preferredCountry == null || preferredCountry == watchable.home)) {
                    homeMatches += WatchOption(name, pkg, watchable.home, included = true)
                }
            } else {
                val matchingRegions = if (preferredCountry != null) {
                    regions.filter { it.country == preferredCountry }
                } else {
                    regions
                }
                for (region in matchingRegions) {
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

    private fun servicesForBroadcast(raw: String): List<String> {
        val name = raw.trim().lowercase()
        return when {
            "peacock" in name -> listOf("peacock")
            "paramount" in name || name == "cbs" -> listOf("paramount-us", "paramount-intl", "youtubetv", "fubo")
            "espn" in name || name == "abc" -> listOf("espn", "disney", "kayo", "youtubetv", "fubo")
            "sky sports" in name || name == "sky" -> listOf("now", "skygo")
            "tnt sports" in name || "discovery" in name -> listOf("discovery")
            "prime video" in name || "amazon" in name -> listOf("prime")
            "bbc" in name -> listOf("iplayer")
            "itv" in name -> listOf("itvx")
            "channel 4" in name -> listOf("channel4")
            "kayo" in name || "fox footy" in name || "fox league" in name || "fox cricket" in name || "fox sports" in name -> listOf("kayo", "foxtel")
            "stan" in name -> listOf("stan")
            "seven" in name || name == "7" || "7plus" in name || "7mate" in name -> listOf("7plus")
            "nine" in name || name == "9" || "9now" in name -> listOf("9now")
            "ten" in name || "10 bold" in name || "10 play" in name -> listOf("tenplay", "paramount-intl")
            "nbc" in name || "usa net" in name || name == "usa" -> listOf("peacock", "youtubetv", "fubo")
            "fox" in name || "fs1" in name || "fs2" in name -> listOf("youtubetv", "fubo")
            "tnt" in name || "tbs" in name || "trutv" in name -> listOf("hbomax", "youtubetv")
            "apple tv" in name -> listOf("appletv")
            else -> emptyList()
        }
    }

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
    )

    private fun matchFollowed(followed: List<FollowedSport>, event: SportEvent): FollowedSport? {
        // Prefer an explicit team follow over a whole-league follow so Hold OK unfollows the team.
        followed.firstOrNull {
            it.leagueId == event.leagueId && it.teamId != null &&
                (it.teamId == event.homeTeamId || it.teamId == event.awayTeamId)
        }?.let { return it }
        return followed.firstOrNull { it.leagueId == event.leagueId && it.teamId == null }
    }

    private fun parseEvent(league: SportLeague, obj: JsonObject): SportEvent? {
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
        val detail = if (league.sport == "cricket") {
            cricketStatusDetail(status, statusType)
        } else {
            statusType?.get("shortDetail")?.jsonPrimitive?.contentOrNull.orEmpty()
        }

        val competition = (obj["competitions"] as? JsonArray)?.firstOrNull() as? JsonObject
        val competitors = (competition?.get("competitors") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val home = competitors.firstOrNull { it["homeAway"]?.jsonPrimitive?.contentOrNull == "home" }
        val away = competitors.firstOrNull { it["homeAway"]?.jsonPrimitive?.contentOrNull == "away" }
        val homeTeam = home?.get("team") as? JsonObject
        val awayTeam = away?.get("team") as? JsonObject
        val homeScore = home?.get("score")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val awayScore = away?.get("score")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val scoreText = if (league.sport == "cricket") {
            cricketScoreText(state, homeTeam, homeScore, awayTeam, awayScore)
        } else {
            val awayFirst = " at " in name.lowercase() || " @ " in shortName
            if (state != SportEvent.State.UPCOMING && homeScore != null && awayScore != null) {
                if (awayFirst) "$awayScore - $homeScore" else "$homeScore - $awayScore"
            } else {
                null
            }
        }
        val broadcasts = parseBroadcasts(competition)

        return SportEvent(
            id = id,
            leagueId = league.id,
            leagueName = league.name,
            name = name,
            shortName = shortName,
            homeTeamId = (homeTeam?.get("id") as? JsonPrimitive)?.contentOrNull,
            homeTeamName = teamDisplayName(homeTeam, league.sport),
            awayTeamId = (awayTeam?.get("id") as? JsonPrimitive)?.contentOrNull,
            awayTeamName = teamDisplayName(awayTeam, league.sport),
            startMillis = startMillis,
            endMillis = endMillis,
            state = state,
            statusDetail = detail,
            scoreText = scoreText,
            broadcasts = broadcasts,
        )
    }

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

    private fun cricketStatusDetail(status: JsonObject?, statusType: JsonObject?): String {
        val session = (status?.get("session") as? JsonPrimitive)?.contentOrNull
            ?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() }
        val desc = (statusType?.get("description") as? JsonPrimitive)?.contentOrNull
            ?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() !in setOf("live", "scheduled", "result") }
        val parts = listOfNotNull(session, desc)
        if (parts.isNotEmpty()) return parts.joinToString(" · ")
        val shortDetail = (statusType?.get("shortDetail") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        return if (shortDetail.equals("live", ignoreCase = true)) "" else shortDetail
    }

    private fun cricketScoreText(
        state: SportEvent.State,
        homeTeam: JsonObject?,
        homeScore: String?,
        awayTeam: JsonObject?,
        awayScore: String?,
    ): String? {
        if (state == SportEvent.State.UPCOMING) return null
        val compactHome = homeScore?.let(::compactCricketScore)
        val compactAway = awayScore?.let(::compactCricketScore)
        val homePart = compactHome?.let { score ->
            val label = teamShortCode(homeTeam)
            if (label != null) "$label $score" else score
        }
        val awayPart = compactAway?.let { score ->
            val label = teamShortCode(awayTeam)
            if (label != null) "$label $score" else score
        }
        return listOfNotNull(homePart, awayPart).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** Keeps cricket scores compact enough that the watch service remains visible on GameCard. */
    private fun compactCricketScore(raw: String): String {
        val withoutOvers = raw.substringBefore('(').trim()
        val latestInnings = withoutOvers.substringAfterLast('&').trim()
        return latestInnings.ifEmpty { withoutOvers.ifEmpty { raw.trim() } }
    }

    private fun teamShortCode(team: JsonObject?): String? =
        (team?.get("abbreviation") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: (team?.get("shortDisplayName") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun teamDisplayName(team: JsonObject?, sport: String): String? {
        val display = (team?.get("displayName") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val short = (team?.get("shortDisplayName") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        if (sport != "cricket") return short ?: display
        val abbr = (team?.get("abbreviation") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        // Cricket often sets shortDisplayName to the 2-3 letter abbreviation ("AUS", "SS"); prefer
        // displayName so EPG program matching sees "Australia" or "Sydney Sixers".
        return if (short != null && !short.equals(abbr, ignoreCase = true)) short else display ?: short
    }

    private fun parseBroadcasts(competition: JsonObject?): List<String> {
        if (competition == null) return emptyList()
        val names = linkedSetOf<String>()
        (competition["broadcasts"] as? JsonArray)?.forEach { b ->
            ((b as? JsonObject)?.get("names") as? JsonArray)?.forEach { n ->
                n.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() }?.let(names::add)
            }
        }
        (competition["geoBroadcasts"] as? JsonArray)?.forEach { b ->
            val media = (b as? JsonObject)?.get("media") as? JsonObject
            media?.get("shortName")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let(names::add)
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
