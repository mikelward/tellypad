package tv.tellypad

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import tv.tellypad.core.SportEvent
import tv.tellypad.core.Sports
import tv.tellypad.data.EspnSportsSource

class EspnSportsSourceTest {
    @Test
    fun `requests ESPN scoreboard and teams endpoints and parses responses`() = runTest {
        val urls = mutableListOf<String>()
        val fixedToday = java.time.LocalDate.of(2026, 12, 25)
        val source = object : EspnSportsSource(today = { fixedToday }) {
            override fun fetch(address: String): String {
                urls += address
                return if (address.contains("/teams")) {
                    """{"sports":[{"leagues":[{"teams":[{"team":{"id":"359","displayName":"Arsenal","abbreviation":"ARS"}}]}]}]}"""
                } else {
                    """{"leagues":[{"calendarType":"day","calendarIsWhitelist":true,"calendar":["2026-12-25T08:00Z"]}],"events":[{"id":"1","name":"Arsenal at Chelsea","shortName":"ARS @ CHE","date":"2026-12-25T15:00:00Z","status":{"type":{"state":"in","shortDetail":"67'"}},"competitions":[{"competitors":[{"homeAway":"home","score":"1","team":{"id":"363","shortDisplayName":"Chelsea"}},{"homeAway":"away","score":"2","team":{"id":"359","shortDisplayName":"Arsenal"}}]}]}]}"""
                }
            }
        }

        val epl = Sports.league("soccer/eng.1")!!
        val events = source.scoreboard(epl)
        val teams = source.teams(epl)

        assertEquals(
            listOf(
                "https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/scoreboard",
                "https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/scoreboard?dates=20261225&limit=100",
                "https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/teams?limit=100",
            ),
            urls,
        )
        assertEquals(1, events.size)
        assertEquals(SportEvent.State.LIVE, events.single().state)
        assertEquals(listOf("Arsenal"), teams.map { it.name })
    }

    @Test
    fun `asks once for the current games`() = runTest {
        val urls = mutableListOf<String>()
        val source = object : EspnSportsSource() {
            override fun fetch(address: String): String {
                urls += address.substringAfter("/sports/")
                return """{"events":[${game("1", "2026-12-26T17:00Z", "in")}]}"""
            }
        }
        assertEquals(listOf("1"), source.current(Sports.league("basketball/nba")!!).map { it.id })
        source.current(Sports.league("cricket/8044")!!)
        source.current(Sports.league(Sports.INTERNATIONAL_TESTS_LEAGUE_ID)!!)
        assertEquals(listOf("basketball/nba/scoreboard", "cricket/8044/scoreboard", "cricket/scorepanel"), urls)
    }

    @Test
    fun `asks for each game day, keeping saved games for one that fails`() = runTest {
        val urls = mutableListOf<String>()
        var failing = false
        val source = object : EspnSportsSource(today = { java.time.LocalDate.of(2026, 12, 26) }) {
            override fun fetch(address: String): String {
                urls += address.substringAfterLast('/')
                return when {
                    address.endsWith("/scoreboard") ->
                        """{"leagues":[{"calendarType":"day","calendarIsWhitelist":true,"calendar":["2026-12-26T08:00Z","2026-12-29T08:00Z","2027-02-01T08:00Z"]}],"events":[${game("today", "2026-12-26T17:00Z", if (failing) "in" else "pre")}]}"""
                    failing -> throw java.io.IOException("ESPN returned 500")
                    "dates=20261226" in address -> """{"events":[${game("today", "2026-12-26T17:00Z")}]}"""
                    else -> """{"events":[${game("next", "2026-12-29T20:00Z")}]}"""
                }
            }
        }
        val nba = Sports.league("basketball/nba")!!
        val saved = source.scoreboard(nba)

        assertEquals(
            listOf(
                "scoreboard",
                "scoreboard?dates=20261226&limit=100",
                "scoreboard?dates=20261229&limit=100",
            ),
            urls,
        )
        assertEquals(listOf("today", "next"), saved.map { it.id })

        failing = true
        val events = source.scoreboard(nba, saved)
        assertEquals(listOf("today", "next"), events.map { it.id })
        assertEquals(SportEvent.State.LIVE, events.first().state)
    }

