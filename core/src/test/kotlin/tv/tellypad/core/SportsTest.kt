package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SportsTest {
    private val epl = Sports.league("soccer/eng.1")!!
    private val afl = Sports.league("australian-football/afl")!!

    @Test
    fun `parses ESPN scoreboard events with live score, upcoming kickoff, and broadcasts`() {
        val body = """
            {
              "events": [
                {
                  "id": "701",
                  "name": "Arsenal at Chelsea",
                  "shortName": "ARS @ CHE",
                  "date": "2026-12-25T15:00:00Z",
                  "status": {"type": {"state": "in", "shortDetail": "67'"}},
                  "competitions": [{
                    "competitors": [
                      {"homeAway": "home", "score": "1", "team": {"id": "363", "shortDisplayName": "Chelsea"}},
                      {"homeAway": "away", "score": "2", "team": {"id": "359", "shortDisplayName": "Arsenal"}}
                    ],
                    "broadcasts": [{"names": ["Peacock"]}],
                    "geoBroadcasts": [{"media": {"shortName": "Sky Sports Main Event"}}]
                  }]
                },
                {
                  "id": "702",
                  "name": "Liverpool at Everton",
                  "shortName": "LIV @ EVE",
                  "date": "2026-12-27T17:30:00Z",
                  "status": {"type": {"state": "pre", "shortDetail": "Sun 17:30"}},
                  "competitions": [{
                    "competitors": [
                      {"homeAway": "home", "team": {"id": "368", "shortDisplayName": "Everton"}},
                      {"homeAway": "away", "team": {"id": "364", "shortDisplayName": "Liverpool"}}
                    ]
                  }]
                }
              ]
            }
        """.trimIndent()

        val events = Sports.parseScoreboard(epl, body)
        assertEquals(2, events.size)
        val live = events[0]
        assertEquals(SportEvent.State.LIVE, live.state)
        assertEquals("67'", live.statusDetail)
        assertEquals("2 - 1", live.scoreText)
        assertEquals(listOf("Peacock", "Sky Sports Main Event"), live.broadcasts)

        val upcoming = events[1]
        assertEquals(SportEvent.State.UPCOMING, upcoming.state)
        assertNull(upcoming.scoreText)
    }

    @Test
    fun `parses ESPN teams list sorted alphabetically`() {
        val body = """
            {
              "sports": [{
                "leagues": [{
                  "teams": [
                    {"team": {"id": "364", "displayName": "Liverpool", "abbreviation": "LIV"}},
                    {"team": {"id": "359", "displayName": "Arsenal", "abbreviation": "ARS"}}
                  ]
                }]
              }]
            }
        """.trimIndent()
        val teams = Sports.parseTeams(epl, body)
        assertEquals(listOf("Arsenal", "Liverpool"), teams.map { it.name })
        assertEquals(listOf("ARS", "LIV"), teams.map { it.abbreviation })
    }

    @Test
    fun `prefers local EPG channel, then broadcaster match, then per-country league default`() {
        val now = Instant.parse("2026-12-25T15:30:00Z").toEpochMilli()
        val liveEpl = SportEvent(
            id = "1",
            leagueId = epl.id,
            leagueName = epl.name,
            name = "Arsenal at Chelsea",
            shortName = "ARS @ CHE",
            homeTeamId = "363",
            homeTeamName = "Chelsea",
            awayTeamId = "359",
            awayTeamName = "Arsenal",
            startMillis = Instant.parse("2026-12-25T15:00:00Z").toEpochMilli(),
            state = SportEvent.State.LIVE,
            statusDetail = "67'",
            scoreText = "1 - 2",
            broadcasts = listOf("Peacock"),
        )
        val upcomingAfl = SportEvent(
            id = "2",
            leagueId = afl.id,
            leagueName = afl.name,
            name = "Collingwood vs Carlton",
            shortName = "COL vs CAR",
            homeTeamId = "10",
            homeTeamName = "Collingwood",
            awayTeamId = "11",
            awayTeamName = "Carlton",
            startMillis = Instant.parse("2026-12-27T08:00:00Z").toEpochMilli(),
            state = SportEvent.State.UPCOMING,
            broadcasts = emptyList(),
        )
        val epgChannel = LiveChannel(
            id = 99L,
            number = "401",
            name = "Sky Sports Premier League",
            nowPlaying = "Live: Chelsea vs Arsenal",
        )
        val watchable = Watchable(
            home = "GB",
            packages = mapOf(
                "peacock" to "com.peacocktv.peacockandroid",
                "kayo" to "au.com.kayosports.tv",
            ),
            names = mapOf(
                "com.peacocktv.peacockandroid" to "Peacock",
                "au.com.kayosports.tv" to "Kayo Sports",
            ),
            appRegions = mapOf(
                "com.peacocktv.peacockandroid" to listOf(AppRegion("US", "New York", "ny")),
                "au.com.kayosports.tv" to listOf(AppRegion("AU", "Sydney", "syd")),
            ),
        )
        val followed = listOf(
            FollowedSport(epl.id, epl.name, teamId = "359", teamName = "Arsenal"),
            FollowedSport(afl.id, afl.name),
        )

        val games = Sports.games(followed, listOf(upcomingAfl, liveEpl), watchable, listOf(epgChannel), now)
        assertEquals(2, games.size)
        // LIVE game comes first and matches the local EPG channel.
        assertEquals("1", games[0].event.id)
        assertEquals(epgChannel, games[0].liveChannel)
        assertNull(games[0].watchOption)

        // Upcoming AFL game has no ESPN broadcaster, so AU league default maps to Kayo Sports (Sydney).
        assertEquals("2", games[1].event.id)
        assertNull(games[1].liveChannel)
        assertEquals("Kayo Sports", games[1].watchOption?.serviceName)
        assertEquals("Sydney", games[1].watchOption?.regionName)
        assertEquals("syd", games[1].watchOption?.profileId)

        // Without EPG channel, the EPL game resolves Peacock (New York) from ESPN broadcasts.
        val withoutEpg = Sports.games(followed, listOf(liveEpl), watchable, emptyList(), now)
        assertEquals("Peacock", withoutEpg.single().watchOption?.serviceName)
        assertEquals("New York", withoutEpg.single().watchOption?.regionName)

        // Upcoming fixtures must not match a currently-airing EPG channel (e.g. a replay).
        val replayChannel = LiveChannel(100L, "504", "Fox Footy", nowPlaying = "Replay: Collingwood vs Carlton")
        val upcomingWithReplay = Sports.games(followed, listOf(upcomingAfl), watchable, listOf(replayChannel), now)
        assertNull(upcomingWithReplay.single().liveChannel)
        assertEquals("Kayo Sports", upcomingWithReplay.single().watchOption?.serviceName)
    }

    @Test
    fun `toggle, unfollow, and refresh interval behave as expected`() {
        val arsenal = FollowedSport(epl.id, epl.name, teamId = "359", teamName = "Arsenal")
        val added = Sports.toggle(emptyList(), arsenal)
        assertTrue(Sports.isFollowed(added, arsenal.key))
        assertTrue(Sports.toggle(added, arsenal).isEmpty())
        assertTrue(Sports.unfollow(added, arsenal.key).isEmpty())

        assertFalse(Sports.needsRefresh(1_000L, 1_000L + Sports.REFRESH_INTERVAL_MILLIS - 1))
        assertTrue(Sports.needsRefresh(1_000L, 1_000L + Sports.REFRESH_INTERVAL_MILLIS))
        assertTrue(Sports.needsRefresh(0L, 1_000L))
    }

    @Test
    fun `retainFollowed keeps games covered by a remaining league follow and updates Unfollow target`() {
        val arsenal = FollowedSport(epl.id, epl.name, teamId = "359", teamName = "Arsenal")
        val league = FollowedSport(epl.id, epl.name)
        val game = FollowedGame(
            event = SportEvent(
                id = "1",
                leagueId = epl.id,
                leagueName = epl.name,
                name = "Arsenal at Chelsea",
                homeTeamId = "363",
                awayTeamId = "359",
                startMillis = 1_000L,
                state = SportEvent.State.LIVE,
            ),
            followed = arsenal,
            liveChannel = LiveChannel(99L, "401", "Sky Sports"),
        )

        val retained = Sports.retainFollowed(listOf(game), remaining = listOf(league))
        assertEquals(1, retained.size)
        assertEquals(league, retained.single().followed)
        assertEquals(game.liveChannel, retained.single().liveChannel)

        assertTrue(Sports.retainFollowed(listOf(game), remaining = emptyList()).isEmpty())
    }

    @Test
    fun `suppresses stale cached LIVE events after max age or stale refresh`() {
        val kickoff = Instant.parse("2026-12-25T15:00:00Z").toEpochMilli()
        val liveEvent = SportEvent(
            id = "1",
            leagueId = epl.id,
            leagueName = epl.name,
            name = "Arsenal at Chelsea",
            homeTeamId = "363",
            awayTeamId = "359",
            startMillis = kickoff,
            state = SportEvent.State.LIVE,
            statusDetail = "67'",
            scoreText = "2 - 1",
        )
        val followed = listOf(FollowedSport(epl.id, epl.name))
        val watchable = Watchable(home = "GB")

        // Freshly checked and within 4h of kickoff -> shown.
        val freshNow = kickoff + 60 * 60 * 1000L
        assertEquals(1, Sports.games(followed, listOf(liveEvent), watchable, emptyList(), freshNow, checkedAtByLeague = mapOf(epl.id to freshNow - 5 * 60 * 1000L)).size)

        // Checked more than 1h ago -> suppressed.
        val staleCheck = freshNow - Sports.MAX_LIVE_STALE_MILLIS - 1L
        assertTrue(Sports.games(followed, listOf(liveEvent), watchable, emptyList(), freshNow, checkedAtByLeague = mapOf(epl.id to staleCheck)).isEmpty())

        // More than 4h past kickoff -> suppressed even if checked recently.
        val nextDay = kickoff + Sports.MAX_LIVE_AGE_MILLIS + 1L
        assertTrue(Sports.games(followed, listOf(liveEvent), watchable, emptyList(), nextDay, checkedAtByLeague = mapOf(epl.id to nextDay)).isEmpty())
    }

    @Test
    fun `honors Service servesCountry when resolving broadcaster candidates`() {
        val ucl = Sports.league("soccer/uefa.champions")!!
        val event = SportEvent(
            id = "9",
            leagueId = ucl.id,
            leagueName = ucl.name,
            name = "Real Madrid vs Bayern",
            startMillis = Instant.parse("2026-12-26T20:00:00Z").toEpochMilli(),
            state = SportEvent.State.UPCOMING,
            broadcasts = listOf("CBS"),
        )
        val watchable = Watchable(
            home = "GB",
            packages = mapOf(
                "paramount-us" to "com.cbs.ott",
                "paramount-intl" to "com.cbs.ca",
            ),
            names = mapOf(
                "com.cbs.ott" to "Paramount+ (US)",
                "com.cbs.ca" to "Paramount+",
            ),
        )
        val option = Sports.resolveWatchOption(event, watchable)
        assertEquals("com.cbs.ca", option?.packageName)
        assertEquals("GB", option?.country)
    }
}
