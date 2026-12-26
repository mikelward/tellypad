package tv.tellypad.core

private fun tvnz(name: String, id: String) = ListedGuide.Channel(name, "tvnz", "mjh-$id", "https://www.tvnz.co.nz/player/channel/$id")

private fun three(name: String, listing: String) = ListedGuide.Channel(name, "threenow", listing, link = null)

private fun maori(name: String, listing: String, id: String) = ListedGuide.Channel(name, "maoriplus", listing, "https://www.maoriplus.co.nz/live/$id/play")

/** A channel's place here is its ID, so new ones go last. */
private val newZealandChannels = listOf(
    tvnz("TVNZ 1", "tvnz-1"),
    tvnz("TVNZ 2", "tvnz-2"),
    three("Three", "mjh-three"),
    three("Bravo", "mjh-bravo"),
    maori("Whakaata Māori", "mjh-maori-tv", "whakaata-maori"),
    tvnz("DUKE", "tvnz-duke"),
    three("RUSH", "mjh-rush-nz"),
    three("eden", "mjh-eden"),
    maori("Te Reo", "mjh-te-reo", "te-reo"),
)

/**
 * The New Zealand free-to-air channels, with i.mjh.nz's listings unless the user has others. No links are
 * known to ThreeNow's channels, so it just opens.
 */
object NewZealandGuide : ListedGuide(
    id = "nz",
    firstId = -2001,
    newZealandChannels,
    listOf(Place("New Zealand", "https://i.mjh.nz/nz/epg.xml")),
)
