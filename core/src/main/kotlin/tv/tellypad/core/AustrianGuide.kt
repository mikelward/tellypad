package tv.tellypad.core

private fun austrian(name: String, service: String, listing: String) = ListedGuide.Channel(name, service, "$listing.at", link = null)

/** A channel's place here is its ID, so new ones go last. */
private val austrianChannels = listOf(
    austrian("ORF 1", "orfon", "ORF.1"),
    austrian("ORF 2", "orfon", "ORF.2"),
    austrian("ServusTV", "servustv", "SERVUS.TV"),
    austrian("ATV", "joyn-at", "ATV"),
    austrian("PULS 4", "joyn-at", "PULS.4"),
    austrian("ORF III", "orfon", "ORF.3"),
    austrian("ORF SPORT +", "orfon", "ORF.SPORT"),
    austrian("ATV2", "joyn-at", "ATV2"),
    austrian("PULS 24", "joyn-at", "PULS.24"),
)

/**
 * The Austrian free-to-air channels, with EPGSHARE01's listings unless the user has others. No links to a
 * channel are known, so its app just opens.
 */
object AustrianGuide : ListedGuide(
    id = "at",
    firstId = -5001,
    austrianChannels,
    listOf(Place("Austria", "https://epgshare01.online/epgshare01/epg_ripper_AT1.xml.gz")),
)
