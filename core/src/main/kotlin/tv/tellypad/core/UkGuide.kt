package tv.tellypad.core

import java.text.Normalizer
import java.util.Locale

private fun bbc(name: String, listing: String, id: String) =
    ListedGuide.Channel(name, "iplayer", listing, "https://www.live.bbctvapps.co.uk/tap/iplayer/ait/launch/iplayer.aitx?deeplink=tv/playback/$id")

private fun itv(name: String, listing: String, id: String) = ListedGuide.Channel(name, "itvx", listing, "https://www.itv.com/watch?channel=$id")

private fun four(name: String, listing: String, id: String) = ListedGuide.Channel(name, "channel4", listing, "https://www.channel4.com/now/$id")

private fun five(name: String, listing: String, id: String) = ListedGuide.Channel(name, "channel5", listing, "https://www.channel5.com/channels/$id")

/** Regional channels are London's. A channel's place here is its ID, so new ones go last. */
private val ukChannels = listOf(
    bbc("BBC One", "BBCOneLondonHD.uk", "bbc_one_london"),
    bbc("BBC Two", "BBCTwoHD.uk", "bbc_two_england"),
    itv("ITV1", "ITV1London.uk", "itv"),
    four("Channel 4", "Channel4London.uk", "C4"),
    five("5", "5.uk", "5"),
    itv("ITV2", "ITV2.uk", "itv2"),
    bbc("BBC Three", "BBCThreeHD.uk", "bbc_three"),
    bbc("BBC Four", "BBCFourHD.uk", "bbc_four"),
    itv("ITV3", "ITV3.uk", "itv3"),
    itv("ITV4", "ITV4.uk", "itv4"),
    four("E4", "E4.uk", "E4"),
    four("Film4", "Film4.uk", "F4"),
    four("More4", "More4.uk", "M4"),
    four("E4 Extra", "E4Extra.uk", "E4X"),
    four("4seven", "4seven.uk", "4S"),
    five("5STAR", "5Star.uk", "5star"),
    five("5USA", "5USA.uk", "5usa"),
    five("5ACTION", "5Action.uk", "5action"),
    ListedGuide.Channel("U&Dave", "u", "UAndDave.uk", link = null),
    ListedGuide.Channel("U&Drama", "u", "UAndDrama.uk", link = null),
    ListedGuide.Channel("U&W", "u", "UAndW.uk", link = null),
    ListedGuide.Channel("U&Yesterday", "u", "UAndYesterday.uk", link = null),
    bbc("BBC News", "BBCNews.uk", "bbc_news24"),
    bbc("BBC Parliament", "BBCParliament.uk", "bbc_parliament"),
    bbc("CBBC", "CBBC.uk", "cbbc"),
    bbc("CBeebies", "CBeebies.uk", "cbeebies"),
    bbc("BBC Scotland", "BBCScotland.uk", "bbc_scotland"),
    bbc("BBC ALBA", "BBCAlba.uk", "bbc_alba"),
)

/** The UK channels, with Freeview-EPG's listings unless the user has others. */
object UkGuide : ListedGuide(
    id = "uk",
    firstId = -1,
    ukChannels,
    listOf(Place("UK", "https://raw.githubusercontent.com/dp247/Freeview-EPG/master/epg.xml")),
) {
    /**
     * What opens [channel] in its app: the channel live or, as U's apps no longer have theirs live, U's page
     * for the show called [title]. Null if neither is known.
     */
    fun link(channel: LiveChannel, title: String?): String? = channel.link
        ?: title?.takeIf { channel.isFromListings && channel.packageName?.let(Services::forPackage)?.id == "u" }?.let(::showOnU)

    /** U names a show's page after it. Of what its channels had listed in December 2026, about 80% was there under this name. */
    private fun showOnU(title: String): String? {
        val plain = Normalizer.normalize(title.trim().removePrefix("New: "), Normalizer.Form.NFKD).filter { it.code < 128 }
        val name = plain.lowercase(Locale.ROOT).replace("&", " and ").replace("'", "").replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return if (name.isEmpty()) null else "https://u.co.uk/shows/$name/watch-online"
    }
}