    @Test
    fun `asks for whole months where the calendar is in rounds, keeping saved games for one that fails`() = runTest {
        val urls = mutableListOf<String>()
        var failing = false
        val source = object : EspnSportsSource(today = { java.time.LocalDate.of(2027, 3, 26) }) {
            override fun fetch(address: String): String {
                urls += address.substringAfterLast('/')
                return when {
                    "dates=202703" in address ->
                        """{"events":[${game("long over", "2027-03-17T08:30Z", "post")},${game("this round", "2027-03-28T04:00Z")}]}"""
                    "dates=202704" in address && failing -> throw java.io.IOException("ESPN returned 500")
                    "dates=202704" in address ->
                        """{"events":[${game("next round", "2027-04-01T08:30Z")},${game("weeks away", "2027-04-20T08:30Z")}]}"""
                    else ->
                        """{"leagues":[{"calendarType":"list","calendarIsWhitelist":true,"calendar":[{"label":"Regular Season","entries":[{"label":"Week 1"}]}]}],"events":[]}"""
                }
            }
        }
        val afl = Sports.league("australian-football/afl")!!
        val saved = source.scoreboard(afl)

        assertEquals(listOf("scoreboard", "scoreboard?dates=202703&limit=100", "scoreboard?dates=202704&limit=100"), urls)
        assertEquals(listOf("this round", "next round"), saved.map { it.id })

        failing = true
        assertEquals(listOf("this round", "next round"), source.scoreboard(afl, saved).map { it.id })

        // Older versions saved these games by day.
        val savedByDay = saved.map { it.copy(scheduleDate = if (it.id == "next round") "2027-04-01" else "2027-03-28") }
        assertEquals(listOf("this round", "next round"), source.scoreboard(afl, savedByDay).map { it.id })
    }

    @Test
    fun `asks by day if ESPN stops taking a range of dates for a sport that had them`() = runTest {
        val urls = mutableListOf<String>()
        val source = object : EspnSportsSource(today = { java.time.LocalDate.of(2026, 12, 26) }) {
            override fun fetch(address: String): String {
                urls += address.substringAfterLast('/')
                if ("dates=20261225-20270102" in address) throw java.io.IOException("ESPN returned 400")
                return """{"leagues":[{"calendarType":"day","calendarIsWhitelist":true,"calendar":["2026-12-29T08:00Z"]}],"events":[]}"""
            }
        }
        source.scoreboard(Sports.league("tennis/atp")!!)

        assertEquals(
            listOf("scoreboard?dates=20261225-20270102&limit=100", "scoreboard", "scoreboard?dates=20261229&limit=100"),
            urls,
        )
    }

    @Test
    fun `fetches cricket league scoreboard with calendar lookahead and standings teams`() = runTest {
        val urls = mutableListOf<String>()
        val fixedToday = java.time.LocalDate.of(2026, 12, 26)
        val source = object : EspnSportsSource(today = { fixedToday }) {
            override fun fetch(address: String): String {
                urls += address
                return when {
                    address.endsWith("/standings") ->
                        """{"children":[{"standings":{"entries":[{"team":{"id":"509670","displayName":"Perth Scorchers","abbreviation":"PS"}}]}}]}"""
                    address.endsWith("dates=20261228") ->
                        """{"events":[{"id":"202","name":"Brisbane Heat v Adelaide Strikers","date":"2026-12-28T08:15Z","status":{"type":{"state":"pre","shortDetail":"Scheduled"}},"competitions":[{"competitors":[{"homeAway":"home","team":{"id":"509668","displayName":"Brisbane Heat","abbreviation":"BH"}},{"homeAway":"away","team":{"id":"509667","displayName":"Adelaide Strikers","abbreviation":"AS"}}]}]}]}"""
                    else ->
                        """{"leagues":[{"calendar":["2026-12-26T00:00:00Z","2026-12-28T00:00:00Z","2027-01-10T00:00:00Z"]}],"events":[{"id":"201","name":"Perth Scorchers v Melbourne Stars","date":"2026-12-26T10:15Z","status":{"type":{"state":"in","description":"Live","shortDetail":"Live"}},"competitions":[{"competitors":[{"homeAway":"home","score":"","team":{"id":"509670","displayName":"Perth Scorchers","abbreviation":"PS"}},{"homeAway":"away","score":"116/2 (13.3/20 ov)","team":{"id":"509672","displayName":"Melbourne Stars","abbreviation":"MS"}}]}]}]}"""
                }
            }
        }

        val bbl = Sports.league("cricket/8044")!!
        val events = source.scoreboard(bbl)
        val teams = source.teams(bbl)

        assertEquals(
            listOf(
                "https://site.api.espn.com/apis/site/v2/sports/cricket/8044/scoreboard",
                "https://site.api.espn.com/apis/site/v2/sports/cricket/8044/scoreboard?dates=20261228",
                "https://site.api.espn.com/apis/v2/sports/cricket/8044/standings",
            ),
            urls,
        )
        assertEquals(listOf("201", "202"), events.map { it.id })
        assertEquals(listOf("Perth Scorchers"), teams.map { it.name })
    }

