package tv.tellypad.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Bundesliga games from OpenLigaDB, by way of Tellypad's server (`server/`). It says when games start
 * and that they've finished, and nothing in between.
 */
object GermanFootball {
    const val LEAGUE_ID = "soccer/ger.1"

    /** A game with no end by now has lost touch, so nothing says it's still on. */
    private const val LONGEST_GAME_MILLIS = 135L * 60 * 1000

    private const val EVENT_PREFIX = "openligadb-"

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Answer(val games: List<Game>, val teams: List<Team>)

    @Serializable
    private data class Game(val id: Long, val start: String, val finished: Boolean, val home: Team, val away: Team)

    @Serializable
    private data class Team(val id: Long, val name: String, val shortName: String = name)

    /**
     * A team as Tellypad had it from ESPN: [id] is what people's follows were saved with, and [name] is
     * its English one, as TV guides in English have it.
     */
    private class Known(val id: String, val name: String, val shortName: String = name)

    /** By OpenLigaDB's id. */
    private val known = mapOf(
        6L to Known("131", "Bayer Leverkusen", "Leverkusen"),
        7L to Known("124", "Borussia Dortmund", "Dortmund"),
        9L to Known("133", "Schalke 04", "Schalke"),
        16L to Known("134", "VfB Stuttgart", "Stuttgart"),
        31L to Known("3307", "SC Paderborn 07", "Paderborn"),
        40L to Known("132", "Bayern Munich"),
        65L to Known("122", "FC Cologne", "Cologne"),
        80L to Known("598", "1. FC Union Berlin", "Union Berlin"),
        81L to Known("2950", "Mainz"),
        87L to Known("268", "Borussia Mönchengladbach", "Mönchengladbach"),
        91L to Known("125", "Eintracht Frankfurt", "Frankfurt"),
        95L to Known("3841", "FC Augsburg", "Augsburg"),
        100L to Known("127", "Hamburg SV", "Hamburg"),
        112L to Known("126", "SC Freiburg", "Freiburg"),
        134L to Known("137", "Werder Bremen"),
        175L to Known("7911", "TSG Hoffenheim", "Hoffenheim"),
        198L to Known("10388", "SV Elversberg", "Elversberg"),
        1635L to Known("11420", "RB Leipzig"),
    )

    private val Team.followId: String get() = known[id]?.id ?: "openligadb-$id"
    private val Team.fullName: String get() = known[id]?.name ?: name
    private val Team.briefName: String get() = known[id]?.shortName ?: shortName

    /** @throws IllegalArgumentException if [body] isn't an answer from the server. */
    fun games(league: SportLeague, body: String, nowMillis: Long): List<SportEvent> = parse(body).games.mapNotNull { game ->
        val start = try {
            Instant.parse(game.start).toEpochMilli()
        } catch (e: java.time.format.DateTimeParseException) {
            TellypadLog.failure(e, "sports: ignoring Bundesliga game with invalid start")
            return@mapNotNull null
        }
        SportEvent(
            id = "$EVENT_PREFIX${game.id}",
            leagueId = league.id,
            leagueName = league.gameLabel,
            name = "${game.home.fullName} v ${game.away.fullName}",
            shortName = "${game.home.briefName} v ${game.away.briefName}",
            homeTeamId = game.home.followId,
            homeTeamName = game.home.briefName,
            awayTeamId = game.away.followId,
            awayTeamName = game.away.briefName,
            startMillis = start,
            state = when {
                game.finished -> SportEvent.State.FINAL
                nowMillis >= start && !tooLong(start, nowMillis) -> SportEvent.State.LIVE
                else -> SportEvent.State.UPCOMING
            },
            homeLogos = logos(game.home),
            awayLogos = logos(game.away),
            leagueLogos = listOf("$LOGOS/leaguelogos/soccer/500-dark/10.png", "$LOGOS/leaguelogos/soccer/500/10.png"),
        )
    }

    private fun tooLong(startMillis: Long, nowMillis: Long) = nowMillis - startMillis > LONGEST_GAME_MILLIS

    /** Whether [event] came from here and has gone on too long to still be called live. */
    internal fun lostTouch(event: SportEvent, nowMillis: Long): Boolean =
        event.id.startsWith(EVENT_PREFIX) && tooLong(event.startMillis, nowMillis)

    /** @throws IllegalArgumentException if [body] isn't an answer from the server. */
    fun teams(league: SportLeague, body: String): List<SportTeam> =
        parse(body).teams.map { SportTeam(it.followId, league.id, it.fullName) }.sortedBy { it.name.lowercase() }

    private fun parse(body: String): Answer = try {
        json.decodeFromString<Answer>(body)
    } catch (e: SerializationException) {
        // Its message quotes the answer.
        throw IllegalArgumentException("not a list of games", e)
    }

    /** OpenLigaDB asks for its badge addresses not to be used, so these are still the ones ESPN has. */
    private fun logos(team: Team): List<String> = known[team.id]?.id
        ?.let { listOf("$LOGOS/teamlogos/soccer/500-dark/$it.png", "$LOGOS/teamlogos/soccer/500/$it.png") }
        .orEmpty()

    private const val LOGOS = "https://a.espncdn.com/i"

    private val london = ZoneId.of("Europe/London")

    /**
     * Who shows a Bundesliga game in the UK goes by when it starts (2026/27): the BBC and YouTube on
     * Fridays, Sky the late Saturday game, and Prime Video on Sundays. Nobody was found for the rest.
     */
    internal fun servicesInUk(startMillis: Long): List<String> {
        val start = Instant.ofEpochMilli(startMillis).atZone(london)
        return when (start.dayOfWeek) {
            DayOfWeek.FRIDAY -> listOf("iplayer", "youtube")
            DayOfWeek.SATURDAY -> if (start.toLocalTime() >= LocalTime.of(17, 0)) listOf("now", "skygo") else emptyList()
            DayOfWeek.SUNDAY -> listOf("prime")
            else -> emptyList()
        }
    }
}
