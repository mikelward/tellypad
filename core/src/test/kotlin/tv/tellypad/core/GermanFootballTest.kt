package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class GermanFootballTest {
    private val bundesliga = Sports.league(GermanFootball.LEAGUE_ID)!!
    private val start = "2027-01-16T14:30:00Z"
    private val kickoff = Instant.parse(start).toEpochMilli()

    private fun answer(finished: Boolean = false, start: String = this.start) = """
        {"source": "x", "license": "y", "checkedAt": "2027-01-16T14:30:00Z",
         "games": [{"id": 5, "start": "$start", "finished": $finished,
                    "home": {"id": 40, "name": "FC Bayern München", "shortName": "Bayern"},
                    "away": {"id": 999, "name": "SV Muster", "shortName": "Muster"}}],
         "teams": [{"id": 999, "name": "SV Muster", "shortName": "Muster"}, {"id": 40, "name": "FC Bayern München", "shortName": "Bayern"}]}
    """

    private fun state(minutes: Int, finished: Boolean = false) =
        GermanFootball.games(bundesliga, answer(finished), kickoff + minutes * 60_000L).single().state

    @Test
    fun `a team followed before is still followed, by its English name`() {
        val game = GermanFootball.games(bundesliga, answer(), kickoff).single()
        assertEquals("Bayern Munich v SV Muster", game.name)
        assertEquals("132", game.homeTeamId)
        val followed = listOf(FollowedSport(bundesliga.id, bundesliga.name, "132", "Bayern Munich"))
        val shown = Sports.games(followed, listOf(game), Watchable(home = "GB"), emptyList(), kickoff)
        assertEquals("132", shown.single().followed.teamId)
        assertEquals(listOf("Bayern Munich" to "132", "SV Muster" to "openligadb-999"), GermanFootball.teams(bundesliga, answer()).map { it.name to it.id })
        assertEquals("v", game.title(GameTitleStyle.AUTO).separator)
        assertTrue(game.awayLogos.isEmpty())
    }

    @Test
    fun `is live from its start until it finishes or too long has passed`() {
        assertEquals(SportEvent.State.UPCOMING, state(-1))
        assertEquals(SportEvent.State.LIVE, state(0))
        assertEquals(SportEvent.State.LIVE, state(120))
        assertEquals(SportEvent.State.UPCOMING, state(136))
        assertEquals(SportEvent.State.FINAL, state(110, finished = true))
    }

    @Test
    fun `a saved game stops being live after two and a quarter hours without news`() {
        fun minutes(n: Long) = kickoff + n * 60_000
        val live = GermanFootball.games(bundesliga, answer(), minutes(134)).single().copy(checkedAtMillis = minutes(134))
        fun shown(event: SportEvent, at: Long) =
            Sports.asKnown(listOf(FollowedGame(event, FollowedSport(bundesliga.id, bundesliga.name))), minutes(at)).single().event.state
        assertEquals(SportEvent.State.LIVE, shown(live, 135))
        assertEquals(SportEvent.State.UPCOMING, shown(live, 136))
        // ESPN says when a game is over, so its games may run on.
        assertEquals(SportEvent.State.LIVE, shown(live.copy(id = "9"), 136))
    }

    @Test
    fun `leaves out a game without a valid start, and rejects anything else`() {
        assertTrue(GermanFootball.games(bundesliga, answer(start = "soon"), kickoff).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { GermanFootball.games(bundesliga, "<html>", kickoff) }
        assertThrows(IllegalArgumentException::class.java) { GermanFootball.teams(bundesliga, "{}") }
    }

    @Test
    fun `in the UK, opens the app that has that day's games`() {
        val packages = listOf("iplayer", "youtube", "now", "prime").associateWith { id ->
            Services.all.first { it.id == id }.packages.first()
        }
        fun app(start: String, home: String = "GB", installed: Map<String, String> = packages) = Sports.resolveWatchOption(
            GermanFootball.games(bundesliga, answer(start = start), 0L).single(),
            Watchable(home = home, packages = installed),
        )?.packageName
        assertEquals(packages["iplayer"], app("2027-01-15T19:30:00Z"))
        assertEquals(packages["youtube"], app("2027-01-15T19:30:00Z", installed = packages - "iplayer"))
        assertNull(app("2027-01-16T14:30:00Z"))
        assertEquals(packages["now"], app("2027-01-16T17:30:00Z"))
        // 17:30 in summer too.
        assertEquals(packages["now"], app("2027-05-08T16:30:00Z"))
        assertEquals(packages["prime"], app("2027-01-17T16:30:00Z"))
        assertNull(app("2027-01-13T19:30:00Z"))
        assertNull(app("2027-01-17T16:30:00Z", home = "DE"))
    }
}
