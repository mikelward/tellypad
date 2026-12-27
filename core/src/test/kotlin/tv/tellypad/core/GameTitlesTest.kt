package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tv.tellypad.core.GameTitleStyle.AUTO
import tv.tellypad.core.GameTitleStyle.HOME_V_AWAY
import tv.tellypad.core.GameTitleStyle.VISITOR_AT_HOME

class GameTitlesTest {
    private val home = listOf("home")
    private val away = listOf("away")

    private fun game(leagueId: String, name: String, shortName: String = name) = SportEvent(
        id = "1",
        leagueId = leagueId,
        leagueName = "League",
        name = name,
        shortName = shortName,
        startMillis = 0,
        state = SportEvent.State.UPCOMING,
        homeLogos = home,
        awayLogos = away,
    )

    private val football = game("soccer/eng.1", "Chelsea at Coventry City", "CHE @ COV")
    private val rugby = game("rugby-league/3", "Eels vs Titans", "PAR VS GOL")
    private val american = game("football/nfl", "Tampa Bay Buccaneers at Atlanta Falcons", "TB @ ATL")

    @Test
    fun `puts the home team first, except in American leagues`() {
        assertEquals(GameTitle("Coventry City v Chelsea", "COV v CHE", "v", home to away), football.title(AUTO))
        assertEquals(GameTitle("Eels v Titans", "PAR v GOL", "v", home to away), rugby.title(AUTO))
        assertEquals(
            GameTitle("Tampa Bay Buccaneers at Atlanta Falcons", "TB @ ATL", "@", away to home),
            american.title(AUTO),
        )
        val visitorFirst = Sports.leagues.filter { it.visitorFirst }.map { it.name }
        assertEquals(setOf("MLS", "NBA", "WNBA", "NFL", "MLB", "NHL"), visitorFirst.toSet())
    }

    @Test
    fun `an American game at a neutral ground has no visitor`() {
        val bowl = game("football/nfl", "Seattle Seahawks vs New England Patriots", "SEA VS NE")
        assertEquals(
            GameTitle("Seattle Seahawks v New England Patriots", "SEA v NE", "v", home to away),
            bowl.title(AUTO),
        )
    }

    @Test
    fun `writes every league the way the user chose`() {
        assertEquals(
            GameTitle("Atlanta Falcons v Tampa Bay Buccaneers", "ATL v TB", "v", home to away),
            american.title(HOME_V_AWAY),
        )
        assertEquals(GameTitle("Chelsea at Coventry City", "CHE @ COV", "@", away to home), football.title(VISITOR_AT_HOME))
        assertEquals(GameTitle("Titans at Eels", "GOL @ PAR", "@", away to home), rugby.title(VISITOR_AT_HOME))
    }

    @Test
    fun `tennis players have no home`() {
        val match = game("tennis/atp", "Carlos Alcaraz vs Jannik Sinner", "Alcaraz v Sinner")
        for (style in GameTitleStyle.entries) {
            assertEquals(GameTitle("Carlos Alcaraz v Jannik Sinner", "Alcaraz v Sinner", "v", home to away), match.title(style))
        }
    }

    @Test
    fun `leaves other names as they are`() {
        val names = listOf(
            "racing/f1" to "Australian Grand Prix",
            "mma/ufc" to "UFC Fight Night: Rodriguez vs. Garcia",
            "golf/pga" to "The Open at Royal Troon",
            "soccer/eng.1" to "Coventry City",
            "soccer/eng.1" to "A v B at C",
        )
        for ((league, name) in names) {
            for (style in GameTitleStyle.entries) {
                val title = game(league, name).title(style)
                assertEquals(name, title.name)
                assertNull(title.separator)
            }
        }
    }
}
