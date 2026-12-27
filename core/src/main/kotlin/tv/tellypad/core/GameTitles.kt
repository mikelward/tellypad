package tv.tellypad.core

import kotlinx.serialization.Serializable

/** Which team comes first in a game's title and badges, and what's between them. */
@Serializable
enum class GameTitleStyle {
    /** The visitor first for American leagues, as they're written there, and the home team for others. */
    AUTO,
    HOME_V_AWAY,
    VISITOR_AT_HOME,
}

/** How a game is written on its card. */
data class GameTitle(
    val name: String,
    val shortName: String,
    /** What goes between the badges, or null if the game isn't between two teams. */
    val separator: String?,
    /** Each team's badge addresses, in the order [name] has the teams. */
    val logos: Pair<List<String>, List<String>>,
)

private val betweenTeams = Regex("""\s+(at|@|v|vs)\.?\s+""", RegexOption.IGNORE_CASE)

/** ESPN writes "Chelsea at Coventry City", "Eels vs Titans" or "Australia v New Zealand", depending on the sport. */
private class Teams(val first: String, val second: String, val visitorFirst: Boolean)

private fun teams(text: String): Teams? {
    val between = betweenTeams.findAll(text).singleOrNull() ?: return null
    val first = text.substring(0, between.range.first).trim()
    val second = text.substring(between.range.last + 1).trim()
    if (first.isEmpty() || second.isEmpty()) return null
    return Teams(first, second, visitorFirst = between.groupValues[1].lowercase() in setOf("at", "@"))
}

/** This game's title in [style], or as ESPN has it if it isn't between two teams. */
fun SportEvent.title(style: GameTitleStyle): GameTitle {
    val sport = leagueId.substringBefore('/')
    val teams = teams(name).takeIf { sport == "tennis" || sport !in Sports.DATE_RANGE_SPORTS }
        ?: return GameTitle(name, shortName, null, homeLogos to awayLogos)
    // ESPN says "vs" for an American game at a neutral ground, which has no visitor.
    val visitorFirst = when {
        // Tennis players have no home.
        sport == "tennis" -> false
        style == GameTitleStyle.AUTO -> teams.visitorFirst && Sports.league(leagueId)?.visitorFirst == true
        else -> style == GameTitleStyle.VISITOR_AT_HOME
    }
    fun write(teams: Teams, between: String): String =
        if (teams.visitorFirst == visitorFirst) "${teams.first} $between ${teams.second}" else "${teams.second} $between ${teams.first}"
    return GameTitle(
        name = write(teams, if (visitorFirst) "at" else "v"),
        shortName = teams(shortName)?.let { write(it, if (visitorFirst) "@" else "v") } ?: shortName,
        separator = if (visitorFirst) "@" else "v",
        logos = if (visitorFirst) awayLogos to homeLogos else homeLogos to awayLogos,
    )
}