    @Test
    fun `fetches 7-day scorepanel once across International Tests, ODIs, and T20s and expires cache`() = runTest {
        val urls = mutableListOf<String>()
        val fixedToday = java.time.LocalDate.of(2026, 12, 26)
        var clock = 10_000L
        val source = object : EspnSportsSource(today = { fixedToday }, nowMillis = { clock }) {
            override fun fetch(address: String): String {
                urls += address
                return when {
                    address.endsWith("/scorepanel") ->
                        """{"scores":[{"events":[{"id":"1528713","name":"Australia v New Zealand","date":"2026-12-25T23:30Z","endDate":"2026-12-30T23:59Z","status":{"session":"Day 1","type":{"state":"in","description":"Stumps","shortDetail":"Live"}},"competitions":[{"class":{"internationalClassId":"1","eventType":"Test","name":"Test matches"},"competitors":[{"homeAway":"home","score":"81/3 (29 ov)","team":{"id":"2","displayName":"Australia","abbreviation":"AUS"}},{"homeAway":"away","score":"","team":{"id":"5","displayName":"New Zealand","abbreviation":"NZ"}}]}]}]}]}"""
                    address.endsWith("dates=20261227") ->
                        """{"scores":[{"events":[{"id":"1529100","name":"India v Sri Lanka","date":"2026-12-27T13:30Z","status":{"type":{"state":"pre","shortDetail":"Scheduled"}},"competitions":[{"class":{"internationalClassId":"3","eventType":"T20","name":"Twenty20 Internationals"},"competitors":[{"homeAway":"home","team":{"id":"6","displayName":"India","abbreviation":"IND"}},{"homeAway":"away","team":{"id":"8","displayName":"Sri Lanka","abbreviation":"SL"}}]}]}]}]}"""
                    address.endsWith("dates=20261229") ->
                        """{"scores":[{"events":[{"id":"1529001","name":"India v England","date":"2026-12-29T08:00Z","status":{"type":{"state":"pre","shortDetail":"Scheduled"}},"competitions":[{"class":{"internationalClassId":"2","eventType":"ODI","name":"One-Day Internationals"},"competitors":[{"homeAway":"home","team":{"id":"6","displayName":"India","abbreviation":"IND"}},{"homeAway":"away","team":{"id":"1","displayName":"England","abbreviation":"ENG"}}]}]}]}]}"""
                    else -> """{"scores":[]}"""
                }
            }
        }

        val tests = Sports.league(Sports.INTERNATIONAL_TESTS_LEAGUE_ID)!!
        val odis = Sports.league(Sports.INTERNATIONAL_ODIS_LEAGUE_ID)!!
        val t20is = Sports.league(Sports.INTERNATIONAL_T20IS_LEAGUE_ID)!!

        val testEvents = source.scoreboard(tests)
        val odiEvents = source.scoreboard(odis)
        val t20iEvents = source.scoreboard(t20is)

        // All three formats share the same 8 scorepanel requests (today + 7 days) without refetching.
        assertEquals(8, urls.size)
        assertEquals("https://site.api.espn.com/apis/site/v2/sports/cricket/scorepanel", urls.first())
        assertEquals("https://site.api.espn.com/apis/site/v2/sports/cricket/scorepanel?dates=20270102", urls.last())
        assertEquals(listOf("1528713"), testEvents.map { it.id })
        assertEquals(listOf("1529001"), odiEvents.map { it.id })
        assertEquals(listOf("1529100"), t20iEvents.map { it.id })

        // After TTL expires, scorepanel entries are evicted and refetched.
        clock += 60_001L
        source.scoreboard(tests)
        assertEquals(16, urls.size)

        val odiTeams = source.teams(odis)
        assertEquals(12, odiTeams.size)
        assertEquals(Sports.INTERNATIONAL_ODIS_LEAGUE_ID, odiTeams.first { it.id == "1" }.leagueId)
    }

    @Test(expected = java.io.IOException::class)
    fun `propagates IOException when a scorepanel day fails so cached live matches are preserved`() = runTest {
        val fixedToday = java.time.LocalDate.of(2026, 12, 26)
        val source = object : EspnSportsSource(today = { fixedToday }) {
            override fun fetch(address: String): String {
                if (address.endsWith("/scorepanel")) throw java.io.IOException("ESPN returned 503")
                return """{"scores":[]}"""
            }
        }
        source.scoreboard(Sports.league(Sports.INTERNATIONAL_TESTS_LEAGUE_ID)!!)
    }

    private fun game(id: String, date: String, state: String = "pre") =
        """{"id":"$id","name":"Australia v New Zealand","date":"$date","status":{"type":{"state":"$state"}},"competitions":[{"class":{"internationalClassId":"1","eventType":"Test"},"competitors":[]}]}"""

