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
        assertEquals(listOf("Peacock", "Sky Sports Main Event"), live.broadcasts)

        val upcoming = events[1]
        assertEquals(SportEvent.State.UPCOMING, upcoming.state)
    }

    @Test
    fun `finds badges and logos, those for dark backgrounds first, only on ESPN's image server`() {
        fun game(league: String, logos: String, home: String, away: String) = Sports.parseScoreboard(
            Sports.league(league)!!,
            """
            {"leagues": [{"logos": [$logos]}], "events": [{
              "id": "1", "name": "A v B", "date": "2026-12-27T14:00Z",
              "status": {"type": {"state": "in"}},
              "competitions": [{"competitors": [
                {"homeAway": "home", "team": {"id": "1", $home}},
                {"homeAway": "away", "team": {"id": "2", $away}}
              ]}]
            }]}
            """.trimIndent(),
        ).single()
        val images = "https://a.espncdn.com/i"

        val football = game(
            "soccer/eng.1",
            """{"href": "$images/leaguelogos/soccer/500/23.png", "rel": ["full", "default"]},
               {"href": "http://a.espncdn.com/i/leaguelogos/soccer/500-dark/23.png", "rel": ["full", "dark"]}""",
            """"logo": "$images/teamlogos/soccer/500/388.png"""",
            """"logo": "https://example.com/i/teamlogos/soccer/500/363.png"""",
        )
        assertEquals(
            listOf("$images/teamlogos/soccer/500-dark/388.png", "$images/teamlogos/soccer/500/388.png"),
            football.homeLogos,
        )
        assertEquals(emptyList<String>(), football.awayLogos)
        assertEquals(
            listOf("$images/leaguelogos/soccer/500-dark/23.png", "$images/leaguelogos/soccer/500/23.png"),
            football.leagueLogos,
        )

        val cricket = game(
            Sports.INTERNATIONAL_TESTS_LEAGUE_ID,
            "",
            """"logo": "$images/teamlogos/cricket/500/2.png", "logoDark": """"",
            """"logo": "$images/teamlogos/cricket/500/5.png", "logoDark": "$images/teamlogos/cricket/500-dark/5.png"""",
        )
        assertEquals(listOf("$images/teamlogos/cricket/500/2.png"), cricket.homeLogos)
        assertEquals(
            listOf("$images/teamlogos/cricket/500-dark/5.png", "$images/teamlogos/cricket/500/5.png"),
            cricket.awayLogos,
        )
        assertEquals(
            listOf("https://a.espncdn.com/redesign/assets/img/icons/ESPN-icon-cricket.png"),
            cricket.leagueLogos,
        )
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
    fun `suppresses LIVE events after max age, and shows only the start time until a stale one is checked`() {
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
        )
        val followed = listOf(FollowedSport(epl.id, epl.name))
        val watchable = Watchable(home = "GB")

        // Freshly checked and within 4h of kickoff -> shown.
        val freshNow = kickoff + 60 * 60 * 1000L
        assertEquals(1, Sports.games(followed, listOf(liveEvent), watchable, emptyList(), freshNow, checkedAtByLeague = mapOf(epl.id to freshNow - 5 * 60 * 1000L)).size)

        // Checked more than 1h ago -> its card is there, but doesn't say it's live until it's checked.
        val staleCheck = freshNow - Sports.MAX_LIVE_STALE_MILLIS - 1L
        val stopped = liveEvent.copy(id = "2", stumps = SportEvent.Stumps(1))
        val stale = Sports.games(followed, listOf(liveEvent, stopped), watchable, emptyList(), freshNow, mapOf(epl.id to staleCheck))
        assertEquals(listOf(SportEvent.State.UPCOMING, SportEvent.State.UPCOMING), stale.map { it.event.state })
        assertTrue(stale.all { it.event.stumps == null })
        fun updated(checkedAt: Long) =
            Sports.asKnown(Sports.updateGames(stale, listOf(liveEvent, stopped), mapOf(epl.id to checkedAt)), freshNow).map { it.event }
        assertEquals("Still not checked", stale.map { it.event }, updated(staleCheck))
        assertEquals(listOf(liveEvent, stopped), updated(freshNow))

        // More than 4h past kickoff -> suppressed even if checked recently.
        val nextDay = kickoff + Sports.MAX_LIVE_AGE_MILLIS + 1L
        assertTrue(Sports.games(followed, listOf(liveEvent), watchable, emptyList(), nextDay, checkedAtByLeague = mapOf(epl.id to nextDay)).isEmpty())
    }

    private fun game(leagueId: String, vararg broadcasts: String): SportEvent {
        val league = Sports.league(leagueId)!!
        return SportEvent(
            id = "9",
            leagueId = league.id,
            leagueName = league.name,
            name = "Home vs Away",
            startMillis = Instant.parse("2026-12-26T20:00:00Z").toEpochMilli(),
            state = SportEvent.State.UPCOMING,
            broadcasts = broadcasts.toList(),
        )
    }

    @Test
    fun `honors Service servesCountry when resolving broadcaster candidates`() {
        fun watchable(home: String) = Watchable(
            home = home,
            packages = mapOf("paramount-us" to "com.cbs.ott", "paramount-intl" to "com.cbs.ca"),
            names = mapOf("com.cbs.ott" to "Paramount+ (US)", "com.cbs.ca" to "Paramount+"),
        )
        assertEquals("com.cbs.ott", Sports.resolveWatchOption(game("soccer/uefa.champions", "CBS"), watchable("US"))?.packageName)
        assertEquals("com.cbs.ca", Sports.resolveWatchOption(game("soccer/aus.1"), watchable("AU"))?.packageName)
    }

    @Test
    fun `a channel only picks an app in its own country`() {
        fun watchable(home: String, vararg regions: AppRegion) = Watchable(
            home = home,
            packages = mapOf("disney" to "com.disney.disneyplus", "prime" to "com.amazon.amazonvideo.livingroom"),
            appRegions = mapOf("com.disney.disneyplus" to regions.toList()),
        )
        val bundesliga = game("soccer/ger.1", "ESPN+")
        assertNull(Sports.resolveWatchOption(bundesliga, watchable("DE")))
        assertNull(Sports.resolveWatchOption(game("football/nfl", "Prime Video"), watchable("DE")))
        assertNull(Sports.resolveWatchOption(bundesliga, watchable("DE", AppRegion("GB", "London", "ldn"))))
        assertEquals("US", Sports.resolveWatchOption(bundesliga, watchable("US"))?.country)
        val region = Sports.resolveWatchOption(bundesliga, watchable("DE", AppRegion("GB", "London", "ldn"), AppRegion("US", "New York", "ny")))
        assertEquals("New York", region?.regionName)
    }

    @Test
    fun `the channel named for a game comes before who usually shows the league`() {
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("now" to "com.nowtv.ie", "peacock" to "com.peacocktv.peacockandroid"),
            appRegions = mapOf("com.peacocktv.peacockandroid" to listOf(AppRegion("US", "New York", "ny"))),
        )
        assertEquals("New York", Sports.resolveWatchOption(game("soccer/eng.1", "Peacock"), watchable)?.regionName)
        assertEquals("com.nowtv.ie", Sports.resolveWatchOption(game("soccer/eng.1"), watchable)?.packageName)
    }

    @Test
    fun `Apple TV has MLS everywhere, but Formula 1 only in the US`() {
        fun watchable(home: String) = Watchable(home = home, packages = mapOf("appletv" to "com.apple.atve.androidtv.appletv"))
        assertEquals("DE", Sports.resolveWatchOption(game("soccer/usa.1", "Apple TV"), watchable("DE"))?.country)
        assertNull(Sports.resolveWatchOption(game("racing/f1", "Apple TV"), watchable("DE")))
        assertEquals("US", Sports.resolveWatchOption(game("racing/f1", "Apple TV"), watchable("US"))?.country)
    }

    @Test
    fun `Tennis Channel isn't Network Ten`() {
        val watchable = Watchable(home = "AU", packages = mapOf("tenplay" to "au.com.tenplay"))
        assertNull(Sports.resolveWatchOption(game("tennis/atp", "Tennis Channel"), watchable))
        assertEquals("au.com.tenplay", Sports.resolveWatchOption(game("tennis/atp", "Network Ten"), watchable)?.packageName)
    }

    @Test
    fun `parses cricket scorepanel by international format with single-innings score and session detail`() {
        val tests = Sports.league(Sports.INTERNATIONAL_TESTS_LEAGUE_ID)!!
        val odis = Sports.league(Sports.INTERNATIONAL_ODIS_LEAGUE_ID)!!
        val t20is = Sports.league(Sports.INTERNATIONAL_T20IS_LEAGUE_ID)!!
        val body = """
            {
              "scores": [
                {
                  "leagues": [{"id": "24270", "name": "New Zealand tour of Australia 2026/27"}],
                  "events": [{
                    "id": "1528713",
                    "name": "Australia v New Zealand",
                    "shortName": "AUS v NZ",
                    "date": "2026-12-25T23:30Z",
                    "endDate": "2026-12-30T23:59Z",
                    "status": {"session": "Day 1", "type": {"state": "in", "description": "Stumps", "shortDetail": "Live"}},
                    "competitions": [{
                      "class": {"internationalClassId": "1", "eventType": "Test", "name": "Test matches"},
                      "competitors": [
                        {"homeAway": "home", "score": "81/3 (29 ov)", "team": {"id": "2", "displayName": "Australia", "shortDisplayName": "AUS", "abbreviation": "AUS"}},
                        {"homeAway": "away", "score": "", "team": {"id": "5", "displayName": "New Zealand", "shortDisplayName": "NZ", "abbreviation": "NZ"}}
                      ]
                    }]
                  }]
                },
                {
                  "leagues": [{"id": "24300", "name": "England tour of India 2026/27"}],
                  "events": [{
                    "id": "1529001",
                    "name": "India v England",
                    "shortName": "IND v ENG",
                    "date": "2026-12-26T08:00Z",
                    "status": {"type": {"state": "in", "description": "Live", "shortDetail": "Live"}},
                    "competitions": [{
                      "class": {"internationalClassId": "2", "eventType": "ODI", "name": "One-Day Internationals"},
                      "competitors": [
                        {"homeAway": "home", "score": "210/4 (38.2 ov)", "team": {"id": "6", "displayName": "India", "shortDisplayName": "IND", "abbreviation": "IND"}},
                        {"homeAway": "away", "score": "", "team": {"id": "1", "displayName": "England", "shortDisplayName": "ENG", "abbreviation": "ENG"}}
                      ]
                    }]
                  }]
                },
                {
                  "leagues": [{"id": "24286", "name": "Sri Lanka tour of India 2026/27"}],
                  "events": [{
                    "id": "1529100",
                    "name": "India v Sri Lanka",
                    "shortName": "IND v SL",
                    "date": "2026-12-27T13:30Z",
                    "status": {"type": {"state": "pre", "shortDetail": "Scheduled"}},
                    "competitions": [{
                      "class": {"internationalClassId": "3", "eventType": "T20", "name": "Twenty20 Internationals"},
                      "competitors": [
                        {"homeAway": "home", "team": {"id": "6", "displayName": "India", "shortDisplayName": "IND", "abbreviation": "IND"}},
                        {"homeAway": "away", "team": {"id": "8", "displayName": "Sri Lanka", "shortDisplayName": "SL", "abbreviation": "SL"}}
                      ]
                    }]
                  }]
                },
                {
                  "leagues": [{"id": "21185", "name": "CSA 4-Day Series Division 1"}],
                  "events": [{
                    "id": "1560001",
                    "name": "Boland v Western Province",
                    "date": "2026-12-26T08:00Z",
                    "endDate": "2026-12-29T23:59Z",
                    "status": {"type": {"state": "in", "description": "Live", "shortDetail": "Live"}},
                    "competitions": [{
                      "class": {"internationalClassId": "0", "eventType": "Test", "name": "First-class matches"},
                      "competitors": [
                        {"homeAway": "home", "score": "120/2", "team": {"id": "101", "displayName": "Boland", "abbreviation": "BOL"}},
                        {"homeAway": "away", "score": "", "team": {"id": "102", "displayName": "Western Province", "abbreviation": "WP"}}
                      ]
                    }]
                  }]
                },
                {
                  "leagues": [{"id": "8044", "name": "Big Bash League"}],
                  "events": [{
                    "id": "1545510",
                    "name": "Perth Scorchers v Melbourne Stars",
                    "date": "2026-12-26T10:15Z",
                    "status": {"type": {"state": "in", "description": "Live", "shortDetail": "Live"}},
                    "competitions": [{
                      "class": {"internationalClassId": "0", "eventType": "T20", "name": "Twenty20 matches"},
                      "competitors": [
                        {"homeAway": "home", "score": "", "team": {"id": "509670", "displayName": "Perth Scorchers", "shortDisplayName": "PS", "abbreviation": "PS"}},
                        {"homeAway": "away", "score": "116/2 (13.3/20 ov)", "team": {"id": "509672", "displayName": "Melbourne Stars", "shortDisplayName": "MS", "abbreviation": "MS"}}
                      ]
                    }]
                  }]
                }
              ]
            }
        """.trimIndent()

        val testEvents = Sports.parseScorepanel(tests, body, Sports.InternationalCricketFormat.TEST)
        assertEquals(1, testEvents.size)
        val match = testEvents.single()
        assertEquals("1528713", match.id)
        assertEquals(Sports.INTERNATIONAL_TESTS_LEAGUE_ID, match.leagueId)
        assertEquals("Australia", match.homeTeamName)
        assertEquals("New Zealand", match.awayTeamName)
        assertEquals("Test cricket", match.leagueName)
        assertEquals(Instant.parse("2026-12-30T23:59:00Z").toEpochMilli(), match.endMillis)
        assertEquals("Stopped for the day, though ESPN's short status says Live", SportEvent.Stumps(1), match.stumps)
        assertFalse(match.isLive)
        val noDay = body.replace(""""session": "Day 1", """, "")
        assertEquals(
            SportEvent.Stumps(),
            Sports.parseScorepanel(tests, noDay, Sports.InternationalCricketFormat.TEST).single().stumps,
        )

        val odiEvents = Sports.parseScorepanel(odis, body, Sports.InternationalCricketFormat.ODI)
        assertEquals(listOf("1529001"), odiEvents.map { it.id })
        assertNull(odiEvents.single().stumps)
        assertTrue(odiEvents.single().isLive)

        val t20iEvents = Sports.parseScorepanel(t20is, body, Sports.InternationalCricketFormat.T20I)
        assertEquals(listOf("1529100"), t20iEvents.map { it.id })
        assertEquals(Sports.INTERNATIONAL_T20IS_LEAGUE_ID, t20iEvents.single().leagueId)
    }

    @Test
    fun `updates how far along games are, keeping their places and what opens them`() {
        val sport = FollowedSport("soccer/eng.1", "Premier League", teamId = "1", teamName = "Arsenal")
        fun event(id: String, state: SportEvent.State) = SportEvent(
            id = id,
            leagueId = sport.leagueId,
            leagueName = sport.leagueName,
            name = "Game $id",
            homeTeamId = "1",
            startMillis = 1_000,
            state = state,
        )
        val channel = LiveChannel(1L, "401", "Sky Sports")
        val games = listOf(
            FollowedGame(event("a", SportEvent.State.LIVE), sport, liveChannel = channel),
            FollowedGame(event("b", SportEvent.State.UPCOMING), sport),
            FollowedGame(event("c", SportEvent.State.UPCOMING), sport),
        )
        val latest = listOf(
            event("new", SportEvent.State.LIVE),
            event("b", SportEvent.State.LIVE),
            event("a", SportEvent.State.FINAL),
            event("c", SportEvent.State.LIVE).copy(leagueId = "soccer/eng.2"),
        )
        val updated = Sports.updateGames(games, latest, mapOf(sport.leagueId to 1_000))
        assertEquals(listOf("a", "b", "c"), updated.map { it.event.id })
        assertEquals(
            listOf(SportEvent.State.FINAL, SportEvent.State.LIVE, SportEvent.State.UPCOMING),
            updated.map { it.event.state },
        )
        assertEquals(channel, updated.first().liveChannel)
    }

    @Test
    fun `has a game on while a followed team is playing or should be`() {
        val sport = FollowedSport("cricket/test", "Test cricket", teamId = "1", teamName = "Australia")
        val hour = 60 * 60 * 1000L
        val event = SportEvent("a", sport.leagueId, "Test cricket", "Game", homeTeamId = "1", startMillis = 10 * hour, state = SportEvent.State.LIVE)
        fun on(event: SportEvent, now: Long = 11 * hour) = Sports.hasGameOn(sport.leagueId, listOf(sport), listOf(event), now)
        assertTrue(on(event))
        assertTrue(on(event.copy(state = SportEvent.State.UPCOMING)))
        assertFalse(on(event.copy(state = SportEvent.State.UPCOMING), now = 9 * hour))
        assertFalse(on(event.copy(state = SportEvent.State.UPCOMING), now = 20 * hour))
        assertFalse(on(event.copy(state = SportEvent.State.FINAL)))
        assertFalse(on(event.copy(stumps = SportEvent.Stumps(1))))
        assertFalse("Someone else's game", on(event.copy(homeTeamId = "2")))
    }

    @Test
    fun `says half time only while it's likely to still be on`() {
        val epl = Sports.league("soccer/eng.1")!!
        fun parsed(type: String) = Sports.parseScoreboard(
            epl,
            """{"events":[{"id":"1","name":"Arsenal at Chelsea","date":"2026-12-27T15:00Z","status":{"type":$type}}]}""",
        ).single()
        val event = parsed("""{"name":"STATUS_HALFTIME","state":"in","description":"Halftime","shortDetail":"HT"}""")
        assertTrue(event.halfTime)
        assertTrue("Still being played, so it's still checked and still first", event.isLive)
        assertFalse(parsed("""{"name":"STATUS_SECOND_HALF","state":"in","description":"Second Half"}""").halfTime)
        assertFalse(parsed("""{"name":"STATUS_FULL_TIME","state":"post","description":"Full Time"}""").halfTime)

        val now = event.startMillis + 60 * 60 * 1000L
        val sport = FollowedSport(epl.id, epl.name)
        fun shown(age: Long) =
            Sports.games(listOf(sport), listOf(event), Watchable(home = "GB"), emptyList(), now, mapOf(epl.id to now - age)).single()
        assertTrue(shown(Sports.MAX_HALF_TIME_STALE_MILLIS).event.halfTime)
        val old = shown(Sports.MAX_HALF_TIME_STALE_MILLIS + 1).event
        assertFalse(old.halfTime)
        assertTrue(old.isLive)
        assertFalse(shown(Sports.MAX_LIVE_STALE_MILLIS + 1).event.halfTime)

        val second = Sports.updateGames(listOf(shown(0)), listOf(event.copy(halfTime = false)), mapOf(epl.id to now))
        assertFalse("The second half has started", second.single().event.halfTime)
    }

    @Test
    fun `tells a game that was called off from one that finished`() {
        val epl = Sports.league("soccer/eng.1")!!
        fun parsed(name: String, state: String = "post") = Sports.parseScoreboard(
            epl,
            """{"events":[{"id":"1","name":"A at B","date":"2026-12-26T15:00Z","status":{"type":{"name":"$name","state":"$state"}}}]}""",
        ).single()
        assertTrue(parsed("STATUS_POSTPONED").calledOff)
        assertTrue(parsed("STATUS_CANCELED").calledOff)
        assertTrue(parsed("STATUS_ABANDONED").calledOff)
        assertFalse(parsed("STATUS_FULL_TIME").calledOff)
        assertFalse(parsed("STATUS_IN_PROGRESS", "in").calledOff)
    }

    @Test
    fun `keeps non-cricket initialisms like PSG`() {
        val ucl = Sports.league("soccer/uefa.champions")!!
        val soccerBody = """
            {
              "events": [{
                "id": "801",
                "name": "PSG vs Arsenal",
                "date": "2026-12-26T20:00:00Z",
                "status": {"type": {"state": "in", "shortDetail": "12'"}},
                "competitions": [{
                  "competitors": [
                    {"homeAway": "home", "score": "1", "team": {"id": "160", "displayName": "Paris Saint-Germain", "shortDisplayName": "PSG", "abbreviation": "PSG"}},
                    {"homeAway": "away", "score": "0", "team": {"id": "359", "displayName": "Arsenal", "shortDisplayName": "Arsenal", "abbreviation": "ARS"}}
                  ]
                }]
              }]
            }
        """.trimIndent()
        val soccerMatch = Sports.parseScoreboard(ucl, soccerBody).single()
        assertEquals("PSG", soccerMatch.homeTeamName)
    }

    @Test
    fun `keeps multi-day Test match LIVE through its endDate and suppresses it after`() {
        val tests = Sports.league(Sports.INTERNATIONAL_TESTS_LEAGUE_ID)!!
        val start = Instant.parse("2026-12-25T23:30:00Z").toEpochMilli()
        val end = Instant.parse("2026-12-30T23:59:00Z").toEpochMilli()
        val testMatch = SportEvent(
            id = "1528713",
            leagueId = tests.id,
            leagueName = tests.name,
            name = "Australia v New Zealand",
            homeTeamId = "2",
            homeTeamName = "Australia",
            awayTeamId = "5",
            awayTeamName = "New Zealand",
            startMillis = start,
            endMillis = end,
            state = SportEvent.State.LIVE,
        )
        val followed = listOf(FollowedSport(tests.id, tests.name, teamId = "2", teamName = "Australia"))
        val watchable = Watchable(
            home = "GB",
            packages = mapOf("now" to "com.bskyb.nowtv.beta"),
            names = mapOf("com.bskyb.nowtv.beta" to "NOW"),
        )

        // Day 3 (well past 4h from kickoff, before endDate) -> still surfaced LIVE and maps to NOW in GB.
        val day3 = Instant.parse("2026-12-28T03:00:00Z").toEpochMilli()
        val games = Sports.games(followed, listOf(testMatch), watchable, emptyList(), day3, checkedAtByLeague = mapOf(tests.id to day3))
        assertEquals(1, games.size)
        assertEquals("NOW", games.single().watchOption?.serviceName)

        // Stopped for the day: still shown, but after a match being played, and not matched to a channel
        // that names the teams, which can only be a replay.
        val stopped = testMatch.copy(stumps = SportEvent.Stumps(3))
        val playing = testMatch.copy(id = "2", name = "Australia v England", awayTeamName = "England", startMillis = start + 1)
        val replay = LiveChannel(1L, "501", "Fox Cricket", nowPlaying = "Australia v New Zealand")
        val checked = mapOf(tests.id to day3)
        val both = Sports.games(followed, listOf(stopped, playing), watchable, listOf(replay), day3, checked)
        assertEquals(listOf("2", "1528713"), both.map { it.event.id })
        assertNull(both.last().liveChannel)
        assertEquals("NOW", both.last().watchOption?.serviceName)

        // More than 4h past endDate -> suppressed.
        val afterEnd = end + Sports.MAX_LIVE_AGE_MILLIS + 1L
        assertTrue(Sports.games(followed, listOf(testMatch), watchable, emptyList(), afterEnd, checkedAtByLeague = mapOf(tests.id to afterEnd)).isEmpty())
    }

    @Test
    fun `parses cricket standings teams and scoreboard calendar dates ignoring non-primitive entries`() {
        val bbl = Sports.league("cricket/8044")!!
        val standingsBody = """
            {
              "children": [{
                "standings": {
                  "entries": [
                    {"team": {"id": "509673", "displayName": "Sydney Sixers", "abbreviation": "SS"}},
                    {"team": {"id": "509667", "displayName": "Adelaide Strikers", "abbreviation": "AS"}}
                  ]
                }
              }]
            }
        """.trimIndent()
        val teams = Sports.parseStandingsTeams(bbl, standingsBody)
        assertEquals(listOf("Adelaide Strikers", "Sydney Sixers"), teams.map { it.name })
        assertEquals(listOf("509667", "509673"), teams.map { it.id })

        val scoreboardBody = """
            {
              "leagues": [{
                "calendar": [{"label": "Season", "entries": []}, "2026-12-26T00:00:00Z", "2026-99-99T00:00:00Z", "2026-12-27T00:00:00Z", "2026-12-27T12:00:00Z", "2027-01-10T00:00:00Z"]
              }],
              "events": []
            }
        """.trimIndent()
        assertEquals(listOf("2026-12-26", "2026-99-99", "2026-12-27", "2027-01-10"), Sports.parseCalendarDates(scoreboardBody))
        assertEquals(
            listOf(java.time.LocalDate.of(2026, 12, 27)),
            Sports.upcomingCalendarDates(
                scoreboardBody,
                after = java.time.LocalDate.of(2026, 12, 26),
                through = java.time.LocalDate.of(2027, 1, 2),
            ),
        )
    }

    @Test
    fun `resolves cricket league defaults and Fox Cricket broadcast across AU and GB`() {
        val bbl = Sports.league("cricket/8044")!!
        val match = SportEvent(
            id = "1545510",
            leagueId = bbl.id,
            leagueName = bbl.name,
            name = "Perth Scorchers v Melbourne Stars",
            homeTeamId = "509670",
            homeTeamName = "Perth Scorchers",
            awayTeamId = "509672",
            awayTeamName = "Melbourne Stars",
            startMillis = Instant.parse("2026-12-26T10:15:00Z").toEpochMilli(),
            state = SportEvent.State.LIVE,
            broadcasts = listOf("Fox Cricket"),
        )
        val watchable = Watchable(
            home = "AU",
            packages = mapOf("kayo" to "au.com.kayosports.tv"),
            names = mapOf("au.com.kayosports.tv" to "Kayo Sports"),
        )
        assertEquals("Kayo Sports", Sports.resolveWatchOption(match, watchable)?.serviceName)

        val epgChannel = LiveChannel(1L, "501", "Fox Cricket", nowPlaying = "BBL Live: Perth Scorchers v Melbourne Stars")
        assertEquals(epgChannel, Sports.matchLiveChannel(match, listOf(epgChannel)))
    }

    @Test
    fun `parses tennis tournaments, set scores, and Grand Slam filtering`() {
        val slams = Sports.league(Sports.TENNIS_GRAND_SLAMS_LEAGUE_ID)!!
        val atp = Sports.league("tennis/atp")!!
        val body = """
            {
              "events": [
                {
                  "id": "wimb-2026",
                  "name": "Wimbledon",
                  "date": "2026-07-12T13:00Z",
                  "groupings": [{
                    "grouping": {"slug": "mens-singles", "displayName": "Men's Singles"},
                    "competitions": [{
                      "id": "9001",
                      "date": "2026-07-12T13:00Z",
                      "round": {"displayName": "Final"},
                      "status": {"type": {"state": "in", "shortDetail": "Live"}},
                      "competitors": [
                        {"id": "101", "homeAway": "home", "athlete": {"id": "101", "displayName": "Carlos Alcaraz"}, "linescores": [{"value": 6.0}, {"value": 4.0}, {"value": 3.0}]},
                        {"id": "102", "homeAway": "away", "athlete": {"id": "102", "displayName": "Jannik Sinner"}, "linescores": [{"value": 4.0}, {"value": 6.0}, {"value": 2.0}]}
                      ]
                    }]
                  }]
                },
                {
                  "id": "nextgen-2026",
                  "name": "Next Gen ATP Finals",
                  "date": "2026-12-09T13:10Z",
                  "groupings": [{
                    "competitions": [{
                      "id": "9002",
                      "date": "2026-12-09T13:10Z",
                      "status": {"type": {"state": "pre", "shortDetail": "Scheduled"}},
                      "competitors": [
                        {"id": "201", "homeAway": "home", "athlete": {"displayName": "Player One"}},
                        {"id": "202", "homeAway": "away", "athlete": {"displayName": "Player Two"}}
                      ]
                    }]
                  }]
                }
              ]
            }
        """.trimIndent()

        val slamEvents = Sports.parseScoreboard(slams, body)
        assertEquals(1, slamEvents.size)
        val final = slamEvents.single()
        assertEquals("9001", final.id)
        assertEquals("Wimbledon", final.leagueName)
        assertEquals("Carlos Alcaraz vs Jannik Sinner", final.name)
        assertEquals("Alcaraz v Sinner", final.shortName)

        // Full ATP includes both Wimbledon and Next Gen ATP Finals.
        assertEquals(listOf("9001", "9002"), Sports.parseScoreboard(atp, body).map { it.id })

        // Categories cover every league cleanly.
        assertEquals(Sports.leagues.size, Sports.categories.sumOf { it.leagues.size })
        assertTrue(Sports.categories.any { it.name == "Tennis" && it.leagues.any { l -> l.id == Sports.TENNIS_GRAND_SLAMS_LEAGUE_ID } })

        // Word boundary: "Cyprus Open" must not match "US Open".
        val cyprusBody = """
            {"events":[{"id":"cyp","name":"Cyprus Open","date":"2026-07-12T13:00Z","groupings":[{"competitions":[{"id":"9999","date":"2026-07-12T13:00Z","status":{"type":{"state":"pre"}},"competitors":[]}]}]}]}
        """.trimIndent()
        assertTrue(Sports.parseScoreboard(slams, cyprusBody).isEmpty())
    }

    @Test
    fun `deduplicates overlapping tennis follows, caps cards per tournament, keeps long matches live, and matches tournament EPG`() {
        val slams = Sports.league(Sports.TENNIS_GRAND_SLAMS_LEAGUE_ID)!!
        val atp = Sports.league("tennis/atp")!!
        val start = Instant.parse("2026-01-20T00:00:00Z").toEpochMilli()
        val fiveHoursLater = start + 5L * 60 * 60 * 1000L

        // Same match emitted under both Grand Slams and ATP -> deduplicated to 1 card.
        val slamMatch = SportEvent(
            id = "m1",
            leagueId = slams.id,
            leagueName = "Australian Open",
            name = "Carlos Alcaraz vs Jannik Sinner",
            homeTeamName = "Carlos Alcaraz",
            awayTeamName = "Jannik Sinner",
            startMillis = start,
            state = SportEvent.State.LIVE,
        )
        val atpMatch = slamMatch.copy(leagueId = atp.id)
        val extraMatches = (2..6).map { i ->
            slamMatch.copy(id = "m$i", name = "Player A$i vs Player B$i", startMillis = fiveHoursLater + i * 60_000L, state = SportEvent.State.UPCOMING)
        }
        val followed = listOf(FollowedSport(slams.id, slams.name), FollowedSport(atp.id, atp.name))
        val aoChannel = LiveChannel(1L, "9", "9Now", nowPlaying = "Live: Australian Open Tennis - Day 1")
        val games = Sports.games(
            followed = followed,
            events = listOf(slamMatch, atpMatch) + extraMatches,
            watchable = Watchable(home = "AU"),
            liveChannels = listOf(aoChannel),
            nowMillis = fiveHoursLater,
            checkedAtByLeague = mapOf(slams.id to fiveHoursLater, atp.id to fiveHoursLater),
        )
        // Capped to 4 per tournament, m1 appears once (not twice), stays LIVE at 5h, and matches tournament EPG.
        assertEquals(Sports.MAX_TENNIS_MATCHES_PER_TOURNAMENT, games.size)
        assertEquals(listOf("m1", "m2", "m3", "m4"), games.map { it.event.id })
        assertEquals(aoChannel, games.first().liveChannel)

        // Unfollowing Grand Slams retains m1 because ATP still covers it, updating its Unfollow target to ATP.
        val atpFollow = FollowedSport(atp.id, atp.name)
        val retained = Sports.retainFollowed(listOf(games.first()), remaining = listOf(atpFollow))
        assertEquals(1, retained.size)
        assertEquals(atpFollow, retained.single().followed)

        // Past 8h without endDate -> suppressed.
        val nineHoursLater = start + Sports.MAX_LONG_EVENT_LIVE_AGE_MILLIS + 1L
        assertTrue(
            Sports.games(
                followed = listOf(FollowedSport(slams.id, slams.name)),
                events = listOf(slamMatch),
                watchable = Watchable(home = "AU"),
                liveChannels = emptyList(),
                nowMillis = nineHoursLater,
                checkedAtByLeague = mapOf(slams.id to nineHoursLater),
            ).isEmpty(),
        )
    }

    @Test
    fun `asks for the days a calendar lists, or whole months where it is in rounds`() {
        val from = java.time.LocalDate.of(2026, 12, 30)
        val through = java.time.LocalDate.of(2027, 1, 1)
        fun schedules(league: String) = Sports.schedules("""{"leagues":[$league]}""", from, through)
        val everyDay = listOf("2026-12-30", "2026-12-31", "2027-01-01")
        val calendar = """"calendar":["2026-12-31T08:00Z","2027-01-05T08:00Z"]"""

        assertEquals(listOf("2026-12-31"), schedules("""{"calendarType":"day","calendarIsWhitelist":true,$calendar}"""))
        assertEquals(
            listOf("2026-12-30", "2027-01-01"),
            schedules("""{"calendarType":"day","calendarIsWhitelist":false,$calendar}"""),
        )
        assertEquals(
            listOf("2026-12", "2027-01"),
            schedules("""{"calendarType":"list","calendarIsWhitelist":true,"calendar":[{"label":"Regular Season","entries":[{"label":"Week 1"}]}]}"""),
        )
        assertEquals(everyDay, schedules("""{"calendarType":"list","calendar":[{"label":"The Open"}]}"""))
        assertEquals(everyDay, schedules("{}"))
    }

    @Test
    fun `an event is within the dates until it ends, or by its start if it has no end`() {
        val from = java.time.LocalDate.of(2026, 7, 11)
        val through = java.time.LocalDate.of(2026, 7, 18)
        fun millis(date: String) = java.time.Instant.parse("${date}T12:00:00Z").toEpochMilli()
        fun within(start: String, end: String? = null) = Sports.isWithin(
            SportEvent("1", "golf/pga", "PGA Tour", "The Open", startMillis = millis(start), endMillis = end?.let(::millis), state = SportEvent.State.LIVE),
            from,
            through,
        )

        assertTrue(within("2026-07-08", end = "2026-07-12"))
        assertFalse(within("2026-07-08"))
        assertFalse(within("2026-07-02", end = "2026-07-05"))
        assertTrue(within("2026-07-18"))
        assertFalse(within("2026-07-25", end = "2026-07-28"))
    }
}
