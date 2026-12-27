package tv.tellypad.core

import java.text.Normalizer
import java.util.Locale

private fun iplayer(id: String) = "https://www.live.bbctvapps.co.uk/tap/iplayer/ait/launch/iplayer.aitx?deeplink=tv/playback/$id"

private fun bbc(name: String, listing: String, id: String) = ListedGuide.Channel(name, "iplayer", listing, iplayer(id))

private fun itvx(id: String) = "https://www.itv.com/watch?channel=$id"

private fun itv(name: String, listing: String, id: String) = ListedGuide.Channel(name, "itvx", listing, itvx(id))

private fun four(name: String, listing: String, id: String) = ListedGuide.Channel(name, "channel4", listing, "https://www.channel4.com/now/$id")

private fun five(name: String, listing: String, id: String) = ListedGuide.Channel(name, "channel5", listing, "https://www.channel5.com/channels/$id")

/** Somewhere with its own BBC One, by its listing and its ID in iPlayer, its own ITV1, and perhaps its own BBC Two. */
private class Region(val name: String, val bbcOne: String, val bbcOneId: String, val itv1: String, val bbcTwo: String = "BBCTwoHD.uk") {
    /** What an address has after "#" for it. London's has nothing, as before there were others. */
    val id = if (name == LONDON) "" else name.lowercase(Locale.ROOT).replace(Regex("[^a-z]+"), "-").trim('-')
}

private const val LONDON = "London"

/** ITV's Channel Islands region isn't in the listings, so it has the nearest one's. */
private val regions = listOf(
    Region("Channel Islands", "BBCOneChannelIslands.uk", "channel_islands", "ITV1WestCountry.uk"),
    Region("Cumbria", "BBCOneNorthEastCumbria.uk", "north_east", "ITV1Border.uk"),
    Region("East Midlands", "BBCOneEastMidlands.uk", "east_midlands", "ITV1CentralE.uk"),
    Region("East of England", "BBCOneEast.uk", "east", "ITV1Anglia.uk"),
    Region("East Yorkshire and Lincolnshire", "BBCOneYorksLincs.uk", "east_yorkshire", "ITV1YorkshireEast.uk"),
    Region(LONDON, "BBCOneLondonHD.uk", "london", "ITV1London.uk"),
    Region("North East", "BBCOneNorthEastCumbria.uk", "north_east", "ITV1TyneTees.uk"),
    Region("North West", "BBCOneNorthWest.uk", "north_west", "ITV1Granada.uk"),
    Region("Northern Ireland", "BBCOneNorthernIreland.uk", "northern_ireland_hd", "UTV.uk", "BBCTwoNorthernIreland.uk"),
    Region("Scotland (Borders)", "BBCOneScotHD.uk", "scotland_hd", "ITV1Border.uk"),
    Region("Scotland (Central)", "BBCOneScotHD.uk", "scotland_hd", "STVCentral.uk"),
    Region("Scotland (North)", "BBCOneScotHD.uk", "scotland_hd", "STVNorth.uk"),
    Region("South", "BBCOneSouth.uk", "south", "ITV1MeridianS.uk"),
    Region("South East", "BBCOneSouthEast.uk", "south_east", "ITV1MeridianE.uk"),
    Region("South West", "BBCOneSouthWest.uk", "south_west", "ITV1WestCountry.uk"),
    Region("Wales", "BBCOneWalesHD.uk", "wales_hd", "ITV1Wales.uk", "BBCTwoWales.uk"),
    Region("West", "BBCOneWest.uk", "west", "ITV1West.uk"),
    Region("West Midlands", "BBCOneWestMidlands.uk", "west_midlands", "ITV1CentralW.uk"),
    Region("Yorkshire", "BBCOneYorkshire.uk", "yorks", "ITV1YorkshireWest.uk"),
)

private val stv = ListedGuide.Local("STV", "stv")

/**
 * A channel's place here is its ID, so new ones go last. Channel 4's regions differ only in their ads, so
 * it's London's everywhere.
 */
private val ukChannels = listOf(
    ListedGuide.Channel("BBC One", "iplayer", regions.associate { it.bbcOne to iplayer("bbc_one_${it.bbcOneId}") }),
    ListedGuide.Channel(
        "BBC Two",
        "iplayer",
        mapOf(
            "BBCTwoHD.uk" to iplayer("bbc_two_england"),
            "BBCTwoNorthernIreland.uk" to iplayer("bbc_two_northern_ireland_digital"),
            "BBCTwoWales.uk" to iplayer("bbc_two_wales_digital"),
        ),
    ),
    // ITVX has one link for ITV1, and picks the region itself. No link is known to STV live.
    ListedGuide.Channel(
        "ITV1",
        "itvx",
        regions.associate { region -> region.itv1 to itvx("itv").takeUnless { region.itv1.startsWith("STV") } },
        mapOf("STVCentral.uk" to stv, "STVNorth.uk" to stv, "UTV.uk" to ListedGuide.Local("UTV", "itvx")),
    ),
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
    bbc("S4C", "S4C.uk", "s4cpbs"),
)

private const val LISTINGS = "https://raw.githubusercontent.com/dp247/Freeview-EPG/master/epg.xml"

/**
 * The UK channels, with Freeview-EPG's listings unless the user has others. Its one file has every
 * region, so the address says which is wanted.
 */
object UkGuide : ListedGuide(
    id = "uk",
    firstId = -1,
    ukChannels,
    regions.map { Place(it.name, if (it.id.isEmpty()) LISTINGS else "$LISTINGS#${it.id}") },
) {
    override fun listingsIn(place: String): Set<String> =
        (regions.find { it.id == place } ?: regions.first { it.name == LONDON }).run { setOf(bbcOne, bbcTwo, itv1) }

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
