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
                    """{"events":[{"id":"1","name":"Arsenal at Chelsea","shortName":"ARS @ CHE","date":"2026-12-25T15:00:00Z","status":{"type":{"state":"in","shortDetail":"67'"}},"competitions":[{"competitors":[{"homeAway":"home","score":"1","team":{"id":"363","shortDisplayName":"Chelsea"}},{"homeAway":"away","score":"2","team":{"id":"359","shortDisplayName":"Arsenal"}}]}]}]}"""
                }
            }
        }

        val epl = Sports.league("soccer/eng.1")!!
        val events = source.scoreboard(epl)
        val teams = source.teams(epl)

        assertEquals(
            listOf(
                "https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/scoreboard?dates=20261224-20270101&limit=100",
                "https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/teams?limit=100",
            ),
            urls,
        )
        assertEquals(1, events.size)
        assertEquals(SportEvent.State.LIVE, events.single().state)
        assertEquals(listOf("Arsenal"), teams.map { it.name })
    }

    @Test
    fun `falls back to default scoreboard URL when ESPN rejects date range with 400`() = runTest {
        val urls = mutableListOf<String>()
        val fixedToday = java.time.LocalDate.of(2026, 12, 25)
        val source = object : EspnSportsSource(today = { fixedToday }) {
            override fun fetch(address: String): String {
                urls += address
                if (address.contains("?dates=")) throw java.io.IOException("ESPN returned 400")
                return """{"events":[]}"""
            }
        }

        val afl = Sports.league("australian-football/afl")!!
        val events = source.scoreboard(afl)

        assertEquals(
            listOf(
                "https://site.api.espn.com/apis/site/v2/sports/australian-football/afl/scoreboard?dates=20261224-20270101&limit=100",
                "https://site.api.espn.com/apis/site/v2/sports/australian-football/afl/scoreboard",
            ),
            urls,
        )
        assertEquals(emptyList<SportEvent>(), events)
    }
}
