package tv.tellypad

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import tv.tellypad.core.SportEvent
import tv.tellypad.core.SportLeague
import tv.tellypad.core.SportTeam
import tv.tellypad.core.Sports
import tv.tellypad.data.ServerSportsSource
import tv.tellypad.data.SportsSource
import java.io.IOException

class ServerSportsSourceTest {
    private val bundesliga = Sports.league("soccer/ger.1")!!
    private val premierLeague = Sports.league("soccer/eng.1")!!
    private val asked = mutableListOf<String>()

    private val others = object : SportsSource {
        override suspend fun scoreboard(league: SportLeague, saved: List<SportEvent>) = emptyList<SportEvent>().also { asked += league.id }
        override suspend fun current(league: SportLeague) = emptyList<SportEvent>().also { asked += league.id }
        override suspend fun teams(league: SportLeague) = emptyList<SportTeam>().also { asked += league.id }
    }

    private fun source(body: String) = object : ServerSportsSource("https://server.example", others, nowMillis = { 0L }) {
        override fun fetch(address: String): String = body.also { asked += address }
    }

    @Test
    fun `gets only the Bundesliga from the server`() = runBlocking<Unit> {
        val source = source(
            """{"games": [{"id": 1, "start": "2027-01-16T14:30:00Z", "finished": false,
                "home": {"id": 7, "name": "a"}, "away": {"id": 6, "name": "b"}}], "teams": [{"id": 7, "name": "a"}]}""",
        )
        assertEquals("Borussia Dortmund v Bayer Leverkusen", source.scoreboard(bundesliga).single().name)
        assertEquals(1, source.current(bundesliga).size)
        assertEquals("Borussia Dortmund", source.teams(bundesliga).single().name)
        assertEquals(List(3) { "https://server.example/v1/football/ger.1" }, asked)
        asked.clear()
        source.scoreboard(premierLeague)
        source.current(premierLeague)
        source.teams(premierLeague)
        assertEquals(List(3) { "soccer/eng.1" }, asked)
    }

    @Test
    fun `an unreadable answer is a failure to load, so saved games stay`() {
        assertThrows(IOException::class.java) { runBlocking { source("<html>").scoreboard(bundesliga) } }
    }
}