    @Test
    fun `a later scorepanel day that fails keeps its saved games and still updates today's`() = runTest {
        val tests = Sports.league(Sports.INTERNATIONAL_TESTS_LEAGUE_ID)!!
        var failing = false
        var clock = 0L
        val source = object : EspnSportsSource(
            today = { java.time.LocalDate.of(2026, 12, 26) },
            nowMillis = { clock },
        ) {
            override fun fetch(address: String): String = when {
                address.endsWith("/scorepanel") ->
                    """{"scores":[{"events":[${game("today", "2026-12-26T10:00Z", if (failing) "in" else "pre")}]}]}"""
                failing && address.endsWith("dates=20261228") -> throw java.io.IOException("ESPN returned 404")
                address.endsWith("dates=20261228") ->
                    // ESPN's 28 December runs into the 29th in UTC.
                    """{"scores":[{"events":[${game("evening", "2026-12-28T10:00Z")},${game("night", "2026-12-29T01:00Z")}]}]}"""
                address.endsWith("dates=20261229") && !failing ->
                    """{"scores":[{"events":[${game("called off", "2026-12-29T10:00Z")}]}]}"""
                else -> """{"scores":[]}"""
            }
        }
        val saved = source.scoreboard(tests)
        assertEquals(listOf("today", "evening", "night", "called off"), saved.map { it.id })

        failing = true
        clock = 60_001L
        val events = source.scoreboard(tests, saved)

        // The 29th did load, without its game, so that one goes.
        assertEquals(listOf("today", "evening", "night"), events.map { it.id })
        assertEquals(tv.tellypad.core.SportEvent.State.LIVE, events.first().state)
    }

    @Test
    fun `a later calendar day that fails keeps its saved games and still updates today's`() = runTest {
        val bigBash = Sports.league("cricket/8044")!!
        var failing = false
        val source = object : EspnSportsSource(today = { java.time.LocalDate.of(2026, 12, 26) }) {
            override fun fetch(address: String): String = when {
                address.endsWith("/scoreboard") ->
                    """{"leagues":[{"calendar":["2026-12-28T00:00Z"]}],"events":[${game("today", "2026-12-26T10:00Z", if (failing) "in" else "pre")}]}"""
                failing -> throw java.io.IOException("ESPN returned 500")
                else -> """{"events":[${game("next", "2026-12-28T10:00Z")}]}"""
            }
        }
        val saved = source.scoreboard(bigBash)
        failing = true
        val events = source.scoreboard(bigBash, saved)

        assertEquals(listOf("today", "next"), events.map { it.id })
        assertEquals(tv.tellypad.core.SportEvent.State.LIVE, events.first().state)
    }

    @Test
    fun `combines ATP and WTA scoreboards for Grand Slams and returns no teams`() = runTest {
        val urls = mutableListOf<String>()
        val fixedToday = java.time.LocalDate.of(2026, 7, 12)
        val source = object : EspnSportsSource(today = { fixedToday }) {
            override fun fetch(address: String): String {
                urls += address
                return if (address.contains("/tennis/atp/")) {
                    """{"events":[{"id":"wimb","name":"Wimbledon","groupings":[{"competitions":[{"id":"m1","date":"2026-07-12T13:00Z","status":{"type":{"state":"in","shortDetail":"Live"}},"competitors":[{"homeAway":"home","athlete":{"displayName":"Carlos Alcaraz"}},{"homeAway":"away","athlete":{"displayName":"Jannik Sinner"}}]}]}]}]}"""
                } else {
                    """{"events":[{"id":"wimb","name":"Wimbledon","groupings":[{"competitions":[{"id":"w1","date":"2026-07-12T15:00Z","status":{"type":{"state":"pre","shortDetail":"Scheduled"}},"competitors":[{"homeAway":"home","athlete":{"displayName":"Iga Swiatek"}},{"homeAway":"away","athlete":{"displayName":"Coco Gauff"}}]}]}]}]}"""
                }
            }
        }

        val slams = Sports.league(Sports.TENNIS_GRAND_SLAMS_LEAGUE_ID)!!
        val events = source.scoreboard(slams)
        assertEquals(
            listOf(
                "https://site.api.espn.com/apis/site/v2/sports/tennis/atp/scoreboard?dates=20260711-20260719&limit=100",
                "https://site.api.espn.com/apis/site/v2/sports/tennis/wta/scoreboard?dates=20260711-20260719&limit=100",
            ),
            urls,
        )
        assertEquals(listOf("m1", "w1"), events.map { it.id })
        assertEquals(emptyList<tv.tellypad.core.SportTeam>(), source.teams(slams))
    }
}
